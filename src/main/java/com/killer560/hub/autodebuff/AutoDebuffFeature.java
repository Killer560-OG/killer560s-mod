package com.killer560.hub.autodebuff;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.blink.BlinkCharge;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.islands.Islands;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.pathfinding.HeldBodyKeys;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.pathfinding.WalkCamera;
import com.killer560.hub.playerstats.PlayerStatsFeature;
import com.killer560.hub.privacy.LookDither;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.AttackCooldown;
import com.killer560.hub.util.BlockHits;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModScreens;
import com.killer560.hub.util.PingTracker;
import com.killer560.hub.util.RightClick;
import com.killer560.hub.util.ViewFreeze;
import com.killer560.hub.witherdragons.P5State;
import com.killer560.hub.witherdragons.WitherDragon;
import com.killer560.hub.witherdragons.WitherDragonsFeature;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * M7 dragon debuff on the dragon the split gives him: the run to where it is debuffed from ({@link DebuffWalk}), drawn Last
 * Breath shots that are in the air when it spawns, a jump, Ice Spray the first tick the dragon is really there, then his class's
 * hits while it is in its killbox, and off to the next one in time for that one's shots. Without the run it is the dragon he goes
 * to himself. His body looks at the dragon with the camera held, so the server has the look before anything is used, and his own
 * movement keys keep their direction ({@link HeldBodyKeys}). Human Mode turns the body with {@link WalkCamera} instead of at once
 * and paces the rest with {@link DebuffHand}. Every action asks {@link ActionGate} on START_CLIENT_TICK.
 */
public final class AutoDebuffFeature {

    private static final String NAME = "Auto Debuff";
    private static final String LAST_BREATH = "LAST_BREATH";
    private static final String ICE_SPRAY_WAND = "ICE_SPRAY_WAND";
    private static final String HYPERION = "HYPERION";
    private static final String RAGNAROCK = "RAGNAROCK_AXE";

    /** The wand takes a dragon whose feet are within 8 blocks of his eye (a bit less here, they fly), and nothing before the dragon is there. */
    private static final double SPRAY_REACH = 7.8;
    /** While the two move against each other it waits for this: at the edge half of the casts miss. */
    private static final double SURE_REACH = 7.3;
    /** The client draws a flying dragon this many ticks behind the server, the ping not counted. */
    private static final double DRAWN_BEHIND = 3;
    /** What a jump adds to the height of his eye. */
    private static final double JUMP_GAIN = 1.2;
    /** The look the server has must be this close to the dragon for the wand and the hits, in degrees. */
    static final double LOOK_SLACK = 30.0;
    /** Aimed this far above its feet: the middle of where it is on the server and where the client still draws it. */
    private static final double AIM_UP = 1.5;
    /** The wand's cooldown before the Mage class cuts it. */
    private static final int SPRAY_TICKS = 100;
    /** Hypixel's answer to a use in a cooldown, in seconds rounded up. */
    private static final Pattern ON_COOLDOWN = Pattern.compile("^This ability is on cooldown for (\\d{1,3})s\\.$");
    /** A refusal this soon after a use (or within the round trip) is the answer to it. */
    private static final int ANSWER_TICKS = 10;

    /** A shot drawn this long climbs about 14 blocks: it is in the spawning dragon's body from 6 to 38 ticks after it left. */
    static final int MIN_DRAW = 8, MAX_DRAW = 12;
    /** Ticks a draw goes on that the client has forgotten. */
    private static final int FORGOTTEN = 5;
    private static final int USUAL_DRAW = 10;
    /** Nothing shot earlier is still up when the dragon spawns. */
    static final int PREFIRE_FROM = 48;
    /** The last shot leaves this many ticks before the spawn, so the wand is in hand and the look heard when it comes. */
    static final int LAST_RELEASE = 4;
    /** Blocks such a shot would cover on its way to the top if it flew flat: the scale of the lean that puts the top over the spawn. */
    private static final double SHOT_LEAN = 25.0;
    /** Near enough to the spawn, horizontally, for the shots and the look. */
    private static final double NEAR = 7.0;
    /** The top of a jump is 6 ticks after it leaves the ground. */
    static final int JUMP_LEAD = 6;
    /** A dragon that has not appeared this long after its countdown is not waited for any more. */
    private static final int NO_SHOW_TICKS = 60;

    private static final BlockPos RED_SPOT = new BlockPos(27, 6, 57), ORANGE_SPOT = new BlockPos(82, 6, 58),
            GREEN_SPOT = new BlockPos(26, 6, 91), BLUE_SPOT = new BlockPos(82, 6, 97), PURPLE_SPOT = new BlockPos(55, 8, 123);

    /** Flay's own cooldown (0.5 s, no mana), and how near the hitbox it is tried from: it costs nothing where it does not reach. */
    private static final int FLAY_TICKS = 10;
    private static final double FLAY_REACH = 10.0;
    /** A Mage's beam goes further; from further off he is on his way somewhere, and a held body cannot sprint. */
    private static final double BEAM_REACH = 20.0;
    /** Wither Impact's pace with the use key held, and how far from the dragon's feet it still hits often enough to pay. */
    private static final int IMPACT_TICKS = 4;
    private static final double IMPACT_REACH = 14.0;

