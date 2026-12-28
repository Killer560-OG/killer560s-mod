package com.killer560.hub.roomsim;

import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The Terminator and its Salvation beam. A shot is THREE real {@link Arrow} entities (one along the look, two angled)
 * spawned on the integrated server's thread at fully drawn bow velocity, on a 0.5 s cooldown; vanilla does flight, drop
 * and damage. They cannot be picked up ({@link AbstractArrow.Pickup#DISALLOWED}) and discard themselves shortly after
 * they stop.
 *
 * <p>Salvation arms after hits on THREE DISTINCT MOBS (counted from {@link ServerLivingEntityEvents#ALLOW_DAMAGE},
 * filtered to damage whose DIRECT entity is one of this weapon's arrows, since one mob can take all three) and fires a
 * beam that always crits, reaches 32 blocks and penetrates up to FIVE enemies. The beam is still hitscan, as on Hypixel.
 */
public final class SimTerminator {

    public static final String ITEM_ID = "TERMINATOR";
    /** The Machine Gun Shortbow (wiki: one arrow a shot, no draw); its ordinary shot is this class's, with one base arrow. */
    public static final String MACHINE_GUN_ID = "MACHINE_GUN_BOW";
    /** The Last Breath: no "Shortbow" line on Hypixel, so vanilla draws it; what it lets go is one of this class's arrows. */
    public static final String LAST_BREATH_ID = "LAST_BREATH";

    /** Three arrows a shot: one straight, two angled. */
    private static final int ARROWS_PER_SHOT = 3;

    /** Arrows one ordinary shot of {@code skyblockId} fires before Hydra Strike: the Terminator 3, the Machine Gun 1. */
    static int baseArrows(String skyblockId) { return MACHINE_GUN_ID.equals(skyblockId) ? 1 : ARROWS_PER_SHOT; }

    /** Degrees either side of the look for the two outer arrows: 5, the angle Auto Blaze checks the side arrows against. */
    private static final double SPREAD_DEGREES = 5.0;

    /** How far the Salvation beam's ray cast reaches before it is considered to have missed. */
    private static final double ARROW_RANGE = 40.0;

    /** Launch velocity in vanilla's units ({@code BowItem} fires a fully drawn bow at 3.0): every shot leaves at full power. */
    private static final float ARROW_VELOCITY = 3.0f;

    /** Zero: the angled arrows are the spread. Vanilla's bow uses 1.0 for its own wobble. */
    private static final float ARROW_INACCURACY = 0.0f;

    /** Hard ceiling on an arrow's life, so one that flies out of a doorway still goes away. */
    private static final int ARROW_LIFE_TICKS = 60;

    /** Ticks an arrow may sit in a wall before it is discarded, so a practice clear does not carpet the floor. */
    private static final int ARROW_GROUND_TICKS = 10;

    /** Hits needed before Salvation arms. */
    private static final int HITS_TO_ARM = 3;

    /** Salvation penetrates up to five enemies and no more. */
    private static final int SALVATION_PIERCE = 5;

    /** Salvation's reach. */
    private static final double SALVATION_RANGE = 32.0;

    /** The share of an arrow's damage Hypixel's Piercing deals to each target after the first. */
    private static final double PIERCED_SHARE = 0.25;

    /** Enough to kill anything in the sim outright; sim mobs have one health anyway. */
    private static final float DAMAGE = 10_000f;

    /** The distinct mobs hit since Salvation last fired: MOBS, not arrow hits (a close shot lands all three arrows on one). Concurrent: written on the server thread, cleared on the client thread. */
    private static final java.util.Map<UUID, java.util.Set<UUID>> MOBS_HIT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Shooters (him or a co-op guest) whose Salvation is armed: each counts its own hits and fires its own.
     * Armed by the server thread's damage hook, spent by the client thread's use(). Both sets hold players only.
     */
    private static final java.util.Set<UUID> ARMED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** Client tick the last shot went out, for the fire rate; starts far in the past so the FIRST click always fires. */
    private static int lastShotTick = -1000;

    /** Counts client ticks, so the cooldown does not depend on frame rate. */
    private static int tickCounter;

    /** Shots fired since {@link #reset}, numbered from 1, so a log line can say which shot an arrow came from. */
    private static volatile int shotSeq;

    /** Which arrow last damaged each mob ("shot #N center/side, K ticks in flight, at x,y,z"), written by the damage hook on the server thread, so a puzzle can say which shot killed what. */
    private static final java.util.Map<UUID, String> LAST_HIT_BY = new java.util.concurrent.ConcurrentHashMap<>();

    /** The arrow that last damaged {@code id}, described, or null. */
    public static String lastHitBy(UUID id) { return LAST_HIT_BY.get(id); }

    /** Arrows actually put in the world, so a test can prove the weapon acted rather than trust a log line. */
    private static volatile int arrowsFired;

    private SimTerminator() {
    }

    /** Call once from {@code ModBoot#onInitializeClient}. Registers the hook that notices this file's arrows landing, filtered on the DIRECT entity being a {@link TerminatorArrow}, which only this file constructs. */
    public static void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (SimState.isActive()
                    && source.getDirectEntity() instanceof TerminatorArrow arrow
                    && entity != arrow.getOwner()) {
                LAST_HIT_BY.put(entity.getUUID(), arrow.describe());
                if (!arrow.drawn) recordHit(arrow.getOwner(), entity);
            } else if (SimState.isActive() && source.getDirectEntity() instanceof Arrow stale
                    && stale.getClass() == Arrow.class && stale.pickup == AbstractArrow.Pickup.DISALLOWED) {
                // A Terminator arrow saved with the world by an older jar comes back as a plain Arrow with 10,000 damage and resumes flying: refuse the hit and drop it.
                LAST_HIT_BY.put(entity.getUUID(), "a stale saved Terminator arrow (refused and removed)");
                stale.discard();
                return false;
            } else if (SimState.isActive() && entity instanceof net.minecraft.world.entity.monster.Blaze) {
                // Anything else that hurts a blaze, so a puzzle blaze that dies without an arrow says what did it.
                LAST_HIT_BY.put(entity.getUUID(), "damage '" + source.getMsgId() + "' (" + amount + ") from "
                        + (source.getEntity() == null ? "no entity" : source.getEntity().getClass().getSimpleName()));
            }
            // Otherwise never refuses anything - this listener is only here to count.
            return true;
        });
    }

    public static void reset() {
        MOBS_HIT.clear();
        LAST_HIT_BY.clear();
        shotSeq = 0;
        ARMED.clear();
        lastShotTick = -1000;
        GUEST_LAST_SHOT.clear();
        tickCounter = 0;
        arrowsFired = 0;
    }

    /** Whether enough time has passed since the last shot, and claims the slot if so. */
    public static boolean readyToFire() { return readyToFire(null, true); }

    /** Each co-op guest's last shot (client tick count), by its UUID; cleared with {@link #reset}. */
    private static final java.util.Map<UUID, Integer> GUEST_LAST_SHOT = new java.util.HashMap<>();

    /** {@link #readyToFire()} for a co-op guest's own fire rate ({@code guest} null: the host's). Client thread. */
    static boolean readyToFire(UUID guest) { return readyToFire(guest, false); }

    /** Same, for a given click kind: a left click may shoot every {@link SimAttackSpeed#TERMINATOR_CLICK_INTERVAL_TICKS}, a right click every shortbow cooldown. */
    static boolean readyToFire(UUID guest, boolean leftClick) {
        int last = guest == null ? lastShotTick : GUEST_LAST_SHOT.getOrDefault(guest, -1000);
        if (tickCounter - last < (leftClick ? SimAttackSpeed.terminatorClickInterval() : SimAttackSpeed.shortbowInterval())) return false;
        if (guest == null) lastShotTick = tickCounter; else GUEST_LAST_SHOT.put(guest, tickCounter);
        return true;
    }

    /** Advances the fire-rate clock; called once per client tick. */
    public static void tick() { tickCounter++; }

    /** Arrow entities put in the world since {@link #reset}. A shot that fired nothing cannot hide behind this. */
    public static int arrowsFired() { return arrowsFired; }

    /**
     * One use of the Terminator: Salvation if it is armed AND this is a left click (its left-click ability on Hypixel),
     * otherwise the three-arrow shot.
     *
     * @return whether anything was fired
     */
    public static boolean use(Minecraft client, boolean leftClick) { return use(client, leftClick, null); }

    /**
     * {@link #use(Minecraft, boolean)} for the shooter {@code guest} (a co-op guest's UUID; null for the host). A
     * guest's arrows are owned by and fly from that guest (its aim comes in through SimAim), and so is its Salvation.
     */
    static boolean use(Minecraft client, boolean leftClick, UUID guest) {
        if (!SimState.canAct(client) || client.player == null) return false;
        UUID who = guest != null ? guest : client.player.getUUID();
        if (leftClick && ARMED.remove(who)) {
            MOBS_HIT.remove(who);
            salvation(client, who);
            return true;
        }
        shoot(client, guest, ARROWS_PER_SHOT, com.killer560.hub.util.ItemNbt.enchant(client.player.getMainHandItem(), "piercing"));
        return true;
    }

    /** A right-click shot of a shortbow firing {@code baseArrows} (the Machine Gun Shortbow's 1, the Terminator's 3). */
    static void shootBow(Minecraft client, UUID guest, int baseArrows, int piercing) {
        if (SimState.canAct(client) && client.player != null) shoot(client, guest, baseArrows, piercing);
    }

    /** The ordinary shot: three real arrows, the outer two angled off the look. Spawned on the integrated server's thread; yaw and pitch are read on the client, where the crosshair is. */
    private static void shoot(Minecraft client, UUID guest, int baseArrows, int piercing) {
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null) return;
        // SimAim: the rotation the use packet carried when the server fired this shot, his own otherwise.
        final SimAim.Aim aim = new SimAim.Aim(SimAim.eye(client.player), SimAim.yaw(client.player), SimAim.pitch(client.player));
        final float yaw = aim.yaw();
        final float pitch = aim.pitch();
        final UUID who = guest != null ? guest : client.player.getUUID();
        final int shot = ++shotSeq;
        final Vec3 eyeAt = aim.eye();
        com.killer560.hub.util.ModLog.get("killer560smod-roomsim").info(
                "Sim Terminator: shot #{} yaw {} pitch {} from {}", shot, String.format("%.1f", yaw),
                String.format("%.1f", pitch), String.format("%.2f,%.2f,%.2f", eyeAt.x, eyeAt.y, eyeAt.z));
        // The puzzle half of the shot: a Creeper Beams lantern answers to the center arrow's line from any distance (SimCreeperPuzzle.shotAlong).
        com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.shotAlong(client, SimAim.eye(client.player),
                fromAngles(yaw, pitch), ARROW_RANGE);
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(who);
            if (sp == null || !(sp.level() instanceof ServerLevel level)) return;
            volley(level, sp, aim, shot, baseArrows, ARROW_VELOCITY, ARROW_INACCURACY, false, piercing);
            level.playSound(null, sp.getX(), sp.getY(), sp.getZ(), SoundEvents.ARROW_SHOOT,
                    SoundSource.PLAYERS, 1.0f, 1.0f);
        });
    }

    /** The arrows of one shot: {@code baseArrows} fanned across the aim, plus Hydra Strike's two. Server thread. */
    private static void volley(ServerLevel level, ServerPlayer sp, SimAim.Aim aim, int shot, int baseArrows, float velocity,
                               float inaccuracy, boolean drawn, int piercing) {
        final int arrows = baseArrows + SimArmor.extraArrows();
        final double dmg = DAMAGE * SimArmor.damageMultiplier();
        final float speed = (float) (velocity * SimArmor.arrowSpeedMultiplier());
        final double[] damages = new double[arrows];
        for (int i = 0; i < arrows; i++) {
            double offset = (i - (arrows - 1) / 2.0) * SPREAD_DEGREES;
            Vec3 dir = fromAngles(aim.yaw() + (float) offset, aim.pitch());
            TerminatorArrow arrow = new TerminatorArrow(level, sp);
            // From where he stood when the server answered the use (vanilla's owner eye - 0.1), not where this task runs: a
            // next-tick etherwarp is often handled first. Hypixel fires from the position the use packet found him at.
            arrow.setPos(aim.eye().x, aim.eye().y - 0.1, aim.eye().z);
            arrow.shotYaw = aim.yaw() + (float) offset;
            arrow.shot = shot;
            arrow.lane = i - (arrows - 1) / 2;
            arrow.drawn = drawn;
            arrow.piercing = (byte) piercing;
            arrow.setCritArrow(velocity >= ARROW_VELOCITY);
            // Terror's Hydra Strike: the two outermost arrows are the extras, at a share of the arrow damage.
            damages[i] = Math.abs(arrow.lane) > (baseArrows - 1) / 2 ? dmg * SimArmor.HYDRA_EXTRA_ARROW_DAMAGE : dmg;
            arrow.setBaseDamage(damages[i]);
            arrow.shotDamage = damages[i];
            arrow.shoot(dir.x, dir.y, dir.z, speed, inaccuracy);
            if (level.addFreshEntity(arrow)) {
                arrowsFired++;
            }
        }
        lastShotDamages = damages;
    }

    /** Whether {@code bow} is the sim's own drawn bow in this player's hands, on either side of the connection. */
    public static boolean isDrawnBow(Player player, ItemStack bow) {
        if (!LAST_BREATH_ID.equals(com.killer560.hub.autoroutes.ItemIdentity.family(com.killer560.hub.util.ItemNbt.skyblockId(bow)))) {
            return false;
        }
        if (player instanceof ServerPlayer sp) return SimAbilities.simServer(sp);
        Minecraft client = Minecraft.getInstance();
        return SimState.canAct(client) || SimState.isGuest(client);
    }

    /** The sim's drawn bow was let go: vanilla's speed and wobble for the time it was drawn, along the newest look the server has. */
    public static void releaseDrawn(ServerLevel level, ServerPlayer sp, float velocity, float inaccuracy) {
        SimAim.Aim aim = SimAim.of(sp);
        SimAbilities.onClient(() -> com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.shotAlong(Minecraft.getInstance(), aim.eye(),
                fromAngles(aim.yaw(), aim.pitch()), ARROW_RANGE * velocity / ARROW_VELOCITY));
        volley(level, sp, aim, ++shotSeq, 1, velocity, inaccuracy, true, com.killer560.hub.util.ItemNbt.enchant(sp.getMainHandItem(), "piercing"));
    }

    private static volatile double[] lastShotDamages = new double[0];

    /** Base damage of each arrow of the last ordinary shot, lane order left to right, for tests. */
    public static double[] lastShotDamagesForTest() { return lastShotDamages.clone(); }

    /** One of this weapon's arrows landed on something. SERVER thread, distinct mobs only; the chat line goes back to the client thread. */
    private static void recordHit(Entity shooter, LivingEntity target) {
        if (target == null || shooter == null) return;
        UUID who = shooter.getUUID();
        if (ARMED.contains(who)) return;
        var hit = MOBS_HIT.computeIfAbsent(who, k -> java.util.concurrent.ConcurrentHashMap.newKeySet());
        if (!hit.add(target.getUUID()) || hit.size() < HITS_TO_ARM) return;
        ARMED.add(who);
        String name = shooter.getName().getString();
        Minecraft.getInstance().execute(() -> ModChat.log("Sim", ModChat.value("Salvation ready"), ModChat.dim(" " + name)));
    }

    /** Whether {@code shooter}'s Salvation is armed, for tests. */
    public static boolean salvationArmedForTest(UUID shooter) { return ARMED.contains(shooter); }

    /** Salvations fired since start, for tests. */
    private static volatile int salvations;

    public static int salvationsForTest() { return salvations; }

    /**
     * A co-op guest's left-click PRESS with the Terminator ({@link SimCoop.Click}), on the server thread: the same as
     * his own left click in SimClass - Salvation when the guest's is armed, else the shot - from the guest's aim.
     */
    static void guestLeftClick(ServerPlayer sp) {
        if (SimCoop.isHost(sp) || !SimAbilities.simServer(sp)
                || !ITEM_ID.equals(com.killer560.hub.util.ItemNbt.skyblockId(sp.getMainHandItem()))) return;
        SimAim.Aim aim = SimAim.of(sp);
        UUID guest = sp.getUUID();
        SimAbilities.onClient(() -> {
            if (readyToFire(guest, true)) {
                SimAim.with(aim, () -> use(Minecraft.getInstance(), true, guest));
            }
        });
    }

    /** Red dust along the Salvation beam, drawn server-side so every player sees it, a third of a block apart. */
    private static void salvationParticles(ServerLevel level, Vec3 from, Vec3 to) {
        Vec3 along = to.subtract(from);
        double length = along.length();
        if (length < 1.0E-4) return;
        Vec3 step = along.scale(1.0 / length).scale(0.33);
        var dust = new net.minecraft.core.particles.DustParticleOptions(0xFF3030, 1.0f);
        for (double travelled = 0; travelled <= length; travelled += 0.33) {
            Vec3 at = from.add(step.scale(travelled / 0.33));
            level.sendParticles(dust, at.x, at.y, at.z, 1, 0.0, 0.0, 0.0, 0.0);
        }
    }

    /** The beam: straight along the look, through up to five enemies, then it stops. Hitscan, as on Hypixel. */
    private static void salvation(Minecraft client, UUID who) {
        salvations++;
        // SimAim: a guest's beam goes from its own eye and look (the click's), his from his own as before.
        Vec3 eye = SimAim.eye(client.player);
        Vec3 dir = fromAngles(SimAim.yaw(client.player), SimAim.pitch(client.player));
        List<Entity> pierced = firstAlong(client, eye, dir, SALVATION_RANGE, SALVATION_PIERCE, who);
        if (pierced.isEmpty()) {
            com.killer560.hub.roomsim.puzzles.SimCreeperPuzzle.shotAlong(client, eye, dir, SALVATION_RANGE);
        }
        applyDamage(client, pierced.stream().map(Entity::getUUID).toList(), who);
        // The visible half, in red.
        var server = client.getSingleplayerServer();
        if (server != null) {
            Vec3 end = eye.add(dir.scale(SALVATION_RANGE));
            server.execute(() -> {
                var sp = server.getPlayerList().getPlayer(who);
                if (sp != null) {
                    salvationParticles((ServerLevel) sp.level(), eye, end);
                }
            });
        }
        ModChat.log("Sim", ModChat.text("Salvation - "), ModChat.value(String.valueOf(pierced.size())),
                ModChat.text(" hit"));
    }

    /** The nearest {@code limit} living entities along a ray, in order: the five NEAREST, not whatever the list held first. */
    private static List<Entity> firstAlong(Minecraft client, Vec3 eye, Vec3 dir, double range, int limit, UUID shooter) {
        Vec3 end = eye.add(dir.scale(range));
        BlockHitResult wall = client.level.clip(new ClipContext(
                eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, client.player));
        Vec3 stop = wall != null && wall.getType() == HitResult.Type.BLOCK ? wall.getLocation() : end;

        List<Entity> found = new ArrayList<>();
        for (Entity e : client.level.getEntities(client.player, new AABB(eye, stop).inflate(1.0),
                e -> e instanceof LivingEntity && e.isAlive() && e != client.player && !e.getUUID().equals(shooter))) {
            if (e.getBoundingBox().inflate(0.3).clip(eye, stop).isPresent()) {
                found.add(e);
            }
        }
        found.sort(Comparator.comparingDouble(e -> eye.distanceToSqr(e.position())));
        return found.size() > limit ? new ArrayList<>(found.subList(0, limit)) : found;
    }

    private static void applyDamage(Minecraft client, List<UUID> ids, UUID shooter) {
        if (ids.isEmpty()) return;
        var server = client.getSingleplayerServer();
        if (server == null) return;
        List<UUID> copy = List.copyOf(ids);
        server.execute(() -> {
            ServerLevel level = server.overworld();
            var sp = server.getPlayerList().getPlayer(shooter);
            if (sp == null) return;
            // playerAttack, NOT magic(): SimMobs treats a source with no entity behind it as environmental and makes 1 HP sim mobs invulnerable to it.
            var source = level.damageSources().playerAttack(sp);
            for (UUID id : copy) {
                if (level.getEntity(id) instanceof LivingEntity living && living.isAlive()) {
                    living.hurtServer(level, source, DAMAGE);
                }
            }
        });
    }

    /**
     * The yaw a Terminator arrow was fired with (the aim the use packet carried), or null for any other entity. An
     * arrow's own {@code getYRot()} is not that: {@code Projectile.shoot} mirrors it, a straight-down shot has next to
     * no horizontal velocity, and a deflected arrow turns 180 degrees. Ice Path's shove reads this.
     */
    public static Float shotYaw(Entity entity) { return entity instanceof TerminatorArrow arrow ? arrow.shotYaw : null; }

    /** Vanilla's own yaw/pitch to direction, so an angled arrow goes where the crosshair says it would. */
    private static Vec3 fromAngles(float yaw, float pitch) {
        float y = -yaw * ((float) Math.PI / 180f);
        float p = -pitch * ((float) Math.PI / 180f);
        double cosP = Math.cos(p);
        return new Vec3(Math.sin(y) * cosP, Math.sin(p), Math.cos(y) * cosP);
    }

    /**
     * A vanilla arrow that knows it came out of the Terminator, and tidies itself up. A SUBCLASS so the damage hook needs
     * no bookkeeping ({@code instanceof}); the entity TYPE is still ARROW (the four-argument {@link Arrow} constructor
     * hard-codes it), so the client needs no registration. {@code inGroundTime} is protected on AbstractArrow.
     */
    private static final class TerminatorArrow extends Arrow {

        private int livedTicks;

        /** The yaw the shot was AIMED with, in an entity's look convention - see {@link #shotYaw(Entity)}. */
        private float shotYaw;

        /** Which shot this arrow came from ({@link #shotSeq}) and its lane: -1 / 0 / +1 for yaw-5, center, yaw+5. */
        private int shot;
        private int lane;

        /** From a drawn bow (the Last Breath): it does not count toward the Terminator's Salvation. */
        private boolean drawn;

        /** The bow's Piercing level: the arrow goes on through that many targets, each one after the first hurt for 25%. */
        private byte piercing;
        private int targetsHit;
        private double shotDamage;

        @Override
        public byte getPierceLevel() { return piercing; }

        @Override
        protected void onHitEntity(net.minecraft.world.phys.EntityHitResult hit) {
            if (targetsHit++ == 1) setBaseDamage(shotDamage * PIERCED_SHARE);
            super.onHitEntity(hit);
        }

        String describe() {
            return String.format("shot #%d %s arrow, %d ticks in flight, at %.2f,%.2f,%.2f", shot,
                    lane < 0 ? "yaw-5 side" : lane > 0 ? "yaw+5 side" : "center", livedTicks, getX(), getY(), getZ());
        }

        TerminatorArrow(Level level, LivingEntity owner) {
            // Positions itself at the owner's eye and calls setOwner. The weapon must be a real weapon: ItemStack.EMPTY
            // makes 26.1.2's AbstractArrow constructor throw "Invalid weapon firing an arrow" (a bow fires these on Hypixel).
            super(level, owner, new ItemStack(Items.ARROW), new ItemStack(Items.BOW));
            // No arrows are consumed and none given back, so the pickup item above is never reachable.
            pickup = Pickup.DISALLOWED;
        }

        /** Never written to disk: saved, it would come back as a plain arrow with 10,000 damage. */
        @Override
        public boolean shouldBeSaved() { return false; }

        @Override
        public void tick() {
            super.tick();
            if (++livedTicks > ARROW_LIFE_TICKS || inGroundTime > ARROW_GROUND_TICKS) {
                discard();
            }
        }
    }
}
