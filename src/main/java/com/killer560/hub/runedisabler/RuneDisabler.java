package com.killer560.hub.runedisabler;

import com.killer560.hub.compat.McEntities;
import com.killer560.hub.compat.McPackets;
import com.killer560.hub.islands.IslandConfig;
import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.runedisabler.Rune.Place;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.PlayerKind;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientEntityEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundLevelParticlesPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

/**
 * Rune Disabler: the effects of the runes that are switched off are not drawn. Display only, and every other reader has
 * had the packet by then (see the mixin's priority).
 *
 * <p>No packet names the rune it belongs to. His own items do (the {@code runes} tag), so his effects are known by rune,
 * place and particle. Other players' items come without the tag: theirs are matched by the look around the player, never
 * in a dungeon or Kuudra, where mechanics play at the same spots, unless the item's lore still names the rune. Anything
 * that could be something else is drawn.
 */
public final class RuneDisabler {

    public static final IslandConfig CFG = config();
    /** How often an effect of each rune was hidden, by ordinal (testkit, logger). */
    public static final int[] HIDDEN = new int[Rune.ALL.length];

    /** Ticks an effect may come after its rune left his hand or armor, and a kill's effect after the kill. */
    private static final int LINGER = 40, KILL_TICKS = 60;
    /** His last positions: an effect plays where the server had him, a ping ago. */
    private static final int TRAIL = 20;
    /** In the order of the first three {@link Place}s; the hand carries the other three. */
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.FEET, EquipmentSlot.CHEST, EquipmentSlot.HEAD, EquipmentSlot.MAINHAND};
    private static final int WORN = 3, HAND = 3;
    private static final Place[] PLACES = Place.values();

    private static int bit;
    private static final boolean[] OFF = new boolean[Rune.ALL.length];
    /** Per {@link Place}: the looks of the disabled runes other players' effects may be matched by. */
    private static final int[] BY_LOOK = new int[PLACES.length];
    private static boolean own, others;
    /** False while no rune is switched off: nothing is read then. */
    private static boolean any;

    private static ClientLevel level;
    private static int now;
    private static final double[] X = new double[TRAIL], Y = new double[TRAIL], Z = new double[TRAIL];
    private static final Wearer ME = new Wearer();
    /** His last rune of each {@link Place} and the tick it was last worn or held. */
    private static final Rune[] LAST = new Rune[PLACES.length];
    private static final int[] LAST_AT = new int[PLACES.length];
    private static final Int2ObjectOpenHashMap<Wearer> WEARERS = new Int2ObjectOpenHashMap<>();
    /** The looks of the disabled runes that other players' lore names. */
    private static int byLore;
    private static final List<Shot> SHOTS = new ArrayList<>();
    private static final List<Held> HELD = new ArrayList<>();
    private static final ArrayDeque<Kill> KILLS = new ArrayDeque<>();
    /** The block he hit last with a runed tool, and when. */
    private static BlockPos chopped;
    private static int choppedAt;
    private static boolean dungeon, guarded, end;
    private static int lookups;
    /** The looks that may be hidden right now: a particle of any other family passes after one lookup. */
    private static int need;

    private RuneDisabler() {
    }

    private static IslandConfig config() {
        IslandConfig cfg = IslandConfig.of("runedisabler", "settings").flag("own", true).flag("others", true);
        for (Rune r : Rune.ALL) {
            cfg.flag(r.key, false);
        }
        return cfg;
    }

    static void register() {
        bit = FeatureBits.register("Rune Disabler", RuneDisabler::reload);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("Rune Disabler", bit, RuneDisabler::tick));
        ClientEntityEvents.ENTITY_LOAD.register((e, w) -> {
            if (e instanceof AbstractArrow a && FeatureBits.on(bit)) {
                shot(a);
            }
        });
    }

    /** The FeatureBits gate, asked again after every change of a setting, so the switches are read here too. */
    private static boolean reload() {
        if (!CFG.isEnabledRaw()) {
            return false;
        }
        own = CFG.on("own");
        others = CFG.on("others");
        Arrays.fill(BY_LOOK, 0);
        any = false;
        for (Rune r : Rune.ALL) {
            boolean off = r.offered() && CFG.on(r.key);
            OFF[r.ordinal()] = off;
            any |= off;
            if (off && others && r.named && r.place != Place.CHOP) {
                BY_LOOK[r.place.ordinal()] |= r.looks;
            }
        }
        return true;
    }

    // ---- what is known each tick -------------------------------------------------------------------------------------

    private static void tick(Minecraft mc) {
        LocalPlayer me = mc.player;
        if (mc.level != level) {
            clear();
            level = mc.level;
        }
        boolean on = me != null && level != null && FeatureBits.on(bit) && any && CFG.isEnabled();
        now++;
        if (!HELD.isEmpty()) {
            settle(mc, on);
        }
        if (!on) {
            clear();
            return;
        }
        int i = now % TRAIL;
        X[i] = me.getX();
        Y[i] = me.getY();
        Z[i] = me.getZ();
        if (now == 1) {
            Arrays.fill(X, X[i]);
            Arrays.fill(Y, Y[i]);
            Arrays.fill(Z, Z[i]);
        }
        if (now % 10 == 1) {
            dungeon = DungeonState.isInDungeon();
            guarded = dungeon || IslandDetector.inKuudra();
            end = "THE_END".equals(IslandDetector.graphIsland());
        }
        if (now % 20 == 1) {
            readOthers(me);
        }
        ME.read(me, false);
        for (Rune r : ME.runes) {
            if (r != null) {
                LAST[r.place.ordinal()] = r;
                LAST_AT[r.place.ordinal()] = now;
            }
        }
        int looks = 0;
        for (int p = 0; p < LAST.length; p++) {
            if (LAST[p] != null && now - LAST_AT[p] > LINGER) {
                LAST[p] = null;
            }
            if (LAST[p] != null && hides(LAST[p], true)) {
                looks |= LAST[p].looks;
            }
            looks |= guarded ? byLore : BY_LOOK[p];
        }
        // The mage beam is firework particles, and it starts at a player.
        need = dungeon ? looks & ~Looks.FIREWORK : looks;
        if (LAST[Place.CHOP.ordinal()] != null && mc.options.keyAttack.isDown() && mc.hitResult instanceof BlockHitResult hit
                && hit.getType() == HitResult.Type.BLOCK) {
            chopped = hit.getBlockPos();
            choppedAt = now;
        }
        if (!SHOTS.isEmpty()) {
            SHOTS.removeIf(s -> s.arrow.isRemoved());
        }
        while (!KILLS.isEmpty() && (KILLS.size() > 32 || now - KILLS.peekFirst().at > KILL_TICKS)) {
            KILLS.pollFirst();
        }
        lookups = 0;
    }

    private static void clear() {
        level = null;
        now = 0;
        need = 0;
        byLore = 0;
        chopped = null;
        Arrays.fill(LAST, null);
        Arrays.fill(ME.stacks, null);
        Arrays.fill(ME.runes, null);
        WEARERS.clear();
        SHOTS.clear();
        HELD.clear();
        KILLS.clear();
    }

    private static void readOthers(LocalPlayer me) {
        byLore = 0;
        if (!others) {
            return;
        }
        if (WEARERS.size() > 256) {
            WEARERS.clear();
        }
        for (AbstractClientPlayer p : level.players()) {
            if (p == me || !PlayerKind.isRealPlayer(p) || p.distanceToSqr(me) > 64 * 64) {
                continue;
            }
            Wearer w = WEARERS.computeIfAbsent(p.getId(), id -> new Wearer());
            w.read(p, true);
            for (Rune r : w.runes) {
                if (r != null && r.named && OFF[r.ordinal()]) {
                    byLore |= r.looks;
                }
            }
        }
    }

    /** What one player wears and holds, read again only when a stack changes. */
    private static final class Wearer {
        final ItemStack[] stacks = new ItemStack[SLOTS.length];
        final Rune[] runes = new Rune[SLOTS.length];
        /** Per look: where the player was when it began to show around him, and when it last did. */
        final double[] fromX = new double[Integer.SIZE], fromZ = new double[Integer.SIZE];
        final int[] seen = new int[Integer.SIZE];
        int follows;

        void read(Player p, boolean lore) {
            for (int i = 0; i < SLOTS.length; i++) {
                ItemStack stack = p.getItemBySlot(SLOTS[i]);
                if (stack == stacks[i]) {
                    continue;
                }
                if (follows != 0 && !ItemStack.isSameItemSameComponents(stack, stacks[i])) {
                    follows = 0; // other gear: what went along with him was the old one's
                    Arrays.fill(seen, 0);
                }
                stacks[i] = stack;
                Rune r = runeOn(stack, lore);
                runes[i] = r != null && Math.min(r.place.ordinal(), HAND) == i ? r : null;
            }
        }

        /** True once the look has gone along with the player for three blocks: it is his, not something he stands in. */
        boolean follows(Player p, int look) {
            int i = Integer.numberOfTrailingZeros(look);
            double dx = p.getX() - fromX[i], dz = p.getZ() - fromZ[i];
            if (seen[i] == 0 || now - seen[i] > 200) {
                fromX[i] = p.getX();
                fromZ[i] = p.getZ();
                follows &= ~look;
            } else if (dx * dx + dz * dz > 9) {
                follows |= look;
            }
            seen[i] = now;
            return (follows & look) != 0;
        }
    }

    private static Rune runeOn(ItemStack stack, boolean lore) {
        CompoundTag tag = ItemNbt.view(stack);
        if (tag != null) {
            for (String id : tag.getCompoundOrEmpty("runes").keySet()) {
                return Rune.byId(id);
            }
        }
        if (lore) {
            for (String line : ItemNbt.lore(stack)) {
                Rune r = Rune.byLore(line);
                if (r != null) {
                    return r;
                }
            }
        }
        return null;
    }

    // ---- arrows ------------------------------------------------------------------------------------------------------

    /** An arrow in flight; {@code rune} is null when only its look can tell (another player's). */
    private record Shot(AbstractArrow arrow, Rune rune, boolean mine) {
    }

    private static void shot(AbstractArrow a) {
        LocalPlayer me = Minecraft.getInstance().player;
        if (need == 0 || me == null || SHOTS.size() >= 256) {
            return;
        }
        Entity by = a.getOwner();
        boolean mine = by == me || by == null && a.distanceToSqr(me.getEyePosition()) < 64;
        Wearer w = mine || by == null ? null : WEARERS.get(by.getId());
        Rune r = mine ? LAST[Place.ARROW.ordinal()] : w == null ? null : w.runes[HAND];
        if (r != null && r.place == Place.ARROW) {
            SHOTS.add(new Shot(a, r, mine));
        } else if (w != null && !guarded && BY_LOOK[Place.ARROW.ordinal()] != 0) {
            SHOTS.add(new Shot(a, null, false));
        }
    }

    /** Within 1.5 blocks of {@code from + t * step}, for t from {@code lo} to {@code hi}. */
    private static boolean nearLine(Vec3 from, Vec3 step, double lo, double hi, double x, double y, double z) {
        double dx = x - from.x, dy = y - from.y, dz = z - from.z, len = step.lengthSqr();
        double t = len < 1.0e-6 ? 0 : Math.clamp((dx * step.x + dy * step.y + dz * step.z) / len, lo, hi);
        dx -= t * step.x;
        dy -= t * step.y;
        dz -= t * step.z;
        return dx * dx + dy * dy + dz * dz < 1.5 * 1.5;
    }

    // ---- packets (main thread, after every other reader); true: the packet is not to be handled now ------------------

    public static boolean onParticles(ClientboundLevelParticlesPacket p) {
        if (need == 0 || !FeatureBits.on(bit)) {
            return false;
        }
        ParticleOptions o = McPackets.particle(p);
        int look = Looks.of(o.getType()) & need;
        if (look == 0) {
            return false;
        }
        double x = McPackets.particleX(p), y = McPackets.particleY(p), z = McPackets.particleZ(p);
        // A cloud wider than a player is no rune, and witch magic a quarter block off a block's face marks an Ender Node.
        if (McPackets.particleCount(p) > 0 && (McPackets.particleXDist(p) > 1 || McPackets.particleYDist(p) > 1 || McPackets.particleZDist(p) > 1)
                || end && look == Looks.WITCH && (offFace(x) || offFace(y) || offFace(z))) {
            return false;
        }
        Rune hit = null;
        for (int i = 0; i < WORN; i++) {
            Rune r = LAST[i];
            if (r != null && (r.looks & look) != 0 && aroundHim(r.place, x, y, z) && r.draws(look, o)) {
                if (!hides(r, true)) {
                    return false; // a rune he kept looks the same here
                }
                hit = r;
            }
        }
        Rune chop = LAST[Place.CHOP.ordinal()];
        if (hit == null && chop != null && (chop.looks & look) != 0 && byChop(x, y, z)) {
            if (!hides(chop, true)) {
                return false;
            }
            hit = chop;
        }
        for (int i = 0; hit == null && i < SHOTS.size(); i++) {
            Shot s = SHOTS.get(i);
            if (!nearLine(s.arrow.position(), s.arrow.getDeltaMovement(), -3, 3, x, y, z)) {
                continue;
            }
            if (s.rune == null) {
                hit = byLook(Place.ARROW, look, o);
            } else if (s.rune.draws(look, o)) {
                if (!hides(s.rune, s.mine)) {
                    return false;
                }
                hit = s.rune;
            }
        }
        if (hit == null && others) {
            hit = onOthers(look, o, x, y, z);
        }
        if (hit != null) {
            return hide(hit);
        }
        Rune kill = LAST[Place.KILL.ordinal()];
        if (kill == null || !kill.draws(look, o)) {
            kill = byLook(Place.KILL, look, o);
        } else if (!hides(kill, true)) {
            return false; // his kept rune draws the same on a kill
        }
        return kill != null && kill(p, kill, x, y, z);
    }

    /** The sound of a rune that plays one on a kill. */
    public static boolean onSound(ClientboundSoundPacket p) {
        if ((need & Looks.NOTE) == 0 || !FeatureBits.on(bit)) {
            return false;
        }
        String id = p.getSound().value().location().getPath();
        Rune r = switch (id) {
            case "entity.wolf.ambient", "entity.wolf.growl" -> Rune.BARK_TUNES;
            case "entity.cat.ambient", "entity.cat.purreow" -> Rune.MEOW_MUSIC;
            default -> id.startsWith("block.note_block.") ? Rune.MUSIC : null;
        };
        LocalPlayer me = Minecraft.getInstance().player;
        // At his own feet it is an ability, a menu or an alert.
        return r != null && mayKill(r) && me != null && me.distanceToSqr(p.getX(), p.getY(), p.getZ()) > 0.25
                && kill(p, r, p.getX(), p.getY(), p.getZ());
    }

    /** The Lightning Rune's bolt, the only effect that is an entity. */
    public static boolean onEntity(ClientboundAddEntityPacket p) {
        return (need & Looks.BOLT) != 0 && p.getType() == McEntities.LIGHTNING_BOLT && FeatureBits.on(bit) && mayKill(Rune.LIGHTNING)
                && !DungeonState.isBossPhaseActive() && kill(p, Rune.LIGHTNING, p.getX(), p.getY(), p.getZ());
    }

    private static boolean offFace(double at) {
        double f = at - Math.floor(at);
        return Math.abs(f - 0.25) < 0.005 || Math.abs(f - 0.75) < 0.005;
    }

    private static boolean aroundHim(Place place, double x, double y, double z) {
        for (int i = 0; i < TRAIL; i++) {
            if (place.holds(x - X[i], y - Y[i], z - Z[i])) {
                return true;
            }
        }
        return false;
    }

    /** Around the block he hit last; far up too, since an axe rune shows on every log that falls with it. */
    private static boolean byChop(double x, double y, double z) {
        return chopped != null && now - choppedAt <= LINGER && Math.abs(x - chopped.getX()) < 6 && Math.abs(z - chopped.getZ()) < 6
                && y > chopped.getY() - 3 && y < chopped.getY() + 15;
    }

    private static boolean hides(Rune r, boolean mine) {
        return (mine ? own : others) && OFF[r.ordinal()];
    }

    private static boolean hide(Rune r) {
        HIDDEN[r.ordinal()]++;
        return true;
    }

    /** A disabled rune of {@code place} that looks like this, where a look is enough to go by; else null. */
    private static Rune byLook(Place place, int look, ParticleOptions o) {
        if (guarded || (BY_LOOK[place.ordinal()] & look) == 0) {
            return null;
        }
        for (Rune r : Rune.ALL) {
            if (r.place == place && r.named && OFF[r.ordinal()] && r.draws(look, o)) {
                return r;
            }
        }
        return null;
    }

    /** The disabled rune another player wears that this belongs to, or null. */
    private static Rune onOthers(int look, ParticleOptions o, double x, double y, double z) {
        List<AbstractClientPlayer> players = level.players();
        for (int k = 0; k < players.size(); k++) {
            AbstractClientPlayer p = players.get(k);
            double dx = x - p.getX(), dy = y - p.getY(), dz = z - p.getZ();
            Wearer w = dx * dx + dz * dz > 9 || Math.abs(dy) > 4 ? null : WEARERS.get(p.getId());
            for (int i = 0; w != null && i < WORN; i++) {
                Place place = PLACES[i];
                if (!place.holds(dx, dy, dz) || p.getItemBySlot(SLOTS[i]).isEmpty()) {
                    continue;
                }
                Rune r = w.runes[i] != null ? w.runes[i] : byLook(place, look, o);
                if (r != null && r.named && OFF[r.ordinal()] && r.draws(look, o) && (r == w.runes[i] || w.follows(p, look))) {
                    return r;
                }
            }
        }
        return null;
    }

    // ---- kills -------------------------------------------------------------------------------------------------------

    /** Where a mob died, two and a half blocks around it. */
    private record Kill(AABB box, int at) {
    }

    /** A packet that is a kill's effect if one of {@code mobs}, the ones beside it, dies in the next moment. */
    private record Held(Packet<?> packet, Rune rune, List<LivingEntity> mobs, int at) {
        boolean died() {
            for (LivingEntity m : mobs) {
                if (m.isRemoved() || m.isDeadOrDying()) {
                    KILLS.add(new Kill(m.getBoundingBox().inflate(2.5), now));
                    return true;
                }
            }
            return false;
        }
    }

    /** Whether a kill here can have shown this rune: it is on the weapon he used, or may be on another player's. */
    private static boolean mayKill(Rune r) {
        return OFF[r.ordinal()] && (own && LAST[Place.KILL.ordinal()] == r || others && !guarded);
    }

    /**
     * A kill's effect reaches the client just before the packet that says the mob died. By a dead mob it is hidden, by a
     * living one held back until {@link #settle} knows, and with no mob near it is something else.
     */
    private static boolean kill(Packet<?> packet, Rune rune, double x, double y, double z) {
        LocalPlayer me = Minecraft.getInstance().player;
        for (Kill k : KILLS) {
            Vec3 at = k.box.getCenter();
            // Soultwist flies from the mob to its killer.
            if (k.box.contains(x, y, z) || rune == Rune.SOULTWIST && me != null
                    && nearLine(at, me.getBoundingBox().getCenter().subtract(at), 0, 1, x, y, z)) {
                return hide(rune);
            }
        }
        if (HELD.size() >= 64 || ++lookups > 64) {
            return false;
        }
        List<LivingEntity> mobs = level.getEntitiesOfClass(LivingEntity.class,
                new AABB(x - 2.5, y - 2.5, z - 2.5, x + 2.5, y + 2.5, z + 2.5),
                e -> !(e instanceof ArmorStand) && !PlayerKind.isRealPlayer(e));
        if (mobs.isEmpty()) {
            return false;
        }
        Held h = new Held(packet, rune, mobs, now);
        if (h.died()) {
            return hide(rune);
        }
        HELD.add(h);
        return true;
    }

    /** Drops the held effects of mobs that died and lets the others play, the second tick after they came. */
    private static void settle(Minecraft mc, boolean on) {
        for (Iterator<Held> it = HELD.iterator(); it.hasNext(); ) {
            Held h = it.next();
            if (on && h.died()) {
                hide(h.rune);
            } else if (on && now - h.at < 2) {
                continue;
            } else {
                play(mc, h.packet);
            }
            it.remove();
        }
    }

    /** What the vanilla handler does with the packet; calling that again would show it to every other reader twice. */
    private static void play(Minecraft mc, Packet<?> packet) {
        if (packet instanceof ClientboundSoundPacket s) {
            level.playSeededSound(mc.player, s.getX(), s.getY(), s.getZ(), s.getSound(), s.getSource(), s.getVolume(), s.getPitch(), s.getSeed());
        } else if (packet instanceof ClientboundAddEntityPacket a) {
            Entity bolt = a.getType().create(level, EntitySpawnReason.LOAD);
            if (bolt != null) {
                bolt.recreateFromPacket(a);
                level.addEntity(bolt);
            }
        } else if (packet instanceof ClientboundLevelParticlesPacket p) {
            ParticleOptions o = McPackets.particle(p);
            boolean far = McPackets.particleOverrideLimiter(p), always = p.alwaysShow();
            double x = McPackets.particleX(p), y = McPackets.particleY(p), z = McPackets.particleZ(p);
            double dx = McPackets.particleXDist(p), dy = McPackets.particleYDist(p), dz = McPackets.particleZDist(p);
            double speed = McPackets.particleMaxSpeed(p);
            int count = McPackets.particleCount(p);
            if (count == 0) {
                level.addParticle(o, far, always, x, y, z, speed * dx, speed * dy, speed * dz);
            }
            RandomSource r = level.getRandom();
            for (int i = 0; i < count; i++) {
                level.addParticle(o, far, always, x + r.nextGaussian() * dx, y + r.nextGaussian() * dy, z + r.nextGaussian() * dz,
                        r.nextGaussian() * speed, r.nextGaussian() * speed, r.nextGaussian() * speed);
            }
        }
    }
}
