package com.killer560.hub.bloodcamp;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The Watcher's blood mobs by name, so mobs that landed while he was far away are tracked: the undead he summons on every
 * floor, the Wandering Soul, the reincarnated bosses from Floor III on and the Floor VII Sadan giants.
 * <p>
 * Matched on a mob's name-tag armor stand, anchored on the whole line: an optional "[Lv123] " prefix, the exact name, an
 * optional health and the heart ending every mob name tag. The stand is mapped to its mob as Dungeon Mob Highlight maps
 * starred stands. A player-model NPC (version-2 UUID) named exactly one of the names counts too.
 */
public final class BloodMobNames {

    static final List<String> NAMES = List.of(
            // undead, every floor
            "Mr. Dead", "Revoker", "Tear", "Skull", "Walker", "Cannibal", "Frost", "Putrid", "Reaper", "Vader", "Flamer",
            "Freak", "Leech", "Mute", "Ooze", "Parasite", "Psycho", "Wandering Soul", "Doze", "Fels",
            // "Watchful Eye" is not listed: it is never a blood mob.
            // reincarnated bosses (Floor III on)
            "Bonzo", "Scarf", "Spirit Bear", "Livid",
            // Floor VII: Sadan's giants. The reanimated one's tag reads just "Giant" after its affix ("Boomer Giant 25.3M❤").
            "Bigfoot", "Jolly Pink Giant", "L.A.S.R.", "The Diamond Giant", "Giant");

    private static final Set<String> NAME_SET = Set.copyOf(NAMES);

    /** The names, undead first (the sim's blood camp names its mobs from these). */
    public static List<String> names() {
        return NAMES;
    }

    // Hypixel puts an affix word before some names ("Stormy Doze"), so one optional capitalized word may come first. Before
    // that, mob-type icons: up to two runs of at most four symbol characters (no letter, digit or space, so a chat-style
    // "[VIP] Name:" still fails), each followed by a space.
    static final Pattern TAG = Pattern.compile("^(?:\\[Lv\\d{1,4}] )?(?:[^\\sA-Za-z0-9\\[\\]:]{1,4} ){0,2}(?:[A-Z][a-z]+ )?("
            + String.join("|",
            NAMES.stream().map(Pattern::quote).toList())
            + ")(?: \\d{1,4}(?:[.,]\\d{1,3})?[kMB]?(?:/\\d{1,4}(?:[.,]\\d{1,3})?[kMB]?)?)?❤$");

    private BloodMobNames() {
    }

    /** Whether a stripped name-tag line names a blood mob. */
    static boolean isBloodTag(String plain) {
        return plain != null && plain.length() <= 64 && TAG.matcher(plain).matches();
    }

    /** The blood mob a matching name-tag stand belongs to, or null. */
    static Entity mobFor(Minecraft client, ArmorStand stand) {
        Entity byId = client.level.getEntity(stand.getId() - 1);
        if (isMob(client, byId) && tagBelongsTo(stand, byId)) {
            return byId;
        }
        List<Entity> below = client.level.getEntities(stand, stand.getBoundingBox().inflate(0.3, 0.0, 0.3)
                .expandTowards(0.0, -2.5, 0.0), e -> !(e instanceof ArmorStand) && !(e instanceof ExperienceOrb));
        for (Entity e : below) {
            if (isMob(client, e)) {
                return e;
            }
        }
        return null;
    }

    /** A mob one id below a name tag is that tag's only when the tag stands on it (ids run across the whole floor). Giants carry the tag 12 blocks up. */
    static boolean tagBelongsTo(ArmorStand stand, Entity mob) {
        double dx = stand.getX() - mob.getX();
        double dz = stand.getZ() - mob.getZ();
        double dy = stand.getY() - mob.getY();
        return dx * dx + dz * dz <= 9.0 && dy > -1.0 && dy < 16.0;
    }

    /** A player-model NPC named exactly as a blood mob. */
    static boolean isNamedNpc(Minecraft client, Entity e) {
        return e instanceof Player p && p != client.player && p.getUUID().version() == 2
                && NAME_SET.contains(p.getName().getString());
    }

    private static boolean isMob(Minecraft client, Entity e) {
        if (!(e instanceof LivingEntity) || e instanceof ArmorStand || e == client.player || !e.isAlive()) {
            return false;
        }
        return !(e instanceof Player p) || p.getUUID().version() == 2;
    }
}
