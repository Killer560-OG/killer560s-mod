package com.killer560.hub.armourdye;

import com.killer560.hub.armourdye.mixin.CustomDataTagAccessor;
import com.killer560.hub.autoroutes.ItemIdentity;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ResolvableProfile;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import java.util.UUID;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.item.equipment.trim.ArmorTrim;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Custom Items: client-side color, armor skin, trim, Look (item model) and head-texture overrides for any item you
 * hold, keyed per item UUID or per Skyblock id (see {@link ArmourDyeEntry}). The Skyblock id key is
 * {@code ItemIdentity.of(stack)}, so every copy of a piece looks the same.
 * <p>
 * The skin is applied by rewriting {@code minecraft:equippable}'s {@code assetId}: {@code HumanoidArmorLayer} reads
 * the asset key off that component before it calls the renderer, so no renderer method descriptor has to be pinned.
 *
 * <h2>Nothing leaves the client</h2>
 * Every override happens inside a component getter on the client's own copy of the stack: no {@code ItemStack#set},
 * no NBT edit, no packet. The server's item is untouched and other players see the real armor.
 *
 * <h2>Never take down a frame</h2>
 * Both mixins funnel through here and every entry point is wrapped. After {@link #MAX_FAILURES} exceptions the
 * whole feature latches off for the session ({@link #failed}) and logs once.
 */
public final class ArmourDye {

    private static final Logger LOGGER = ModLog.get("killer560smod-armourdye");
    private static final int MAX_FAILURES = 5;

    /** Volatile snapshot the render threads read; rebuilt by {@link #invalidate()} on every config change. */
    private static volatile Map<String, ArmourDyeEntry> snapshot = Map.of();
    private static volatile boolean active = false;
    private static volatile boolean failed = false;
    private static int failures = 0;

    /**
     * One-slot memo: a piece is asked for {@code equippable}, {@code trim} and its dye color in the same render call,
     * so remembering the last stack turns three id reads into one. Weak so it cannot keep an inventory alive.
     * <p>
     * Stack and entry live in one immutable record behind one volatile field, because
     * {@code DataComponentHolder#get} is also reached off the render thread and two fields could be read torn.
     */
    private record Memo(WeakReference<ItemStack> stack, ArmourDyeEntry entry) {
    }

    private static volatile Memo memo = null;

    private ArmourDye() {
    }

    /** Rebuilds the render-side snapshot. Called from {@link ArmourDyeConfig}'s load/save, so every GUI edit lands. */
    public static void invalidate() {
        try {
            ArmourDyeConfig cfg = ArmourDyeConfig.getInstance();
            Map<String, ArmourDyeEntry> map = new HashMap<>();
            for (ArmourDyeEntry entry : cfg.getEntries()) {
                if (entry.enabled && !entry.isEmpty()) {
                    map.put(entry.itemId, entry);
                }
            }
            snapshot = Map.copyOf(map);
            // isEnabledRaw, not isEnabled: active() re-checks the Skyblock gate per frame.
            active = !failed && cfg.isEnabledRaw() && !snapshot.isEmpty();
        } catch (Exception e) {
            snapshot = Map.of();
            active = false;
        } finally {
            memo = null;
        }
    }

    /** The cheap gate both mixins hit first: one volatile read in the common (feature-off) case. */
    /** Set the first time a render hook runs. The mixin config is {@code required:false}, so the tab uses this to
     *  say out loud when the hooks never applied. */
    private static volatile boolean renderHookSeen;

    public static void markRenderHook() {
        renderHookSeen = true;
    }

    /** True once a render hook has fired at least once this session. */
    public static boolean renderHookSeen() {
        return renderHookSeen;
    }

    public static boolean active() {
        return active && ArmourDyeConfig.getInstance().isEnabled();
    }

    /** True only for the four components we rewrite - a reference compare, so it costs nothing on other reads. */
    public static boolean handles(DataComponentType<?> type) {
        return type == DataComponents.EQUIPPABLE || type == DataComponents.TRIM || type == DataComponents.ITEM_MODEL
                || type == DataComponents.PROFILE;
    }

    /** Replacement for {@code DyedItemColor.getOrDefault}; works on a piece with no {@code dyed_color} component. */
    public static int dyeColor(ItemStack stack, int original) {
        markRenderHook();
        try {
            ArmourDyeEntry entry = entryFor(stack);
            if (entry == null || !entry.colorEnabled) {
                return original;
            }
            // Opaque: vanilla's armor-layer tint treats zero alpha as invisible, and the picker can lower alpha.
            return 0xFF000000 | (entry.color & 0x00FFFFFF);
        } catch (Exception e) {
            note(e);
            return original;
        }
    }

    /**
     * Replacement for {@code DataComponentHolder#get} on the three render components. {@code original} may be null.
     *
     * @return the value to return from {@code get}, or {@code original} when nothing is overridden.
     */
    public static Object component(ItemStack stack, DataComponentType<?> type, Object original) {
        markRenderHook();
        try {
            ArmourDyeEntry entry = entryFor(stack);
            if (entry == null) {
                return original;
            }
            if (type == DataComponents.EQUIPPABLE) {
                return skinnedEquippable(entry, original);
            }
            if (type == DataComponents.TRIM) {
                ArmorTrim trim = entry.hasTrim() ? ArmourTrims.resolve(entry.trimMaterial, entry.trimPattern) : null;
                return trim == null ? original : trim;
            }
            if (type == DataComponents.ITEM_MODEL) {
                Identifier model = iconModel(entry, stack);
                return model == null ? original : model;
            }
            if (type == DataComponents.PROFILE) {
                ResolvableProfile head = headProfile(entry.headTexture);
                return head == null ? original : head;
            }
            return original;
        } catch (Exception e) {
            note(e);
            return original;
        }
    }

    private static Object skinnedEquippable(ArmourDyeEntry entry, Object original) {
        if (!(original instanceof Equippable equippable)) {
            return original;
        }
        ResourceKey<net.minecraft.world.item.equipment.EquipmentAsset> asset = assetFor(entry);
        if (asset == null) {
            return original;
        }
        // Rebuild the record with only assetId changed.
        return new Equippable(equippable.slot(), equippable.equipSound(), java.util.Optional.of(asset),
                equippable.cameraOverlay(), equippable.allowedEntities(), equippable.dispensable(),
                equippable.swappable(), equippable.damageOnHurt(), equippable.equipOnInteract(),
                equippable.canBeSheared(), equippable.shearingSound());
    }

    private static ResourceKey<net.minecraft.world.item.equipment.EquipmentAsset> assetFor(ArmourDyeEntry entry) {
        return entry.skin == ArmourSkin.CUSTOM ? ArmourSkin.assetFromId(entry.skinAsset) : entry.skin.asset();
    }

    /**
     * The Look: the entry's own model, or the player-head model when it carries a head texture. Failing those, an armor
     * skin's matching vanilla icon for this slot ({@link ArmourSkin#iconModel}), so the icon and hand show the skin.
     */
    private static Identifier iconModel(ArmourDyeEntry entry, ItemStack stack) {
        if (!entry.iconModel.isBlank()) {
            return Identifier.tryParse(entry.iconModel.trim());
        }
        if (!entry.headTexture.isBlank()) {
            return PLAYER_HEAD_MODEL;
        }
        if (entry.skin != ArmourSkin.NONE && entry.skin != ArmourSkin.CUSTOM) {
            EquipmentSlot slot = slotOf(stack);
            return slot == null ? null : entry.skin.iconModel(slot);
        }
        return null;
    }

    /** Runs {@code action} with every override off on this thread, so the menu can draw the real item. */
    public static void withoutOverrides(Runnable action) {
        boolean[] bypass = BYPASS.get();
        boolean outer = bypass[0];
        bypass[0] = true;
        try {
            action.run();
        } finally {
            bypass[0] = outer;
        }
    }

    private static final ThreadLocal<boolean[]> BYPASS = ThreadLocal.withInitial(() -> new boolean[1]);

    private static final Identifier PLAYER_HEAD_MODEL = Identifier.withDefaultNamespace("player_head");

    /** One resolved head profile per texture, built once: a fresh UUID per call would miss the skin cache every frame. */
    private static final Map<String, ResolvableProfile> HEADS = new java.util.concurrent.ConcurrentHashMap<>();

    public static ResolvableProfile headProfile(String texture) {
        if (texture == null || texture.isBlank()) {
            return null;
        }
        return HEADS.computeIfAbsent(texture.trim(), t -> {
            com.google.common.collect.Multimap<String, Property> backing = com.google.common.collect.HashMultimap.create();
            backing.put("textures", new Property("textures", t));
            GameProfile profile = new GameProfile(
                    UUID.nameUUIDFromBytes(t.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "CustomItem",
                    new PropertyMap(backing));
            return ResolvableProfile.createResolved(profile);
        });
    }

    /** The head texture an item carries (a player head's {@code textures} value), or null; read past our own override. */
    public static String headTextureOf(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        ResolvableProfile profile = raw(stack, DataComponents.PROFILE);
        if (profile == null || profile.partialProfile() == null) {
            return null;
        }
        java.util.Iterator<Property> it = profile.partialProfile().properties().get("textures").iterator();
        return it.hasNext() ? it.next().value() : null;
    }

    /** The item model an item really has (past our own override), or null. */
    public static Identifier itemModelOf(ItemStack stack) {
        return stack == null || stack.isEmpty() ? null : raw(stack, DataComponents.ITEM_MODEL);
    }

    /** The piece's real armor slot, read straight off the component map so we never re-enter our own {@code get}. */
    public static EquipmentSlot slotOf(ItemStack stack) {
        Equippable equippable = raw(stack, DataComponents.EQUIPPABLE);
        return equippable == null ? null : equippable.slot();
    }

    /**
     * Raw component read that bypasses {@code DataComponentHolder#get}, so our mixin is not on this path; reading
     * {@code EQUIPPABLE} inside its own override would otherwise recurse forever.
     */
    @SuppressWarnings("unchecked")
    private static <T> T raw(ItemStack stack, DataComponentType<T> type) {
        DataComponentMap map = stack.getComponents();
        return map == null ? null : (T) map.get(type);
    }

    /** @return the entry for this stack (its UUID key first, then its id), or null. */
    public static ArmourDyeEntry entryFor(ItemStack stack) {
        if (stack == null || stack.isEmpty() || snapshot.isEmpty() || BYPASS.get()[0]) {
            return null;
        }
        // Inside identityOf's display-name read every component read sees the real item (see NAMING).
        if (NAMING.get()[0]) {
            return null;
        }
        Memo cached = memo;
        if (cached != null && cached.stack().get() == stack) {
            return cached.entry();
        }
        ArmourDyeEntry entry = lookup(snapshot, stack);
        // Only a hit is remembered: every drawn stack comes through here, and remembering misses would evict the memo.
        if (entry != null) {
            memo = new Memo(new WeakReference<>(stack), entry);
        }
        return entry;
    }

    private static ArmourDyeEntry lookup(Map<String, ArmourDyeEntry> map, ItemStack stack) {
        String uuid = uuidOf(stack);
        if (uuid != null) {
            ArmourDyeEntry byUuid = map.get(uuidKeyOf(uuid));
            if (byUuid != null) {
                return byUuid;
            }
        }
        String id = identityOf(stack);
        return id == null ? null : map.get(id);
    }

    // ArmourDyeConfig.uuidKey(uuid) cached per uuid String object: lookup() runs for every drawn Skyblock item, and
    // building the key (upper-cased copy, concatenation, hash) each time is hundreds of allocations a frame. A tag's
    // uuid String is the same object for as long as the tag lives. Immutable entries in a small direct-mapped table,
    // so any thread can only miss, never get another uuid's key.
    private record UuidKey(String uuid, String key) {
    }

    private static final UuidKey[] UUID_KEYS = new UuidKey[256];

    private static String uuidKeyOf(String uuid) {
        int slot = System.identityHashCode(uuid) & (UUID_KEYS.length - 1);
        UuidKey known = UUID_KEYS[slot];
        if (known != null && known.uuid == uuid) {
            return known.key;
        }
        String key = ArmourDyeConfig.uuidKey(uuid);
        UUID_KEYS[slot] = new UuidKey(uuid, key);
        return key;
    }

    /** The Skyblock {@code uuid}, read without copying the tag, or null. */
    public static String uuidOf(ItemStack stack) {
        CustomData data = raw(stack, DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = ((CustomDataTagAccessor) (Object) data).killer560smod$getTag();
        String uuid = tag == null ? null : tag.getStringOr("uuid", null);
        return uuid == null || uuid.isBlank() ? null : uuid;
    }

    /**
     * Same identity {@code ItemIdentity.of} produces, but reading the Skyblock id without copying the tag (this runs
     * per piece per frame). Falls back to {@code ItemIdentity.of} only for a piece with no Skyblock id.
     */
    public static String identityOf(ItemStack stack) {
        CustomData data = raw(stack, DataComponents.CUSTOM_DATA);
        if (data != null) {
            CompoundTag tag = ((CustomDataTagAccessor) (Object) data).killer560smod$getTag();
            String id = tag == null ? null : tag.getStringOr("id", null);
            if (id != null && !id.isBlank()) {
                id = id.trim().toUpperCase(Locale.ROOT);
                return id.startsWith("STARRED_") ? id.substring("STARRED_".length()) : id;
            }
        }
        // The display-name path runs four regexes, so the answer is remembered per stack object (an id-less menu item
        // would otherwise pay it every frame).
        synchronized (NAME_IDENTITY) {
            String cached = NAME_IDENTITY.get(stack);
            if (cached != null) {
                return cached.isEmpty() ? null : cached;
            }
        }
        boolean[] naming = NAMING.get();
        boolean outer = naming[0];
        naming[0] = true;
        String fromName;
        try {
            fromName = ItemIdentity.of(stack);
        } finally {
            naming[0] = outer;
        }
        synchronized (NAME_IDENTITY) {
            NAME_IDENTITY.put(stack, fromName == null ? "" : fromName);
        }
        return fromName;
    }

    /**
     * Set while {@link #identityOf} reads a stack's display name, and {@link #entryFor} answers null while it is set.
     * {@code getHoverName} on a player head reads {@code minecraft:profile} through {@code DataComponentHolder#get},
     * which our mixin overrides, so without this guard the override recurses until the stack overflows. Per thread
     * because {@code get} is also reached off the render thread.
     */
    private static final ThreadLocal<boolean[]> NAMING = ThreadLocal.withInitial(() -> new boolean[1]);

    /** Stack object -&gt; its display-name identity ("" = none). Weak; ItemStack keeps Object identity equality. */
    private static final Map<ItemStack, String> NAME_IDENTITY = new java.util.WeakHashMap<>();

    /** True for a helmet, chestplate, leggings or boots - the pieces an armor skin and a trim apply to. */
    public static boolean isArmour(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        EquipmentSlot slot = slotOf(stack);
        return slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST
                || slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET;
    }

    private static void note(Exception e) {
        if (failed) {
            return;
        }
        if (++failures >= MAX_FAILURES) {
            failed = true;
            active = false;
            LOGGER.error("[ArmourDye] Disabled for this session after {} render failures - turn it off and on again "
                    + "in the settings menu once the cause is fixed.", MAX_FAILURES, e);
        } else {
            LOGGER.warn("[ArmourDye] Override failed ({}/{}): {}", failures, MAX_FAILURES, e.toString());
        }
    }

    /** Clears the session kill-switch - the settings tab calls this when the feature is turned back on. */
    public static void resetFailures() {
        failed = false;
        failures = 0;
    }

    public static boolean hasFailed() {
        return failed;
    }
}
