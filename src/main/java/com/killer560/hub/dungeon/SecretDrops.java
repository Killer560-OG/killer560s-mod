package com.killer560.hub.dungeon;

import java.util.List;

/** The item drops that count as a dungeon secret. */
public final class SecretDrops {

    public static final List<String> NAMES = List.of(
            "Health Potion VIII Splash Potion", "Healing Potion 8 Splash Potion",
            "Healing Potion VIII Splash Potion", "Healing VIII Splash Potion",
            "Healing 8 Splash Potion", "Decoy", "Inflatable Jerry", "Spirit Leap",
            "Trap", "Training Weights", "Defuse Kit", "Dungeon Chest Key",
            "Treasure Talisman", "Revive Stone", "Architect's First Draft",
            "Secret Dye", "Candycomb");

    private SecretDrops() {
    }

    /** Whether an item with this (formatting-stripped) name is one of the dungeon secret item drops. */
    public static boolean isDungeonItemDrop(String name) {
        return name != null && NAMES.contains(name);
    }
}
