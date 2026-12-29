package com.killer560.hub.abilitycooldown;

import com.killer560.hub.util.ItemNbt;

import java.util.Locale;

/**
 * The Skyblock item-ability to cooldown table. Constant names match the source table so the two can be diffed
 * when it is updated. Ragnarock Axe ({@code ragaxe}) and the death-save masks and pet ({@code maskinvincibility})
 * are timed by their own packages, so two timers never disagree. Wither Impact is the only scroll ability
 * timed here, see {@code AbilityCooldownState#hasAllWitherComboScrolls}.
 */
public enum ItemAbility {

    WITHER_IMPACT("Wither Impact", 5, true, true),

    GYROKINETIC_WAND_LEFT("Gyrokinetic Wand (Left)", 30, true, false, "GYROKINETIC_WAND"),
    GYROKINETIC_WAND_RIGHT("Gyrokinetic Wand (Right)", 10, true, false, "GYROKINETIC_WAND"),
    GIANTS_SWORD("Giants Sword", 30, true, false),
    ICE_SPRAY_WAND("Ice Spray Wand", 5, true, false),
    WAND_OF_ATONEMENT("Wand of Atonement", 7, true, true,
            "WAND_OF_HEALING", "WAND_OF_MENDING", "WAND_OF_RESTORATION"),
    SHADOW_FURY("Shadow Fury", 15, true, false),
    FIRE_FREEZE_STAFF("Fire Freeze Staff", 10, true, false),
    WITHER_CLOAK("Wither Cloak", 10, true, false),
    /** A 3 s placed phase then a 17 s cooldown, see {@link AbilityCooldownState}. */
    TACTICAL_INSERTION("Tactical Insertion", 20, true, false),
    WEIRD_TUBA("Weird Tuba", 20, true, false),
    WEIRDER_TUBA("Weirder Tuba", 20, true, false),
    SOUL_ESOWARD("Soul Esoward", 20, true, false),
    SWORD_OF_BAD_HEALTH("Sword of Bad Health", 5, true, false),
    STARLIGHT_WAND("Starlight Wand", 2, true, false),
    HOLY_ICE("Holy Ice", 4, true, false),

    SOS_FLARE("SOS Flare", 10, false, false),
    ALERT_FLARE("Alert Flare", 20, false, false, "WARNING_FLARE"),
    GOLEM_SWORD("Golem Sword", 60, false, false),
    END_STONE_SWORD("End Stone Sword", 5, false, false),
    PIGMAN_SWORD("Piglin Sword", 5, false, false),
    EMBER_ROD("Ember Rod", 30, false, false),
    STAFF_OF_THE_VOLCANO("Staff of the Volcano", 30, false, false),
    VOODOO_DOLL("Voodoo Doll", 5, false, false),
    VOODOO_DOLL_WILTED("Wilted Voodoo Doll", 3, false, false),
    FIRE_FURY_STAFF("Fire Fury Staff", 20, false, false),
    ROYAL_PIGEON("Royal Pigeon", 5, false, false),
    WAND_OF_STRENGTH("Wand of Strength", 10, false, false),
    TOTEM_OF_CORRUPTION("Totem of Corruption", 20, false, false),
    ENRAGER("Enrager", 20, false, false),

    // Abilities with no sound: detected from the action bar's "-N Mana (Name)" line.
    ENDER_BOW("Ender Bow", 5, true, false, "Ender Warp", true),
    LIVID_DAGGER("Livid Dagger", 5, true, false, "Throw", true),
    FIRE_VEIL("Fire Veil Wand", 5, true, false, "Fire Veil", true),
    INK_WAND("Ink Wand", 30, false, false, "Ink Bomb", true),
    ROGUE_SWORD("Rogue Sword", 30, false, true, "Speed Boost", true),
    TALBOTS_THEODOLITE("Talbots Theodolite", 10, false, false, "Track", true),
    ATOMSPLIT_KATANA("Atomsplit Katana", 4, true, true, "Soulcry", true),
    ECHO("Ancestral Spade", 3, false, false, "Echo", true);

    private final String label;
    private final int cooldownSeconds;
    private final boolean dungeon;
    private final boolean ignoreMageReduction;
    /** Extra Skyblock item ids that also count as this ability; the constant's own name always does. */
    private final String[] extraItemIds;
    /** The name in the action bar's "-N Mana (Name)" line, or null if this one is sound-detected. */
    private final String actionBarName;

    ItemAbility(String label, int cooldownSeconds, boolean dungeon, boolean ignoreMageReduction,
                String... extraItemIds) {
        this.label = label;
        this.cooldownSeconds = cooldownSeconds;
        this.dungeon = dungeon;
        this.ignoreMageReduction = ignoreMageReduction;
        this.extraItemIds = extraItemIds;
        this.actionBarName = null;
    }

    ItemAbility(String label, int cooldownSeconds, boolean dungeon, boolean ignoreMageReduction,
                String actionBarName, boolean actionBarDetected) {
        this.label = label;
        this.cooldownSeconds = cooldownSeconds;
        this.dungeon = dungeon;
        this.ignoreMageReduction = ignoreMageReduction;
        this.extraItemIds = new String[0];
        this.actionBarName = actionBarDetected ? actionBarName : null;
    }

    public String label() {
        return label;
    }

    public int cooldownSeconds() {
        return cooldownSeconds;
    }

    /** Base cooldown in ms, before any mage reduction. */
    public long baseCooldownMs() {
        return cooldownSeconds * 1000L;
    }

    /** Drives the "Dungeon Abilities Only" filter. */
    public boolean isDungeon() {
        return dungeon;
    }

    public boolean ignoresMageReduction() {
        return ignoreMageReduction;
    }

    public String actionBarName() {
        return actionBarName;
    }

    public boolean matchesItem(String skyblockId) {
        String held = ItemNbt.baseId(skyblockId);
        if (held == null) {
            return false;
        }
        if (held.equals(name())) {
            return true;
        }
        for (String id : extraItemIds) {
            if (held.equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** Stable key for the config file, so renaming a label never loses a saved toggle. */
    public String configKey() {
        return name().toLowerCase(Locale.ROOT);
    }
}
