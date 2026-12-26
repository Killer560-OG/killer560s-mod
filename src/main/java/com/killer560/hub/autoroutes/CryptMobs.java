package com.killer560.hub.autoroutes;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which living mobs are a crypt's undead (or a prince): what a Spirit Sceptre CRYPT node aims at once its first uses
 * have gone down (killer560, 2026-10-15: "make the crypt node follow the same logic as bat where it will try to look at
 * a crypt as well").
 *
 * <p>Told by NAME, never by "a mob that appeared near me": entering a room brings every mob in it into tracking range at
 * once, so a spawn cannot be told from a mob coming into view. Hypixel names a crypt's undead on its name-tag armor stand,
 * {@code ⚔ Crypt Undead 512.6k❤}, with no star (it does not count toward the clear); a prince has a first name and his
 * health in full, {@code ⚔ Prince Alexander 60,000❤}. The Admin room's crypts name theirs after a staff member, so the one
 * Auto Clear lets out itself is found by its tomb ({@link #outOfTomb}). The sim's own crypt mob carries the same tag as its
 * custom name ({@code roomsim.SimMobs.spawnCrypt}), read the same way.
 */
public final class CryptMobs {

    /**
     * The whole tag: an optional icon of one to three symbols (no letter, digit or space, so no {@code [VIP] Name:} chat
     * prefix fits), Crypt Undead or a prince with his first name, a space, the health (in full with commas, or short with
     * k / M / B) and the heart. Anchored, every quantifier bounded.
     */
    static final Pattern TAG = Pattern.compile("^(?:[^\\sA-Za-z0-9]{1,3} )?(Crypt Undead|Prince(?: [A-Z][a-z]{1,15})?) "
            + "(?:\\d{1,3}(?:,\\d{3}){1,3}|\\d{1,4}(?:\\.\\d{1,3})?[kMB]?)❤$");

    /** Crypt mobs whose death sound was heard: their bodies stay alive in the client for up to a dozen ticks after it. */
    private static final Set<Integer> heardDead = new HashSet<>();
    private static ClientLevel heardLevel;

    private CryptMobs() {
    }

    /**
     * A death sound (util/ReaderHooks): the server plays it where the mob dies, in the tick it dies, long before the body
     * goes or the tab list counts it. The nearest mob of the kind that makes that sound is the one that died, a dying one or
     * a teammate too, so a mob that falls beside a crypt's undead is not taken for it, nor one inside its name tag.
     */
    static void onSound(ClientboundSoundPacket packet) {
        Minecraft client = Minecraft.getInstance();
        String sound = packet.getSound().value().location().getPath();
        if (client.level == null || !sound.endsWith(".death")) {
            return;
        }
        if (heardLevel != client.level) {
            heardLevel = client.level;
            heardDead.clear();
        }
        Vec3 at = new Vec3(packet.getX(), packet.getY(), packet.getZ());
        LivingEntity died = null;
        for (LivingEntity e : client.level.getEntitiesOfClass(LivingEntity.class, AABB.ofSize(at, 6, 6, 6),
                l -> !heardDead.contains(l.getId())
                        && sound.equals("entity." + EntityType.getKey(l.getType()).getPath() + ".death"))) {
            if (died == null || e.distanceToSqr(at) < died.distanceToSqr(at)) {
                died = e;
            }
        }
        if (died != null && !(died instanceof Bat) && !otherTag(client, died) && tagged(client, died, false)) {
            if (com.killer560.hub.modules.Modules.installed("scorecalc")) {
                com.killer560.hub.scorecalc.EarlyCounts.cryptDied();
            }
            heardDead.add(died.getId());
            // A prince too: only the run's first one gets a chat line, the rest would wait for the tab list.
            AwaitEvents.onCryptHeard(tagged(client, died, true));
        }
    }

    /** The mob has a name tag of its own, and it is no crypt mob's: the crypt tag it stands in is another mob's. */
    private static boolean otherTag(Minecraft client, LivingEntity mob) {
        ArmorStand own = com.killer560.hub.modules.Modules.installed("mobesp")
                ? com.killer560.hub.mobesp.MobEspFeature.tagAfter(client, mob) : null;
        return own != null && !isCryptName(own.getCustomName().getString());
    }

    /** The server said this mob of his world died ({@link #onSound}), whatever the client still shows. */
    public static boolean heardDead(int id) {
        return heardLevel == Minecraft.getInstance().level && heardDead.contains(id);
    }

    /** Whether a mob or name-tag name (formatting codes stripped) is a crypt undead's or a prince's tag. */
    static boolean isCryptName(String raw) {
        if (raw == null) {
            return false;
        }
        String name = ChatFormatting.stripFormatting(raw).trim();
        return name.length() <= 48 && TAG.matcher(name).matches();
    }

    /** A body left standing after its mob died ({@code mobesp.GhostMobs}). */
    static boolean deadBody(Entity e) {
        return com.killer560.hub.modules.Modules.installed("mobesp") && com.killer560.hub.mobesp.GhostMobs.dead(e);
    }

    /** A living mob that can be a crypt's undead at all: not an armor stand, bat, him, or a real player. */
    private static boolean candidate(Minecraft client, Entity e) {
        if (!(e instanceof LivingEntity l) || e instanceof ArmorStand || e instanceof Bat || e == client.player || !l.isAlive() || l.isRemoved() || l.isDeadOrDying()
                || heardDead(e.getId()) || deadBody(e)) {
            return false;
        }
        // Hypixel's NPC-style mobs are players too, but with no person's id.
        return !(e instanceof Player p) || !com.killer560.hub.util.PlayerKind.isPersonId(p.getUUID());
    }

    /**
     * Every crypt undead / prince alive within {@code range} blocks of him, by its own name or the name-tag stand
     * floating over it.
     */
    static List<LivingEntity> near(Minecraft client, LocalPlayer player, double range) {
        return near(client, player, range, false);
    }

    /** {@link #near} but only a Prince (prince-step-1202: Auto Clear kills the prince a tomb it opened gives). */
    public static List<LivingEntity> princeNear(Minecraft client, LocalPlayer player, double range) {
        return near(client, player, range, true);
    }

    /** Every crypt undead or prince alive within {@code range} blocks (crypt-step-1204: Auto Clear kills what a crypt it opened gives). */
    public static List<LivingEntity> cryptNear(Minecraft client, LocalPlayer player, double range) {
        return near(client, player, range, false);
    }

    /** {@code id}'s mob while it lives and can be a crypt's; null when it is gone. */
    public static LivingEntity living(Minecraft client, int id) {
        return client.level.getEntity(id) instanceof LivingEntity l && candidate(client, l) ? l : null;
    }

    /**
     * The mobs a tomb gave, in {@code tomb}: those with a crypt mob's tag, and whatever its name one in his client no longer
     * than {@code maxAge} ticks. He stands at the tomb when it opens, so a mob that new there can only have come out of it.
     */
    public static List<LivingEntity> outOfTomb(Minecraft client, AABB tomb, long maxAge) {
        return client.level.getEntitiesOfClass(LivingEntity.class, tomb,
                l -> candidate(client, l) && (l.tickCount <= maxAge || tagged(client, l, false)));
    }

    private static boolean named(String raw, boolean princeOnly) {
        return isCryptName(raw) && (!princeOnly || ChatFormatting.stripFormatting(raw).contains("Prince"));
    }

    private static List<LivingEntity> near(Minecraft client, LocalPlayer player, double range, boolean princeOnly) {
        List<LivingEntity> out = new ArrayList<>();
        if (client.level == null) {
            return out;
        }
        double r2 = range * range;
        for (Entity e : client.level.entitiesForRendering()) {
            if (!candidate(client, e) || e.distanceToSqr(player) > r2) {
                continue;
            }
            if (tagged(client, (LivingEntity) e, princeOnly)) {
                out.add((LivingEntity) e);
            }
        }
        return out;
    }

    /** The mob's own name, or a named armor stand over it (Hypixel's name tag), reads as a crypt mob. */
    private static boolean tagged(Minecraft client, LivingEntity mob, boolean princeOnly) {
        if (named(mob.getName().getString(), princeOnly)
                || mob.hasCustomName() && named(mob.getCustomName().getString(), princeOnly)) {
            return true;
        }
        AABB box = mob.getBoundingBox();
        AABB over = new AABB(box.minX - 0.4, box.minY, box.minZ - 0.4, box.maxX + 0.4, box.maxY + 1.5, box.maxZ + 0.4);
        for (ArmorStand stand : client.level.getEntitiesOfClass(ArmorStand.class, over, ArmorStand::hasCustomName)) {
            if (named(stand.getCustomName().getString(), princeOnly)) {
                return true;
            }
        }
        return false;
    }
}
