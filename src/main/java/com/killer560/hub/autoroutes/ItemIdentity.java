package com.killer560.hub.autoroutes;

import com.killer560.hub.util.ItemNbt;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Resolves a held item to a stable identity for {@code USE_ITEM} nodes: the Skyblock id in the CUSTOM_DATA "id" (reforges and stars
 * do not change it; {@code STARRED_} is stripped), else the display name without formatting, star glyphs and a leading reforge word.
 */
public final class ItemIdentity {

    /** Every reforge name that can prefix a Skyblock item's display name (weapons, armor, tools, accessories). */
    private static final Set<String> REFORGES = Set.of(
            "ambered", "ancient", "auspicious", "awkward", "bizarre", "blessed", "blooming", "bloody", "bountiful",
            "bulky", "bustling", "candied", "chomp", "clean", "coldfused", "cubic", "deadly", "demonic", "dirty",
            "double-bit", "empowered", "epic", "fabled", "fair", "fast", "festive", "fierce", "fine", "fleet",
            "forceful", "fortified", "fruitful", "gentle", "giant", "gilded", "glistening", "godly", "grand", "great",
            "greater", "hasty", "headstrong", "heated", "heavy", "heroic", "hurtful", "hyper", "itchy", "jaded",
            "keen", "legendary", "light", "loving", "lucky", "lumberjack", "lush", "magnetic", "mithraic", "moil",
            "mossy", "mythic", "neat", "necrotic", "odd", "ominous", "peasant", "perfect", "pitchin'", "pleasant",
            "precise", "pretty", "pure", "rapid", "refined", "reinforced", "renowned", "rich", "ridiculous", "robust",
            "rooted", "rugged", "salty", "scraped", "shaded", "sharp", "shiny", "silky", "simple", "smart", "spicy",
            "spiked", "spiritual", "stellar", "stiff", "strange", "strengthened", "strong", "submerged", "superior",
            "suspicious", "sweet", "titanic", "toil", "treacherous", "unpleasant", "unreal", "vivid", "warped",
            "waxed", "wise", "withered", "zealous", "zooming");

    /**
     * Items a {@code USE_ITEM} node treats as the same item, id to family key: the four wither blades (separate ids), Aspect of the End /
     * Void / Etherwarp Conduit (the range is a property of the tuned item in hand, not of which one it is). Necron's Blade (Unrefined)
     * is deliberately not in here: it has no Wither Impact to use. Ids come from Hypixel's item list.
     */
    private static final Map<String, String> FAMILIES = Map.ofEntries(
            // The four wither blades: same ability, same teleport, interchangeable for a route.
            Map.entry("HYPERION", "WITHER_BLADE"),
            Map.entry("ASTRAEA", "WITHER_BLADE"),
            Map.entry("SCYLLA", "WITHER_BLADE"),
            Map.entry("VALKYRIE", "WITHER_BLADE"),
            // Instant Transmission is the same ability at the same base range on all three; the tuner count is per item.
            Map.entry("ASPECT_OF_THE_END", "INSTANT_TRANSMISSION"),
            Map.entry("ASPECT_OF_THE_VOID", "INSTANT_TRANSMISSION"),
            Map.entry("ETHERWARP_CONDUIT", "INSTANT_TRANSMISSION"),
            // Infinileap is a Spirit Leap that is not consumed - same use, same effect.
            Map.entry("SPIRIT_LEAP", "SPIRIT_LEAP"),
            Map.entry("INFINITE_SPIRIT_LEAP", "SPIRIT_LEAP"),
            // Infinityboom TNT is the same for Superboom.
            Map.entry("SUPERBOOM_TNT", "SUPERBOOM"),
            Map.entry("INFINITE_SUPERBOOM_TNT", "SUPERBOOM"),
            // Name-derived keys (a stack with no Skyblock id): the old names and the "InfiniBoom" / "InfiniLeap" renames (fromName drops the trademark sign).
            Map.entry("INFINITYBOOM_TNT", "SUPERBOOM"),
            Map.entry("INFINIBOOM_TNT", "SUPERBOOM"),
            Map.entry("INFINILEAP", "SPIRIT_LEAP"));

    private ItemIdentity() {
    }

    /** The family key for an identity, or the identity itself when in no family. Strips {@code STARRED_} as {@link #of} does: SAVED ROUTE identities may still hold it. */
    public static String family(String identity) {
        if (identity == null) {
            return null;
        }
        String key = ItemNbt.baseId(identity.trim().toUpperCase(Locale.ROOT));
        return FAMILIES.getOrDefault(key, key);
    }

    /** @return the identity string, or null for an empty stack. */
    public static String of(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        String id = skyblockId(stack);
        if (id != null && !id.isBlank()) {
            return ItemNbt.baseId(id.trim().toUpperCase(Locale.ROOT));
        }
        return fromName(stack.getHoverName().getString());
    }

    /** Display-name fallback: strips formatting, stars, master-star pips and one leading reforge word. */
    public static String fromName(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.replaceAll("§.", "");
        s = s.replace("✪", "");                       // ✪ dungeon stars
        s = s.replace("™", "");                        // ™ (0.27.2: "InfiniBoom™ TNT", "InfiniLeap™")
        s = s.replaceAll("[➊-➎]", "");            // ➊..➎ master-star pips (RevertMasterStarsFeature)
        s = s.trim().replaceAll("\\s+", " ");
        if (s.isEmpty()) {
            return null;
        }
        int space = s.indexOf(' ');
        if (space > 0 && REFORGES.contains(s.substring(0, space).toLowerCase(Locale.ROOT))) {
            s = s.substring(space + 1).trim();
        }
        return s.isEmpty() ? null : s.toUpperCase(Locale.ROOT).replace(' ', '_');
    }