    /** He leaves a living dragon this many ticks more than the run takes before the next one spawns: two shots and the jump. */
    private static final int LEAVE_EARLY = 28;
    /** The next one is still worth leaving for when he gets there this many ticks after its spawn. */
    private static final int LATE = 18;
    /** What a run costs over its blocks at full speed: getting going, the arena's step, stopping. */
    private static final int RUN_COST = 8;
    /** How long he waits at a dragon for its appearance, his spray and a first hit before the next one counts. */
    private static final int SPRAY_WAIT = 15;
    /** A slot he picks himself stays in his hand this long, and as long as he holds the use key with it. */
    private static final int HIS_SLOT = 10;
    /** The wand goes again this long after it was refused for want of mana. */
    private static final int MANA_RETRY = 10;
    /** The Ragnarock Axe's wind-up, in which putting it away loses the cast, and its cooldown before the Mage class cuts it. */
    private static final int RAG_TICKS = 66, RAG_COOLDOWN = 400;
    private static final int LONG_AGO = Integer.MIN_VALUE / 2;
    /** He gets within the wand's reach of a living dragon from this long before it is ready again. */
    private static final int WAND_SOON = 20;
    /** He sets off once his body faces the way to this many degrees; under way he keeps his keys, letting go he would slide on. */
    private static final float TURNING = 60F;
    /** He goes under a dragon that has flown this far from him, until he is this near again. */
    private static final double FOLLOW = 4.0, FOLLOW_MAGE = 6.0, FOLLOWED = 2.5;

    private static final BodyAim BODY = new BodyAim(() -> { });
    /** The way's turns: his body faces it, or stays where the looks of this tick (or he himself) have it. */
    private static final Consumer<Float> FACE_WAY = yaw -> {
        LocalPlayer player = Minecraft.getInstance().player;
        float pitch = ViewFreeze.isHeld() ? ViewFreeze.viewPitch() : player.getXRot();
        face(player, yaw, DebuffHand.human() ? Mth.clamp(pitch, -20F, 25F) : pitch);
        if (Math.abs(Mth.wrapDegrees(yaw - player.getYRot())) > TURNING && player.getDeltaMovement().horizontalDistance() < 0.1) {
            ShortWalk.yieldInput(ShortWalk.YIELD_KEYLESS);
        }
    };
    private static final Consumer<Float> KEEP_LOOK = yaw -> { };

    private static int ticks;
    private static WitherDragon current;
    /** The spawning dragon he has left a living one for. */
    private static WitherDragon leftFor;
    /** The last tick the countdown was still running. */
    private static int countedTick;
    /** The dragon entity on the field and the tick it was first there. */
    private static int entityId = -1;
    private static int seenTick;
    /** Its feet as drawn a tick ago (null: not looked at then), and where the server has them when a use of this tick gets there. */
    private static Vec3 drawnFeet, feet = Vec3.ZERO;
    /** From his eye to those feet a tick ago. */
    private static double lastAway;
    /** Off the ground for its spawn, by the press at that tick. */
    private static boolean jumped;
    private static int jumpAt = LONG_AGO, jumpUpTick;
    /** The use key is down for a draw, to go up once this many ticks are left before the spawn. */
    private static boolean drawing;
    /** The last tick the client knew of that draw. */
    private static int drawnAt;
    /** The body's look after the last tick of ours. */
    private static float lastYaw, lastPitch;
    /** Human Mode: the look a click of his own took the body out of, that tick, and whether it was one of several in a row. */
    private static float asideYaw, asidePitch;
    private static int asideTick = LONG_AGO;
    private static boolean clicksOn;
    private static int releaseAt;
    /** The release took the use key from under his own finger. */
    private static boolean giveUseBack;
    private static int nextSpray;
    /** The wand's last use that was not refused, the dragon entity it was on, and the refusals for want of mana so far. */
    private static int sprayedAt = LONG_AGO, sprayedId = -1, refusals;
    /** When his running Ragnarock cast began. */
    private static int ragAt = LONG_AGO;
    private static int nextSwing;
    private static int nextUse;
    /** The slot in hand after the last tick, the one he held before our first swap (-1: none of ours), and until when his own is left alone. */
    private static int handSlot = -1, hisSlot = -1, hisSlotUntil;
    /** The missing items he has been told about in this Phase 5. */
    private static final Set<String> TOLD = new HashSet<>();
    /** This dragon's tally, for the log; the totals are the testkit's. */
    private static int shots, swings, uses;
    private static int totalShots, totalSprays, totalSwings, totalUses;
    private static int lastSprayAge = -1;

