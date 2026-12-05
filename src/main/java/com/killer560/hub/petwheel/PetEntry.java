package com.killer560.hub.petwheel;

/**
 * One pet read off the real {@code /pets} menu, identified by its item's {@code ExtraAttributes.uuid} (name + rarity is
 * not unique).
 *
 * @param uuid      never null/blank; an item without one never becomes a PetEntry
 * @param name      display name without the "[Lvl N]" prefix
 * @param tier      rarity token from {@code petInfo}, or null
 * @param level     parsed from the "[Lvl N]" prefix, or -1
 * @param skinValue base64 {@code textures} property for the head icon, or null for a plain head
 */
public record PetEntry(String uuid, String name, String tier, int level, String skinValue) {

    public PetEntry {
        if (uuid == null || uuid.isBlank()) {
            throw new IllegalArgumentException("PetEntry requires a non-blank ExtraAttributes uuid");
        }
        name = name == null || name.isBlank() ? "Unknown Pet" : name;
    }

    /** A short label such as {@code "[Lvl 100] Golden Dragon"}, or just the name. */
    public String shortLabel() { return level >= 0 ? "[Lvl " + level + "] " + name : name; }

    /** Merges freshly-scanned fields onto this entry: a field the fresh read has wins, else the old value is kept. */
    public PetEntry mergedWith(PetEntry fresh) {
        return new PetEntry(
                uuid,
                fresh.name != null && !fresh.name.equals("Unknown Pet") ? fresh.name : name,
                fresh.tier != null ? fresh.tier : tier,
                fresh.level >= 0 ? fresh.level : level,
                fresh.skinValue != null ? fresh.skinValue : skinValue
        );
    }
}
