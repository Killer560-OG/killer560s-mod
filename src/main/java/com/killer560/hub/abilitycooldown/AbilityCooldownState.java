package com.killer560.hub.abilitycooldown;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.animal.wolf.WolfSoundVariant;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * All of the automatic detection and every running countdown for {@link ItemAbility}.
 *
 * <p>Three detection paths: item sounds (matched by id, pitch and volume, reached through
 * {@code DungeonAlertsPackets.onSound}), the action bar's {@code -N Mana (AbilityName)} line (only for abilities
 * with no sound), and chat ({@code Creeper Veil Activated!} for the Wither Cloak).
 *
 * <p>A sound only starts the timer when the player clicked an item within the click window (400 ms by default,
 * a ping-sensitive slider), so a teammate's ability next to you never starts your countdown.
 *
 * <p>One countdown per ability in a movable HUD list, with no separate effect phase. The item in the main hand
 * disambiguates sounds that two items share. Mage reduction is a flat percentage setting (OFF by default); only
 * "am I a Mage" is detected.
 */
public final class AbilityCooldownState {

    /** The action bar's "-N Mana (Name)" line; the color codes are optional because a real bar does not always carry them. */
    private static final Pattern ABILITY_USE =
            Pattern.compile("-[\\d,]+ Mana \\((?:\u00A7.)*([^\u00A7()]+?)(?:\u00A7.)*\\)");
    /** The Wither Cloak chat line, color codes stripped. */
    private static final Pattern CREEPER_VEIL_ON = Pattern.compile("^Creeper Veil Activated!$");

    private static final Map<ItemAbility, Long> ENDS_AT = new EnumMap<>(ItemAbility.class);

    private static long lastItemClickMs = 0L;
    private static String lastActionBarAbility = "";

    private AbilityCooldownState() {
    }

    public static void reset() {
        ENDS_AT.clear();
        lastItemClickMs = 0L;
        lastActionBarAbility = "";
    }

    private static volatile boolean resetRequested;

    /** Safe from any thread (the DISCONNECT listener runs on Netty's): the render thread clears on its next tick. */
    static void requestReset() {
        resetRequested = true;
    }

    static void drainReset() {
        if (resetRequested) {
            resetRequested = false;
            reset();
        }
    }

    /** Called from Fabric's use-item / use-block events: "you personally clicked something just now". */
    static void noteItemClick() {
        lastItemClickMs = System.currentTimeMillis();
    }

    /** Starts (or restarts) {@code ability} for its table cooldown, after the mage multiplier. */
    private static void activate(ItemAbility ability) {
        activate(ability, (long) (ability.baseCooldownMs() * multiplier(ability)));
    }