    /**
     * Whether a stack satisfies a node's recorded item. The family widening lives HERE, not in {@link #of}, which Auto Sell, the
     * Inventory Sorter, Armor Dye and the mining profit tracker also key on; only {@link #findHotbarSlot} reaches this.
     */
    public static boolean matches(ItemStack stack, String identity) {
        if (identity == null) {
            return false;
        }
        String id = of(stack);
        if (id == null) {
            return false;
        }
        if (id.equalsIgnoreCase(identity)) {
            return true;
        }
        String a = family(id);
        String b = family(identity);
        return a != null && a.equals(b);
    }

    /** Hotbar slot (0-8) holding an item with this identity, or -1. */
    public static int findHotbarSlot(LocalPlayer player, String identity) {
        if (player == null || identity == null) {
            return -1;
        }
        for (int slot = 0; slot <= 8; slot++) {
            if (matches(player.getInventory().getItem(slot), identity)) {
                return slot;
            }
        }
        logMiss(identity);
        return -1;
    }

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autoroutes");
    private static String lastMissKey;
    private static long lastMissTick;

    /** No hotbar slot holds {@code identity}: once per identity per 20 ticks (callers ask every tick while waiting). */
    private static void logMiss(String identity) {
        long now = com.killer560.hub.util.SessionRecorderSink.tick();
        if (identity.equals(lastMissKey) && now - lastMissTick < 20) {
            return;
        }
        lastMissKey = identity;
        lastMissTick = now;
        LOGGER.info("[AutoRoutes] item lookup: no hotbar slot holds {} (family {})", identity, family(identity));
    }

    /** An empty hotbar slot (0-8) for an empty-hand click: the selected one if it is empty, else the first, or -1. */
    public static int findEmptyHotbarSlot(LocalPlayer player) {
        if (player == null) {
            return -1;
        }
        int selected = player.getInventory().getSelectedSlot();
        if (selected >= 0 && selected <= 8 && player.getInventory().getItem(selected).isEmpty()) {
            return selected;
        }
        for (int slot = 0; slot <= 8; slot++) {
            if (player.getInventory().getItem(slot).isEmpty()) {
                return slot;
            }
        }
        return -1;
    }

    /** Raw Skyblock id ({@code ExtraAttributes.id}), or null - same read as {@code ItemProtect.skyblockId}. */
    public static String skyblockId(ItemStack stack) {
        return ItemNbt.skyblockId(stack);
    }

    /** The Dungeon Breaker's Skyblock id - what a breaker node swaps to and breaker edit mode answers to. */
    public static final String BREAKER_ID = "DUNGEONBREAKER";

    /** True for the Dungeon Breaker, by its Skyblock id (the breaker node's own match). */
    public static boolean isDungeonBreaker(ItemStack stack) {
        String id = skyblockId(stack);
        return id != null && id.equalsIgnoreCase(BREAKER_ID);
    }

    /** True for an etherwarp-capable item (AOTV/AOTE with the {@code ethermerge} tag, or an Etherwarp Conduit) -
     *  the same test {@code EtherwarpHopper.hotbarItem} makes, on one stack. */
    public static boolean isEtherwarpItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        CompoundTag tag = ItemNbt.view(stack); // read only, no deep copy
        if (tag == null) {
            return false;
        }
        return tag.getIntOr("ethermerge", 0) == 1 || "ETHERWARP_CONDUIT".equals(tag.getStringOr("id", null));
    }

    /** Hotbar slot of the first etherwarp-capable item, or -1. */
    public static int findEtherwarpSlot(LocalPlayer player) {
        if (player == null) {
            return -1;
        }
        for (int slot = 0; slot <= 8; slot++) {
            if (isEtherwarpItem(player.getInventory().getItem(slot))) {
                return slot;
            }
        }
        return -1;
    }

    /** Hotbar slot holding any of these Skyblock ids, fragged or not (the reference {@code SwapManager.swapById} order), or -1. */
    public static int findHotbarSlotById(LocalPlayer player, String... ids) {
        if (player == null) {
            return -1;
        }
        for (String want : ids) {
            String base = ItemNbt.baseId(want);
            for (int slot = 0; slot <= 8; slot++) {
                String id = ItemNbt.baseId(player.getInventory().getItem(slot));
                if (id != null && id.equalsIgnoreCase(base)) {
                    return slot;
                }
            }
        }
        return -1;
    }
    private static final String[] SUPERBOOM_IDS = {"INFINITE_SUPERBOOM_TNT", "SUPERBOOM_TNT"};

    /** The hotbar slot of a Superboom (infinite or plain), or -1. */
    public static int superboomSlot(net.minecraft.client.player.LocalPlayer player) {
        return findHotbarSlotById(player, SUPERBOOM_IDS);
    }

    /** The Superbooms in the hotbar, {@link Integer#MAX_VALUE} with an infinite one. */
    public static int superbooms(net.minecraft.client.player.LocalPlayer player) {
        int n = 0;
        for (int slot = 0; slot <= 8; slot++) {
            net.minecraft.world.item.ItemStack stack = player.getInventory().getItem(slot);
            String id = ItemNbt.baseId(stack);
            if (SUPERBOOM_IDS[0].equalsIgnoreCase(id)) {
                return Integer.MAX_VALUE;
            }
            n += SUPERBOOM_IDS[1].equalsIgnoreCase(id) ? stack.getCount() : 0;
        }
        return n;
    }

}
