package com.killer560.hub.onlinecount;

import com.killer560.hub.compat.McItems;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.util.Map;

/** The item drawn beside each place on the Online Now screen: one for every name the relay sends, the map for a new one. */
final class OnlineIcons {

    private OnlineIcons() {
    }

    private static final Map<String, Item> ICONS = Map.ofEntries(
            Map.entry("Private Island", Items.GRASS_BLOCK),
            Map.entry("Garden", Items.SUNFLOWER),
            Map.entry("Hub", Items.BELL),
            Map.entry("The Barn", Items.WHEAT),
            Map.entry("The Farming Islands", Items.HAY_BLOCK),
            Map.entry("The Park", Items.JUNGLE_SAPLING),
            Map.entry("Gold Mine", Items.GOLD_ORE),
            Map.entry("Golemforge", Items.GOLD_ORE), // the Gold Mine's new name
            Map.entry("Deep Caverns", Items.DIAMOND_ORE),
            Map.entry("Dwarven Mines", Items.PRISMARINE),
            Map.entry("Glacite Tunnels", Items.PACKED_ICE),
            Map.entry("Crystal Hollows", Items.AMETHYST_CLUSTER),
            Map.entry("Mineshaft", Items.MINECART),
            Map.entry("Spider's Den", Items.COBWEB),
            Map.entry("The End", Items.END_STONE),
            Map.entry("Crimson Isle", Items.MAGMA_BLOCK),
            Map.entry("Kuudra", Items.MAGMA_CREAM),
            Map.entry("Dungeon Hub", Items.BONE),
            Map.entry("Catacombs", Items.SKELETON_SKULL),
            Map.entry("Jerry's Workshop", Items.SNOW_BLOCK),
            Map.entry("The Rift", Items.CRYING_OBSIDIAN),
            Map.entry("Dark Auction", Items.GOLD_INGOT),
            Map.entry("Galatea", Items.MANGROVE_PROPAGULE),
            Map.entry("Backwater Bayou", Items.LILY_PAD),
            Map.entry("Fishing Outpost", Items.FISHING_ROD),
            Map.entry("Instanced", Items.IRON_DOOR),
            Map.entry("Skyblock", Items.NETHER_STAR),
            Map.entry("Hypixel (not Skyblock)", Items.COMPASS),
            Map.entry("Main Lobby", Items.COMPASS),
            Map.entry("Limbo", Items.CLOCK),
            Map.entry("Main Menu", Items.PAINTING),
            Map.entry("Singleplayer", Items.IRON_PICKAXE),
            Map.entry("Other Server", Items.RECOVERY_COMPASS),
            Map.entry("Bed Wars", McItems.RED_BED),
            Map.entry("SkyWars", Items.ENDER_EYE),
            Map.entry("Duels", Items.IRON_SWORD),
            Map.entry("Murder Mystery", Items.BOW),
            Map.entry("Build Battle", Items.CRAFTING_TABLE),
            Map.entry("TNT Games", Items.TNT),
            Map.entry("Arcade Games", Items.SLIME_BALL),
            Map.entry("Mega Walls", Items.SOUL_SAND),
            Map.entry("Smash Heroes", Items.PLAYER_HEAD),
            Map.entry("Blitz SG", Items.DIAMOND_SWORD),
            Map.entry("UHC Champions", Items.GOLDEN_APPLE),
            Map.entry("Speed UHC", Items.GOLDEN_CARROT),
            Map.entry("Cops and Crims", Items.IRON_BARS),
            Map.entry("Warlords", Items.STONE_AXE),
            Map.entry("VampireZ", Items.ROTTEN_FLESH),
            Map.entry("Arena Brawl", Items.BLAZE_POWDER),
            Map.entry("The Walls", Items.SAND),
            Map.entry("Paintball", Items.SNOWBALL),
            Map.entry("Quakecraft", Items.FIREWORK_ROCKET),
            Map.entry("Turbo Kart Racers", Items.RAIL),
            Map.entry("Wool Wars", McItems.WHITE_WOOL),
            Map.entry("Wool Games", McItems.WHITE_WOOL),
            Map.entry("Housing", Items.DARK_OAK_DOOR),
            Map.entry("The Pit", Items.DIRT),
            Map.entry("Prototype", Items.ANVIL));

    /** The icon for a place: its own, the Catacombs' for a floor, its game's for "Bed Wars Lobby" or "SkyWars (Solo)". */
    static Item of(String place) {
        Item own = ICONS.get(place);
        if (own != null) return own;
        if (place.startsWith("Catacombs ")) return Items.SKELETON_SKULL;
        int mode = place.indexOf(" (");
        String game = mode > 0 ? place.substring(0, mode)
                : place.endsWith(" Lobby") ? place.substring(0, place.length() - 6) : place;
        return ICONS.getOrDefault(game, Items.MAP);
    }
}