    private static void activate(ItemAbility ability, long durationMs) {
        AbilityCooldownConfig cfg = AbilityCooldownConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.shows(ability) || durationMs <= 0) {
            return;
        }
        ENDS_AT.put(ability, System.currentTimeMillis() + durationMs);
    }

    /** The {@code ItemAbility.sound} - only yours if you clicked an item inside the window. */
    private static void sound(ItemAbility ability) {
        long since = System.currentTimeMillis() - lastItemClickMs;
        if (lastItemClickMs == 0L || since >= AbilityCooldownConfig.getInstance().getClickWindowMs()) {
            return;
        }
        activate(ability);
    }

    public static boolean isOnCooldown(ItemAbility ability) {
        Long end = ENDS_AT.get(ability);
        return end != null && end > System.currentTimeMillis();
    }

    /** @return remaining ms, or 0 when ready. */
    public static long remainingMs(ItemAbility ability) {
        Long end = ENDS_AT.get(ability);
        return end == null ? 0L : Math.max(0L, end - System.currentTimeMillis());
    }

    /** True while nothing has fired this session, so the HUD has no rows and can skip building any. */
    static boolean isIdle() {
        return ENDS_AT.isEmpty();
    }

    /** Abilities currently counting down, soonest-ready first. */
    public static List<ItemAbility> running() {
        if (ENDS_AT.isEmpty()) {
            return List.of();
        }
        AbilityCooldownConfig cfg = AbilityCooldownConfig.getInstance();
        List<ItemAbility> out = new ArrayList<>();
        for (ItemAbility a : ItemAbility.values()) {
            if (cfg.shows(a) && isOnCooldown(a)) {
                out.add(a);
            }
        }
        out.sort((x, y) -> Long.compare(remainingMs(x), remainingMs(y)));
        return out;
    }

    /** Abilities that fired this session and are ready again, for the optional "Show When Ready" line. */
    public static List<ItemAbility> readyAgain() {
        AbilityCooldownConfig cfg = AbilityCooldownConfig.getInstance();
        List<ItemAbility> out = new ArrayList<>();
        for (Map.Entry<ItemAbility, Long> e : ENDS_AT.entrySet()) {
            if (cfg.shows(e.getKey()) && !isOnCooldown(e.getKey())) {
                out.add(e.getKey());
            }
        }
        out.sort((x, y) -> x.label().compareTo(y.label()));
        return out;
    }

    /**
     * Whether the player is a Mage comes from {@link PartyTracker#selfClass()}; the size of the cut is a setting
     * ({@link AbilityCooldownConfig#getMageCooldownReductionPercent()}) because Hypixel never sends the real number.
     * Abilities with {@link ItemAbility#ignoresMageReduction} are excluded.
     */
    private static double multiplier(ItemAbility ability) {
        AbilityCooldownConfig cfg = AbilityCooldownConfig.getInstance();
        if (!cfg.isMageReduction() || ability.ignoresMageReduction()) {
            return 1.0;
        }
        return PartyTracker.selfClass() == DungeonClass.MAGE
                ? 1.0 - cfg.getMageCooldownReductionPercent() / 100.0
                : 1.0;
    }

    /** Fed the raw (color-coded) action bar text. */
    public static void onActionBar(String raw) {
        AbilityCooldownConfig cfg = AbilityCooldownConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isActionBarDetection() || raw == null) {
            return;
        }
        Matcher m = ABILITY_USE.matcher(raw);
        if (!m.find()) {
            lastActionBarAbility = "";
            return;
        }
        String name = m.group(1).trim();
        // The bar re-sends the same line every tick, so only a change counts as a new use.
        if (name.equals(lastActionBarAbility)) {
            return;
        }
        lastActionBarAbility = name;
        for (ItemAbility ability : ItemAbility.values()) {
            if (name.equals(ability.actionBarName())) {
                activate(ability);
                return;
            }
        }
    }

    /** Wither Cloak: the table's cooldown starts at activation. */
    static void onChat(Component message) {
        AbilityCooldownConfig cfg = AbilityCooldownConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        String plain = ChatObserver.strip(message).trim();
        if (CREEPER_VEIL_ON.matcher(plain).matches()) {
            activate(ItemAbility.WITHER_CLOAK);
        }
    }

    /**
     * Each branch matches one sound id, pitch and volume. Called from {@code DungeonAlertsPackets.onSound}, already on
     * the client thread and Skyblock-gated.
     */
    public static void onSoundPacket(ClientboundSoundPacket packet) {
        AbilityCooldownConfig cfg = AbilityCooldownConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isSoundDetection()) {
            return;
        }
        Identifier id = packet.getSound().value().location();
        if (!"minecraft".equals(id.getNamespace())) {
            return;
        }
        String path = id.getPath();
        float pitch = packet.getPitch();
        float volume = packet.getVolume();

        switch (path) {
            case "entity.zombie_villager.cure" -> {
                // Wither Impact (all three scrolls), and Tactical Insertion's second phase.
                if (eq(pitch, 0.6984127f) && eq(volume, 1f)) {
                    if (hasAllWitherComboScrolls(heldItem())) {
                        sound(ItemAbility.WITHER_IMPACT);
                    }
                } else if (eq(pitch, 1.8888888f) && eq(volume, 0.7f)) {
                    // The 17 s left after the 3 s placed phase; not click-gated, the server is answering your insertion.
                    activate(ItemAbility.TACTICAL_INSERTION, 17_000L);
                }
            }
            case "block.lava.pop" -> {
                if (eq(pitch, 1f) && eq(volume, 1f)) {
                    sound(ItemAbility.FIRE_FURY_STAFF);
                } else if (eq(pitch, 0.7619048f) && eq(volume, 0.15f)) {
                    sound(ItemAbility.WAND_OF_ATONEMENT);
                }
            }
            case "entity.ender_dragon.growl" -> {
                if (eq(pitch, 1f) && eq(volume, 1f)) {
                    sound(ItemAbility.ICE_SPRAY_WAND);
                } else if (eq(pitch, 0.4920635f) && eq(volume, 2f)) {
                    sound(ItemAbility.ENRAGER);
                }
            }
            case "entity.enderman.teleport" -> {
                if (eq(pitch, 0.61904764f) && eq(volume, 1f)) {
                    sound(ItemAbility.GYROKINETIC_WAND_LEFT);
                }
                if (ItemAbility.SHADOW_FURY.matchesItem(heldId())) {
                    sound(ItemAbility.SHADOW_FURY);
                }
            }
            case "block.anvil.land" -> {
                if (eq(pitch, 0.4920635f) && eq(volume, 0.5f)) {
                    sound(ItemAbility.GIANTS_SWORD);
                }
            }
            case "entity.ghast.ambient" -> {
                if (eq(pitch, 0.4920635f) && eq(volume, 0.15f)) {
                    sound(ItemAbility.ATOMSPLIT_KATANA);
                }
            }
            case "entity.bat.hurt" -> {
                if (eq(volume, 0.1f)) {
                    sound(ItemAbility.STARLIGHT_WAND);
                }
            }
            case "entity.ghast.hurt" -> {
                if (eq(volume, 1f) && pitch >= 1.6f && pitch <= 1.7f) {
                    String heldId = heldId();
                    if (ItemAbility.VOODOO_DOLL.matchesItem(heldId)) {
                        sound(ItemAbility.VOODOO_DOLL);
                    } else if (ItemAbility.VOODOO_DOLL_WILTED.matchesItem(heldId)) {
                        sound(ItemAbility.VOODOO_DOLL_WILTED);
                    }
                }
            }
            case "entity.generic.explode" -> {
                if (eq(pitch, 4.047619f) && eq(volume, 0.2f)) {
                    sound(ItemAbility.GOLEM_SWORD);
                }
                if (eq(pitch, 0.4920635f) && eq(volume, 0.5f)) {
                    sound(ItemAbility.STAFF_OF_THE_VOLCANO);
                }
            }
            case "entity.zombie_villager.converted" -> {
                if (eq(pitch, 2f) && eq(volume, 0.3f)) {
                    sound(ItemAbility.END_STONE_SWORD);
                }
            }
            case "entity.wolf.pant" -> {
                if (eq(pitch, 1.3968254f) && eq(volume, 0.4f)) {
                    sound(ItemAbility.SOUL_ESOWARD);
                }
            }
            case "entity.piglin.angry" -> {
                if (eq(pitch, 2f) && eq(volume, 0.3f)) {
                    sound(ItemAbility.PIGMAN_SWORD);
                }
            }
            case "entity.ghast.shoot" -> {
                if (eq(pitch, 1f) && eq(volume, 0.3f)) {
                    sound(ItemAbility.EMBER_ROD);
                }
            }
            case "entity.elder_guardian.ambient" -> {
                if (eq(pitch, 2f) && eq(volume, 0.2f)) {
                    sound(ItemAbility.FIRE_FREEZE_STAFF);
                }
            }
            case "entity.generic.eat" -> {
                if (eq(pitch, 1f) && eq(volume, 1f)) {
                    sound(ItemAbility.STAFF_OF_THE_VOLCANO);
                } else if (eq(pitch, 0.4920635f) && eq(volume, 1f)) {
                    sound(ItemAbility.WAND_OF_STRENGTH);
                }
            }
            case "entity.generic.drink" -> {
                if (Math.abs(pitch - 1.8f) < 0.05f && eq(volume, 1f)) {
                    sound(ItemAbility.HOLY_ICE);
                }
            }
            case "entity.bat.ambient" -> {
                if (eq(pitch, 0.4920635f) && eq(volume, 1f)) {
                    sound(ItemAbility.ROYAL_PIGEON);
                }
            }
            case "item.flintandsteel.use" -> {
                // The placed phase: the whole 20 s runs from here; the cure sound above refreshes it to 17 s.
                if (eq(pitch, 0.74603176f) && eq(volume, 1f)) {
                    sound(ItemAbility.TACTICAL_INSERTION);
                }
            }
            case "block.lever.click" -> {
                if (eq(pitch, 0.84126985f) && eq(volume, 0.5f)
                        && ItemAbility.TOTEM_OF_CORRUPTION.matchesItem(heldId())) {
                    sound(ItemAbility.TOTEM_OF_CORRUPTION);
                }
            }
            case "entity.firework_rocket.launch" -> {
                if (eq(pitch, 1f) && eq(volume, 3f)) {
                    String heldId = heldId();
                    if (ItemAbility.ALERT_FLARE.matchesItem(heldId)) {
                        sound(ItemAbility.ALERT_FLARE);
                    } else if (ItemAbility.SOS_FLARE.matchesItem(heldId)) {
                        sound(ItemAbility.SOS_FLARE);
                    }
                }
            }
            default -> {
                // Weird / Weirder Tuba: a wolf death sound at volume 0.5, which is per variant on 26.1.2.
                if (eq(volume, 0.5f) && isWolfDeath(id)) {
                    String heldId = heldId();
                    if (ItemAbility.WEIRD_TUBA.matchesItem(heldId)) {
                        sound(ItemAbility.WEIRD_TUBA);
                    } else if (ItemAbility.WEIRDER_TUBA.matchesItem(heldId)) {
                        sound(ItemAbility.WEIRDER_TUBA);
                    }
                }
            }
        }
    }

    private static boolean eq(float a, float b) {
        return Math.abs(a - b) < 1.0e-4f;
    }

    /** The main-hand Skyblock id, read only by the sound branches that need it (the tag copy allocates). */
    private static String heldId() {
        return skyblockId(heldItem());
    }

    private static ItemStack heldItem() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? ItemStack.EMPTY : player.getMainHandItem();
    }

    /** The Skyblock item id, the {@code id} in the item's {@code custom_data}. */
    private static String skyblockId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(data);
        return tag.getStringOr("id", null);
    }

    private static ItemStack guardStack = ItemStack.EMPTY;
    private static List<ItemAbility> guardAbilities = List.of();

    /** Drop Guard: the drop key's pending presses are thrown away while the held item's own ability is cooling down.
     *  The held stack's abilities are looked up once per new stack, not per tick. In a dungeon the key is the class
     *  ability and never drops the item, so it always goes out. Returns the number of presses swallowed. */
    static int swallowDrops(Minecraft client) {
        if (client.player == null || com.killer560.hub.compat.McCompat.screen(client) != null || ENDS_AT.isEmpty()
                || com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            return 0;
        }
        ItemStack held = client.player.getMainHandItem();
        if (held != guardStack) {
            guardStack = held;
            guardAbilities = new ArrayList<>();
            String id = skyblockId(held);
            for (ItemAbility a : ItemAbility.values()) {
                if (a.matchesItem(id) || a == ItemAbility.WITHER_IMPACT && hasAllWitherComboScrolls(held)) {
                    guardAbilities.add(a);
                }
            }
        }
        for (ItemAbility a : guardAbilities) {
            if (isOnCooldown(a)) {
                int n = 0;
                while (client.options.keyDrop.consumeClick()) {
                    n++;
                }
                return n;
            }
        }
        return 0;
    }

    /** The three scroll ids Wither Impact needs on one item, as raw Skyblock ids. */
    private static final Set<String> WITHER_COMBO_SCROLL_IDS =
            Set.of("WITHER_SHIELD_SCROLL", "SHADOW_WARP_SCROLL", "IMPLOSION_SCROLL");

    /** @return true if {@code stack} carries all three Wither Impact combo scrolls. */
    private static boolean hasAllWitherComboScrolls(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return false;
        }
        ListTag scrolls = com.killer560.hub.util.ItemNbt.view(data).getListOrEmpty("ability_scroll");
        Set<String> found = new HashSet<>();
        for (int i = 0; i < scrolls.size(); i++) {
            found.add(scrolls.getStringOr(i, ""));
        }
        return found.containsAll(WITHER_COMBO_SCROLL_IDS);
    }

    /** 26.1.2 has one death sound per wolf variant. */
    private static boolean isWolfDeath(Identifier id) {
        for (WolfSoundVariant variant : SoundEvents.WOLF_SOUNDS.values()) {
            if (variant.adultSounds().deathSound().value().location().equals(id)) {
                return true;
            }
        }
        return false;
    }
}