    private AutoDebuffFeature() {
    }

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        MacroStop.register(NAME, MacroStop.Kind.EMERGENCY, () -> drawing || BODY.isHeld(), why -> stopNow());
        DebuffWalk.register();
        PingTracker.register();
        PingTracker.addDemand(() -> P5State.inP5() && AutoDebuffConfig.getInstance().isEnabled());
        ChatObserver.subscribe(AutoDebuffFeature::onChat);
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoDebuffFeature.tick", AutoDebuffFeature::tick));
    }

    private static void tick(Minecraft client) {
        ticks++;
        LocalPlayer player = client.player;
        if (player == null || client.level == null || client.gameMode == null) {
            return;
        }
        keysBack(client);
        AutoDebuffConfig cfg = AutoDebuffConfig.getInstance();
        if (cfg.isEnabled()) {
            watchHand(client, player);
        }
        WitherDragon dragon = cfg.isEnabled() ? target(client, player, cfg) : null;
        if (dragon == null) {
            reset();
            return;
        }
        if (dragon != current) {
            tally();
            current = dragon;
            jumped = false;
            DebuffHand.nextDragon(player, spot(dragon), cfg.isHuman(), ticks);
        }
        if (dragon.timeToSpawn() > 0) {
            countedTick = ticks;
        }
        if (menuOpen(client, player)) {
            // Opening it let every key go, and a draw with them. The look stays until he is out: it cannot change under a menu.
            drawing = false;
            drawnFeet = null;
            DebuffWalk.stop("a menu is open");
            BODY.tick(player, true);
            HeldBodyKeys.keep();
            return;
        }
        if (drawing) {
            keepDraw(client, player);
        }
        EnderDragon entity = WitherDragonsFeature.entityOf(dragon);
        if (entity != null) {
            if (entityId != entity.getId()) {
                entityId = entity.getId();
                seenTick = ticks;
                lastAway = 0;
                drawnFeet = null;
            }
            Vec3 at = entity.position();
            Vec3 flown = drawnFeet == null ? Vec3.ZERO : at.subtract(drawnFeet);
            feet = at.add(flown.scale(DRAWN_BEHIND + PingTracker.automationMs() / 50.0));
            drawnFeet = at;
        }
        boolean mage = P5State.selfClass() == DungeonClass.MAGE;
        // Only inside its killbox: a dragon killed outside of it does not count.
        boolean inBox = entity != null && dragon.box.contains(entity.position());
        int wand = inBox ? wandFor(player, dragon) : -1;
        int weapon = inBox ? weaponFor(player, mage, cfg) : -1;
        boolean his = hisUse(client, player);
        boolean jump = inBox && jumpReaches(player, dragon);
        Vec3 goal = cfg.isWalk() && DebuffHand.setsOff(ticks) ? goal(player, dragon, entity, inBox && !jump, mage, weapon >= 0) : null;
        boolean going = DebuffWalk.needed(client, player, goal);
        // No shots on the way (a drawn bow slows him to a crawl), but the look and the wand of the last ticks go with it.
        boolean act = !his && (entity == null ? waits(player, dragon) && (!going || dragon.timeToSpawn() <= DebuffHand.jumpLead())
                : wand >= 0 || jump || weapon >= 0 && reaches(player, entity, mage));
        if (his && BODY.isHeld()) {
            asideYaw = player.getYRot();
            asidePitch = player.getXRot();
            clicksOn = ticks - asideTick <= HIS_SLOT;
            asideTick = ticks;
        }
        holdBody(player, act || !his && (going || stays(client, player)));
        if (!act) {
            letGo(client);
        } else if (entity == null) {
            beforeSpawn(client, player, dragon, going);
        } else {
            onDragon(client, player, dragon, entity, mage, wand, weapon);
        }
        if (jump && !his && !going && player.onGround()) {
            pressJump(client);
        }
        if (going) {
            DebuffWalk.tick(client, player, goal, act || his ? KEEP_LOOK : FACE_WAY);
        }
    }

    private static boolean menuOpen(Minecraft client, LocalPlayer player) {
        return ModScreens.blocksAutomation(client) || player.containerMenu != player.inventoryMenu;
    }

    /** His own click, or the item he is using, goes with his own look: no body of ours in that tick. */
    private static boolean hisUse(Minecraft client, LocalPlayer player) {
        // A click of his at a block waits for the turn, then can fall on every aimed tick: give way once, then his waits.
        return !drawing && (player.isUsingItem()
                || (BODY.isHeld() && ActionGate.hisUseWaitedLately() ? ActionGate.actWaitsForHisUse(client) : ActionGate.hisUseGoesThisTick(client)));
    }

    /** The dragon for him while this runs at all: M7 Phase 5, on a class that is switched on. */
    private static WitherDragon target(Minecraft client, LocalPlayer player, AutoDebuffConfig cfg) {
        if (MacroStop.emergencyHeld() || !DungeonState.isInDungeon() || !"M7".equalsIgnoreCase(DungeonState.getFloor()) || !P5State.inP5()
                || !classAllowed(P5State.selfClass(), cfg) || !Modules.installed("witherdragons") || PartyTracker.isDead(player.getGameProfile().name())) {
            return null;
        }
        WitherDragon d = WitherDragonsFeature.priorityDragon();
        return d == null || d.state() == WitherDragon.State.DEAD ? null : cfg.isWalk() ? inTime(player, d, cfg) : hisOwn(client, player);
    }

    /**
     * Where he goes himself it is the dragon he goes to, whatever the split says: the nearest one by its killbox. Outside of that with a
     * movement key down he is on his way to the next to spawn: a look held on the one he leaves would cost him his sprint.
     */
    private static WitherDragon hisOwn(Minecraft client, LocalPlayer player) {
        WitherDragon near = WitherDragonsFeature.nearest(player.getX(), player.getZ());
        WitherDragon next = walking(client) && near.outside(player.getX(), player.getZ()) > 0 ? WitherDragonsFeature.nextSpawning() : null;
        return next == null ? near : next;
    }

    /**
     * {@code now}, or the next one to spawn: he leaves in time to be there first, once the one he is on has had its Ice Spray and a
     * first hit or is out of its killbox. Where he could not be in time he stays to the end; having left, he does not turn back.
     */
    private static WitherDragon inTime(LocalPlayer player, WitherDragon now, AutoDebuffConfig cfg) {
        if (now.state() != WitherDragon.State.ALIVE || leftFor != null && leftFor.state() == WitherDragon.State.DEAD) {
            leftFor = null;
        }
        WitherDragon on = leftFor == null ? now : leftFor;
        WitherDragon next = on == current && on.state() == WitherDragon.State.ALIVE ? WitherDragonsFeature.nextSpawning() : null;
        if (next != null) {
            EnderDragon entity = WitherDragonsFeature.entityOf(on);
            double run = DebuffWalk.away(player, Vec3.atBottomCenterOf(spot(next))) / ShortWalk.topSpeed(player) + RUN_COST;
            if (entity != null && !on.box.contains(entity.position()) || !opening(player, on, entity, cfg)
                    && next.timeToSpawn() <= run + LEAVE_EARLY + DebuffHand.early() && next.timeToSpawn() >= run - LATE) {
                leftFor = next;
            }
        }
        return leftFor == null ? now : leftFor;
    }

    /** The first ticks of a dragon are for its Ice Spray and one hit, whatever comes next. */
    private static boolean opening(LocalPlayer player, WitherDragon now, EnderDragon entity, AutoDebuffConfig cfg) {
        boolean seen = entity != null && entityId == entity.getId();
        boolean mage = P5State.selfClass() == DungeonClass.MAGE;
        return ticks - (seen ? seenTick : countedTick) < SPRAY_WAIT
                && (!seen || sprayedId != entity.getId() && !now.sprayed() && slotOf(player, ICE_SPRAY_WAND) >= 0
                || swings + uses == 0 && weaponFor(player, mage, cfg) >= 0 && reaches(player, entity, mage));
    }

    /** Where a debuffer stands: two to four blocks beside the spawn, its feet within the wand's reach of a jump there. */
    private static BlockPos spot(WitherDragon dragon) {
        return switch (dragon) {
            case RED -> RED_SPOT;
            case ORANGE -> ORANGE_SPOT;
            case GREEN -> GREEN_SPOT;
            case BLUE -> BLUE_SPOT;
            case PURPLE -> PURPLE_SPOT;
        };
    }

    /** Where he has to be now, or null: his stand at the spot until the dragon is there, then under it when something of his would not reach it. */
    private static Vec3 goal(LocalPlayer player, WitherDragon dragon, EnderDragon entity, boolean goesTo, boolean mage, boolean armed) {
        if (entity == null) {
            return ticks - countedTick < NO_SHOW_TICKS ? DebuffHand.stand() : null;
        }
        Vec3 under = new Vec3(entity.getX(), spot(dragon).getY(), entity.getZ());
        boolean sprayDue = ticks >= nextSpray - WAND_SOON && !dragon.sprayed() && slotOf(player, ICE_SPRAY_WAND) >= 0
                && player.getEyePosition().distanceTo(feet) >= SPRAY_REACH;
        double far = DebuffWalk.running() ? FOLLOWED : mage ? FOLLOW_MAGE : FOLLOW;
        return goesTo && (sprayDue || armed && DebuffWalk.away(player, under) > far) ? under : null;
    }

    private static boolean classAllowed(DungeonClass cls, AutoDebuffConfig cfg) {
        if (cls == null) {
            return false;
        }
        return switch (cls) {
            case MAGE -> cfg.isOnMage();
            case HEALER -> cfg.isOnHealer();
            case TANK -> cfg.isOnTank();
            // Never, and deliberately not a setting.
            case ARCHER, BERSERKER -> false;
        };
    }

    /** The slots he picks, his clicks with the Ragnarock Axe, and the uses refused for want of mana. */
    private static void watchHand(Minecraft client, LocalPlayer player) {
        int slot = player.getInventory().getSelectedSlot();
        boolean key = ActionGate.hisSwapQueued(client); // the key of the slot he already holds is a pick too: he is about to use it
        if (key || slot != handSlot) {
            if (key || !HotbarSelect.selectedLately(slot)) { // else another feature's swap, not his
                hisSlotUntil = handSlot < 0 ? 0 : ticks + HIS_SLOT;
                hisSlot = -1;
            }
            handSlot = slot;
        } else if (ticks < hisSlotUntil && !drawing && client.options.keyUse.isDown()) {
            hisSlotUntil = ticks + HIS_SLOT;
        }
        if (ActionGate.hisUseGoesThisTick(client) && ItemIdentity.matches(player.getMainHandItem(), RAGNAROCK)) {
            ragAt = ticks;
        }
        if (Modules.installed("playerstats") && refusals != PlayerStatsFeature.manaRefusals()) {
            refusals = PlayerStatsFeature.manaRefusals();
            if (ticks - ragAt <= PingTracker.answerTicks(ANSWER_TICKS) && ragAt > sprayedAt) {
                ragAt = LONG_AGO;
            } else {
                sprayRefused(MANA_RETRY);
            }
        }
    }

    private static void onChat(Component message) {
        if (ticks - Math.max(sprayedAt, ragAt) > PingTracker.answerTicks(ANSWER_TICKS)) {
            return;
        }
        Matcher m = ON_COOLDOWN.matcher(ChatFormatting.stripFormatting(message.getString()));
        if (!m.matches()) {
            return;
        }
        int left = Integer.parseInt(m.group(1)) * 20;
        if (ragAt > sprayedAt) { // that click cast nothing; what is left of the cooldown says when the cast before it began
            ragAt = Math.min(ragAt, ticks + left - (int) Math.ceil(RAG_COOLDOWN * PartyTracker.mageCooldownMultiplier()));
        } else {
            sprayRefused(left - MANA_RETRY);
        }
    }

    /** A refused spray is none: the wand goes again after {@code wait} ticks. */
    private static void sprayRefused(int wait) {
        if (ticks - sprayedAt <= PingTracker.answerTicks(ANSWER_TICKS)) {
            sprayedAt = LONG_AGO;
            sprayedId = -1;
            nextSpray = ticks + wait;
            ModChat.log(NAME, ModChat.text("Ice Spray refused, again in " + wait + " ticks"));
        }
    }

    // ---- before the spawn

    private static boolean waits(LocalPlayer player, WitherDragon dragon) {
        return dragon.timeToSpawn() <= DebuffHand.prefireFrom() && ticks - countedTick < NO_SHOW_TICKS
                && Math.hypot(dragon.spawnPos.getX() - player.getX(), dragon.spawnPos.getZ() - player.getZ()) <= NEAR
                && (inHotbar(slotOf(player, ICE_SPRAY_WAND), "Ice Spray Wand") || slotOf(player, LAST_BREATH) >= 0);
    }

    /** The shots, the jump, and then the wand in hand and the look where the dragon will be. */
    private static void beforeSpawn(Minecraft client, LocalPlayer player, WitherDragon dragon, boolean going) {
        int left = dragon.timeToSpawn();
        Vec3 spawn = Vec3.atLowerCornerOf(dragon.spawnPos);
        int wand = slotOf(player, ICE_SPRAY_WAND);
        if (left > DebuffHand.jumpLead()) {
            jumped = false;
        } else if (!player.onGround()) {
            jumped |= ticks - jumpAt <= 3;
        } else if (!jumped && wand >= 0 && !going) { // in a run its own keys take the place of this one
            pressJump(client);
        }
        if (drawing) {
            lookUp(player, spawn);
            // A drawn bow slows him to a crawl, so his own step ends the draw.
            if (left <= releaseAt || walking(client)) {
                release(client, player);
            }
            return;
        }
        boolean hisUse = client.options.keyUse.isDown();
        int bow = slotOf(player, LAST_BREATH);
        if (bow >= 0 && left - DebuffHand.lastRelease() >= MIN_DRAW) {
            lookUp(player, spawn);
            int draw = nextDraw(left - DebuffHand.lastRelease(), DebuffHand.gap());
            if (draw > 0 && !hisUse && !walking(client) && hold(client, player, bow) && draw(client, player)) {
                releaseAt = left - draw;
            }
            return;
        }
        lookAt(player, DebuffHand.aim(spawn.add(0, AIM_UP, 0)));
        // His own held right click would use the wand up on nothing; then it only comes out on sight.
        if (!hisUse) {
            hold(client, player, wand);
        }
    }

    /**
     * How long the next shot is drawn so that the shots left, {@code gap} ticks apart, end with the last release; 0 when it has
     * to wait or none fits any more.
     */
    static int nextDraw(int left, int gap) {
        int count = Math.max(1, Math.round((left + gap) / (float) (USUAL_DRAW + gap)));
        while (count > 1 && (left + gap) / count - gap < MIN_DRAW) {
            count--;
        }
        int draw = (left + gap) / count - gap;
        return draw < MIN_DRAW || draw > MAX_DRAW ? 0 : draw;
    }

    /**
     * The use that starts the draw, with the use key held under it: with the key up vanilla lets the bow go in the same tick.
     * Hypixel puts the arrow into the hotbar only once the bow is in hand, so a fresh swap waits for it.
     */
    private static boolean draw(Minecraft client, LocalPlayer player) {
        if (player.isUsingItem() || player.getProjectile(player.getMainHandItem()).isEmpty() || opensScreen(client.options)
                || !use(client, player, "Last Breath") || !player.isUsingItem()) {
            return false;
        }
        useKey(client, true);
        drawing = true;
        drawnAt = ticks;
        return true;
    }

    /**
     * The server's answer to the last release may come behind the use that began this draw. The client then forgets the draw until the
     * next answer, mostly a tick later; the server has it all along. Till then the key is up, or vanilla would use the bow again, and
     * his clicks are dropped as vanilla drops them in a draw. For longer than that, or with the bow put away, the draw is over.
     */
    private static void keepDraw(Minecraft client, LocalPlayer player) {
        KeyMapping use = client.options.keyUse;
        boolean known = player.isUsingItem();
        if (known) {
            drawnAt = ticks;
        } else if (ticks - drawnAt > FORGOTTEN || !ItemIdentity.matches(player.getMainHandItem(), LAST_BREATH)) {
            letGo(client);
            return;
        }
        while (!known && (use.consumeClick() || client.options.keyAttack.consumeClick())) {
            // dropped
        }
        if (use.isDown() != known) {
            useKey(client, known);
        }
    }

    /** His key for a screen lets every key go later this tick, and so the bow in the tick of its use (GrimAC PacketOrderI). */
    private static boolean opensScreen(Options o) {
        return ActionGate.hisClickQueued(o.keyInventory) || ActionGate.hisClickQueued(o.keyChat) || ActionGate.hisClickQueued(o.keyCommand)
                || ActionGate.hisClickQueued(o.keyAdvancements) || ActionGate.hisClickQueued(o.keySocialInteractions);
    }

    /** Vanilla lets the bow go later this tick, right behind his hotbar keys and queued clicks, so it waits for a tick without any. */
    private static void release(Minecraft client, LocalPlayer player) {
        if (!player.isUsingItem() || ActionGate.hisAttackOrSwapQueued(client) || ActionGate.hisClickQueued(client.options.keyUse)
                || !ActionGate.tryAct(ActionGate.Actor.AUTO_DEBUFF)) {
            return;
        }
        drawing = false;
        giveUseBack = true;
        useKey(client, false);
        if (McCompat.screen(client) != null) {
            client.gameMode.releaseUsingItem(player); // vanilla reads no keys behind a screen
        }
        DebuffHand.clicked(ticks);
        shots++;
        totalShots++;
    }

    // ---- on the dragon

    /** The wand's slot while it is ready and the dragon in its reach, else -1. */
    private static int wandFor(LocalPlayer player, WitherDragon dragon) {
        double away = player.getEyePosition().distanceTo(feet);
        // Moving either way the reckoning is out by up to half a block: only one that stands gets the full reach.
        double reach = Math.abs(away - lastAway) > 0.02 ? SURE_REACH : SPRAY_REACH;
        lastAway = away;
        return ticks < nextSpray || dragon.sprayed() || away >= reach ? -1 : slotOf(player, ICE_SPRAY_WAND);
    }

    /** Whether the wand is ready for a dragon that only a jump gets into its reach. */
    private static boolean jumpReaches(LocalPlayer player, WitherDragon dragon) {
        Vec3 eye = player.getEyePosition();
        return ticks >= nextSpray && !dragon.sprayed() && eye.distanceTo(feet) >= SPRAY_REACH
                && eye.add(0, JUMP_GAIN, 0).distanceTo(feet) < SPRAY_REACH && slotOf(player, ICE_SPRAY_WAND) >= 0;
    }

    /** The slot of what his class hits with, or -1. */
    private static int weaponFor(LocalPlayer player, boolean mage, AutoDebuffConfig cfg) {
        if (mage && !cfg.isMeleeAfter()) {
            return -1;
        }
        int slot = mage ? mageSlot(player) : flaySlot(player);
        return inHotbar(slot, mage ? "Dark Claymore, Midas' Sword or Hyperion" : "Soul Whip or Flaming Flay") ? slot : -1;
    }

    private static boolean reaches(LocalPlayer player, EnderDragon entity, boolean mage) {
        double reach = mage ? BEAM_REACH : FLAY_REACH;
        return BlockHits.boxDistanceSq(player.getEyePosition(), entity.getBoundingBox()) <= reach * reach;
    }

    /** The wand while it is due ({@code wand} >= 0), else the class's hits. */
    private static void onDragon(Minecraft client, LocalPlayer player, WitherDragon dragon, EnderDragon entity, boolean mage, int wand, int weapon) {
        Vec3 at = entity.position();
        if (drawing) {
            lookUp(player, at);
            release(client, player);
            return;
        }
        boolean looking = lookAt(player, DebuffHand.aim(at.add(0, AIM_UP, 0)));
        double distance = player.getEyePosition().distanceTo(at);
        if (wand >= 0) {
            if (hold(client, player, wand) && looking && ticks - seenTick >= DebuffHand.reaction() && use(client, player, "Ice Spray")) {
                nextSpray = ticks + (int) Math.ceil(SPRAY_TICKS * PartyTracker.mageCooldownMultiplier());
                sprayedAt = ticks;
                sprayedId = entity.getId();
                totalSprays++;
                lastSprayAge = ticks - seenTick;
                ModChat.log(NAME, ModChat.text(String.format(Locale.ROOT, "%s: Ice Spray %d tick(s) after it appeared, %.2f blocks from its feet",
                        dragon.colourName, lastSprayAge, lastAway)));
            }
        } else if (mage) {
            mageHit(client, player, weapon, looking, distance);
        } else if (ticks >= nextUse && hold(client, player, weapon) && looking && use(client, player, "Flay")) {
            nextUse = ticks + DebuffHand.pace(FLAY_TICKS, 3);
            counted();
        }
    }

    /** The Mage beam, a left click in the air at the weapon's own pace; a Hyperion casts Wither Impact in the ticks between. */
    private static void mageHit(Minecraft client, LocalPlayer player, int weapon, boolean looking, double distance) {
        if (!hold(client, player, weapon) || !looking) {
            return;
        }
        if (ticks >= nextSwing) {
            if (!ActionGate.hisUseGoesThisTick(client) && !ActionGate.hisAttackOrSwapQueued(client)
                    && ActionGate.tryAct(ActionGate.Actor.AUTO_DEBUFF)) {
                McCompat.swingAttack(player);
                nextSwing = ticks + DebuffHand.pace(AttackCooldown.intervalTicks(client), 2);
                DebuffHand.clicked(ticks);
                swings++;
                totalSwings++;
            }
        } else if (ticks >= nextUse && distance <= IMPACT_REACH && ItemIdentity.matches(player.getMainHandItem(), HYPERION)
                && use(client, player, "Wither Impact")) {
            nextUse = ticks + DebuffHand.pace(IMPACT_TICKS, 2);
            counted();
        }
    }

    private static void counted() {
        uses++;
        totalUses++;
    }

    // ---- looks

    /** Straight up, leaning so that a shot is over {@code spawn} at the top of its climb. */
    private static void lookUp(LocalPlayer player, Vec3 spawn) {
        double dx = spawn.x - player.getX();
        double dz = spawn.z - player.getZ();
        double flat = Math.hypot(dx, dz);
        turn(player, dx, dz, flat, -Math.toDegrees(Math.acos(Math.min(0.5, flat / SHOT_LEAN))));
    }

    /** Turns the body to {@code target}; true once the server has heard a look close enough to it. */
    private static boolean lookAt(LocalPlayer player, Vec3 target) {
        Vec3 d = target.subtract(player.getEyePosition());
        double flat = Math.hypot(d.x, d.z);
        float[] heard = RightClick.heardLook();
        boolean looking = heard != null
                && RightClick.look(heard[0], heard[1]).dot(d.normalize()) >= Math.cos(Math.toRadians(DebuffHand.slack()));
        turn(player, d.x, d.z, flat, -Math.toDegrees(Math.atan2(d.y, flat)));
        return looking;
    }

    private static void turn(LocalPlayer player, double dx, double dz, double flat, double pitch) {
        // Right under it any yaw is as good as another: it stays as it is.
        float yaw = flat < 0.5 ? player.getYRot() : (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        face(player, yaw, (float) pitch);
        // A teleport's answer gives the server another look, and vanilla never sends one that is still its own last: a mouse count
        // off it goes out this tick, and so a use in it carries the look the server hears (GrimAC BadPacketsJ).
        float[] heard = RightClick.heardLook();
        if (heard != null && player.getYRot() == lastYaw && player.getXRot() == lastPitch && (heard[0] != lastYaw || heard[1] != lastPitch)) {
            BODY.turn(player, lastYaw, lastPitch + (float) LookDither.count());
        }
        if (player.getYRot() != lastYaw || player.getXRot() != lastPitch) {
            BlinkCharge.lookMustGo(); // banked, the server would not hear it, and nothing could be used on it
        }
        lastYaw = player.getYRot();
        lastPitch = player.getXRot();
        HeldBodyKeys.keep();
    }

    /** The body's look: there at once, or as far as a hand gets it in a tick. */
    private static void face(LocalPlayer player, float yaw, float pitch) {
        if (!DebuffHand.human()) {
            BODY.turnTo(player, yaw, pitch);
            return;
        }
        // Between clicks of his own that come fast, with the body under his camera each time, a turn back would never get there.
        boolean back = !BODY.isHeld() && clicksOn && ticks - asideTick <= 2;
        BODY.turn(player, back ? asideYaw + DebuffHand.slip() : player.getYRot(), back ? asidePitch + DebuffHand.slip() : player.getXRot());
        WalkCamera.aim(player.getYRot() + Mth.wrapDegrees(yaw - player.getYRot()), pitch);
        WalkCamera.tick();
    }

    /** Human Mode, with nothing to look at: the body turns back under the camera before it is let go, or stays until he sets off. */
    private static boolean stays(Minecraft client, LocalPlayer player) {
        if (!DebuffHand.human() || !BODY.isHeld() || !ViewFreeze.isHeld()) {
            return false;
        }
        if (DebuffHand.setsOff(ticks) || walking(client)) {
            float yaw = ViewFreeze.viewYaw();
            float pitch = ViewFreeze.viewPitch();
            if (Math.hypot(Mth.wrapDegrees(yaw - player.getYRot()), pitch - player.getXRot()) < 2) {
                return false;
            }
            face(player, yaw, pitch);
        }
        HeldBodyKeys.keep();
        return true;
    }

    private static void holdBody(LocalPlayer player, boolean on) {
        boolean held = BODY.isHeld();
        BODY.tick(player, on);
        if (held && !BODY.isHeld()) {
            WalkCamera.clear();
        }
    }

    // ---- items

    /**
     * True when {@code slot} is in hand and its use may go in this same tick: a swap may go ahead of a use, never behind a
     * use or a click in one server tick (GrimAC PacketOrderE), nor ahead of what he is about to do with his own item.
     */
    private static boolean hold(Minecraft client, LocalPlayer player, int slot) {
        if (slot < 0 || !DebuffHand.free(ticks)) {
            return false;
        }
        int held = player.getInventory().getSelectedSlot();
        if (held == slot) {
            return true;
        }
        // A mask swap has its rod in hand: what keeps him alive goes first.
        if (ticks < hisSlotUntil || ticks - ragAt < RAG_TICKS && ItemIdentity.matches(player.getMainHandItem(), RAGNAROCK)
                || player.isUsingItem() || HotbarSelect.swapWouldFlag() || Activities.isRunning("maskswap")
                || ActionGate.hisUseGoesThisTick(client) || ActionGate.hisAttackOrSwapQueued(client)
                || !ActionGate.tryAct(ActionGate.Actor.AUTO_DEBUFF_HOTBAR)) {
            return false;
        }
        HotbarSelect.select(client, player, slot);
        hisSlot = hisSlot < 0 ? held : hisSlot;
        handSlot = slot;
        return DebuffHand.swapped(ticks);
    }

    /** Whether {@code slot} is one; he hears once a Phase 5 that {@code what} is missing. */
    private static boolean inHotbar(int slot, String what) {
        if (slot < 0 && TOLD.add(what)) {
            ModChat.send(NAME, ModChat.bad("No " + what + " in your hotbar."));
        }
        return slot >= 0;
    }

    private static boolean use(Minecraft client, LocalPlayer player, String what) {
        if (ActionGate.hisUseGoesThisTick(client) || ActionGate.hisAttackOrSwapQueued(client)
                || !ActionGate.tryAct(ActionGate.Actor.AUTO_DEBUFF)) {
            return false;
        }
        RightClick.beforePlainUse(client, player, what);
        client.gameMode.useItem(player, InteractionHand.MAIN_HAND);
        DebuffHand.clicked(ticks);
        return true;
    }

    /** Flaming Flay is the upgraded Soul Whip; both carry the ability. */
    private static int flaySlot(LocalPlayer player) {
        int slot = slotOf(player, "FLAMING_FLAY");
        return slot >= 0 ? slot : slotOf(player, "SOUL_WHIP");
    }

    /** Dark Claymore, Midas' Sword, a Hyperion with Chimera, one with Ultimate Wise, any other Hyperion. */
    private static int mageSlot(LocalPlayer player) {
        int best = -1;
        int bestRank = 5;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            int rank = ItemIdentity.matches(stack, "DARK_CLAYMORE") ? 0 : ItemIdentity.matches(stack, "MIDAS_SWORD") ? 1
                    : !ItemIdentity.matches(stack, HYPERION) ? 5
                    : hasEnchant(stack, "ultimate_chimera") ? 2 : hasEnchant(stack, "ultimate_wise") ? 3 : 4;
            if (rank < bestRank) {
                best = slot;
                bestRank = rank;
            }
        }
        return best;
    }

    /** The hotbar slot with this Skyblock item (stars do not matter), or -1. Never opens the inventory. */
    private static int slotOf(LocalPlayer player, String id) {
        for (int slot = 0; slot < 9; slot++) {
            if (ItemIdentity.matches(player.getInventory().getItem(slot), id)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean hasEnchant(ItemStack stack, String enchantId) {
        CompoundTag tag = ItemNbt.view(stack);
        return tag != null && tag.getCompoundOrEmpty("enchantments").contains(enchantId);
    }

    // ---- keys

    static boolean walking(Minecraft client) {
        Options o = client.options;
        return o.keyUp.isDown() || o.keyDown.isDown() || o.keyLeft.isDown() || o.keyRight.isDown();
    }

    /**
     * Jumps by holding the real jump key for a moment: never {@code jumpFromGround} or a velocity write, since Hypixel sets
     * you back when no key combination explains a position delta.
     */
    private static void pressJump(Minecraft client) {
        client.options.keyJump.setDown(true);
        jumpUpTick = ticks + DebuffHand.tap();
        jumpAt = ticks;
    }

    /** The jump key after our press, and the use key after a release, go back to how he holds them. */
    private static void keysBack(Minecraft client) {
        if (jumpUpTick != 0 && ticks >= jumpUpTick) {
            client.options.keyJump.setDown(held(client, client.options.keyJump));
            jumpUpTick = 0;
        }
        if (giveUseBack) {
            giveUseBack = false;
            useKey(client, held(client, client.options.keyUse));
        }
    }

    /** Whether he holds {@code key} himself; behind a screen no key counts. */
    private static boolean held(Minecraft client, KeyMapping key) {
        return McCompat.screen(client) == null && Islands.physical(client, key);
    }

    /** With vanilla's Toggle Use on, letting the key go does nothing and a press flips it. */
    private static void useKey(Minecraft client, boolean down) {
        KeyMapping use = client.options.keyUse;
        use.setDown(down);
        if (use.isDown() != down) {
            use.setDown(true);
        }
    }

    /** Ends a draw without a shot of ours: the key goes back to how he holds it, and vanilla lets the bow go with it. */
    private static void letGo(Minecraft client) {
        if (drawing) {
            drawing = false;
            useKey(client, held(client, client.options.keyUse));
        }
    }

    private static void tally() {
        if (shots + swings + uses > 0) {
            ModChat.log(NAME, ModChat.text(String.format(Locale.ROOT, "%s: %d Last Breath shot(s), %d swing(s), %d use(s) after the spray",
                    current == null ? "dragon" : current.colourName, shots, swings, uses)));
        }
        shots = swings = uses = 0;
    }

    /** His Emergency Cancel Key: his look and his hands are his own in this same tick. */
    private static void stopNow() {
        DebuffHand.stop();
        hisSlot = -1;
        reset();
    }

    /** Every tick without a dragon for him: his look and the slot he held come back. */
    private static void reset() {
        DebuffWalk.stop("no dragon");
        leftFor = null;
        if (!TOLD.isEmpty() && !P5State.inP5()) {
            TOLD.clear();
        }
        if (current == null && !drawing && !BODY.isHeld() && hisSlot < 0) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player != null && BODY.isHeld() && menuOpen(client, player)) { // the look cannot change under it either
            drawing = false;
            BODY.tick(player, true);
            HeldBodyKeys.keep();
            return;
        }
        letGo(client);
        holdBody(player, player != null && !hisUse(client, player) && stays(client, player));
        if (hisSlot >= 0 && player != null && (!P5State.inP5() || PartyTracker.isDead(player.getGameProfile().name())
                || !menuOpen(client, player) && hold(client, player, hisSlot))) {
            hisSlot = -1;
        }
        tally();
        current = null;
        entityId = -1;
    }

    // Testkit readouts; they only go up.
    public static int shots() { return totalShots; }
    public static int sprays() { return totalSprays; }
    public static int swings() { return totalSwings; }
    public static int uses() { return totalUses; }
    /** Ticks between the dragon's appearance and the last Ice Spray on it. */
    public static int lastSprayAge() { return lastSprayAge; }
}
