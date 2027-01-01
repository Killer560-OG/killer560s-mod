package com.killer560.hub.autosecret;

import com.killer560.hub.util.HeldKeys;
import com.killer560.hub.autoroutes.AutoRoutesFeature;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.crushers.CrusherField;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.RoomStatus;
import com.killer560.hub.livemap.autoclear.AutoClearUtils;
import com.killer560.hub.livemap.autoclear.ClearExecutor;
import com.killer560.hub.livemap.autoclear.DungeonMapPathfinder;
import com.killer560.hub.livemap.autoclear.TeleportUtils;
import com.killer560.hub.modules.Activities;
import com.killer560.hub.pathfinding.ShortWalk;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.BeforeMove;
import com.killer560.hub.util.BodyAim;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.RightClick;
import com.killer560.hub.util.SlotLoan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.Monster;
import org.slf4j.Logger;

import java.util.List;
import java.util.Locale;

/**
 * Hide When Low (ac-hide-low-1129, killer560 2026-11-29: "if it gets to low health then it will go to green room and hype
 * and wait till it gets more health. if it is on heal then it should crouch to help heal and use hype and things ... wait
 * till it is to a slider percent of their health from 20% to 100%"). Cheat build (the Dungeons Autopilot card), OFF by
 * default, and asked only while Dungeons Autopilot runs its Blood Rush or secrets part: two float reads a tick otherwise.
 * <p>
 * Under Hide Below % of max health the running part lets go at its next safe point ({@link AutoSecretFeature#yieldForHide}:
 * no warp of the Interactive Map's in flight, no route, puzzle, Quiz or door step mid-way; the Blood Rush's Auto Clear
 * between warps). He is pathed by the Interactive Map to the nearest safe room - the Entrance (the green room) or a room
 * the map shows cleared, never a puzzle, trap or the blood room - and waits there: a wither blade's Wither Impact straight
 * down every {@link #CAST_TICKS} (sooner when a mob comes within its blast, which kills it), and as Healer the sneak held
 * the whole wait and Healing Circle on its cooldown. A route that arms under him meanwhile is stopped. At Wait Until % it
 * gives the slot and the look back and the part goes on: Auto Secret decides again from where he stands, the Blood Rush
 * part starts again. A server correction never stops it (the map's executor plans again from where he was put).
 */
public final class HideWhenLow {
    private static final Logger LOGGER = ModLog.get("killer560smod-autosecret");
    private static final String CHAT = "Hide When Low";
    private static final String WHO = "[HideWhenLow]";

    /** Which Dungeons Autopilot part is running (only those two hide). */
    public enum Part { NONE, RUSH, SECRETS }

    private enum State { IDLE, GO, TRAVEL, WALK, WAIT, RESTORE }

    /** Ticks between two Wither Impacts while he waits: once a second (it has no cooldown, only its mana cost). */
    static final int CAST_TICKS = 20;
    /** The soonest a second Wither Impact goes for a mob that came within its blast. */
    static final int MOB_CAST_TICKS = 10;
    /** Healing Circle's cooldown, 2 s (the sim's and Hypixel's). */
    static final int CIRCLE_TICKS = 40;
    /** A mob this close is inside the Wither Impact blast (6 blocks, Hypixel's). */
    private static final double BLAST = 6.0;
    /** Ticks it may try to start the path, and the longest the trip may run, before it heals where it stands. */
    private static final int GO_TICKS = 40;
    private static final int TRAVEL_TICKS = 400;
    /** Longest the slot waits for a tick a swap does not follow a use (GrimAC PacketOrderE). */
    private static final int RESTORE_TICKS = 10;
    /** The walk out of the run's last room with no mana, and the trips it takes before giving up. */
    private static final int WALK_TICKS = 200;
    private static final int HOME_TRIES = 4;
    /** How far a safe spot is looked for, and how many are tried for a direct warp. */
    private static final int SAFE_REACH = 12;
    private static final int SAFE_RISE = 6;
    private static final int SAFE_TRIES = 40;
    /** Wait Until is held at least this far above Hide Below, so a wait never ends under the line it began at. */
    private static final int MIN_GAP = 5;

    private static final BodyAim BODY = new BodyAim(() -> { });

    private static State state = State.IDLE;
    private static Part part = Part.NONE;
    private static int ticks;
    private static int lastCast;
    private static int lastCircle;
    private static final SlotLoan HAND = new SlotLoan();
    private static boolean healer;
    private static boolean sneakOurs;
    /** True from the body's turn down until the cast went: only then is the body held off his view. */
    private static boolean turning;
    /** The use or Healing Circle decided at the last END, sent in the next tick (see {@link #tickStart}); its retry if held. */
    private static Runnable next;
    private static Runnable nextHeld;
    /** True from the START that queued {@link #next} for its tick's movement packet until that tick's END. */
    private static boolean sending;
    private static boolean rushResume;
    /**
     * The end of a Solo run ({@link #goHome}): the same trip, to the Entrance only, and no wait there. {@code homeWhy} is
     * the run's stop reason, {@code homeFrom} the room it ended in (a trap there may reach him: never the safe spot),
     * {@code detour} goes to another safe room first after a trip that failed.
     */
    private static boolean home;
    private static String homeWhy = "";
    private static int homeFrom = -1;
    private static int homeTries;
    private static boolean detour;
    /** A Party run's end in a trap's reach ({@link #goSafe}): the {@link #home} trip, only as far as it takes to be clear. */
    private static boolean safe;
    private static boolean walked;
    private static boolean useWas;
    private static boolean attackWas;
    /** Test hooks: the trip goes to this block (no map on the test server), and mana reads as short until the walk. */
    private static BlockPos testHome;
    private static boolean testNoMana;
    private static boolean unsafeSaid;
    /** Test hook: wait in place with this class forced (null = read it), never ending on health. */
    private static boolean test;

    // For the testkit: hides begun, Wither Impacts and Healing Circles sent, waits ended on health, and their last facts.
    private static int hides;
    private static int casts;
    private static boolean yielded;
    private static int circles;
    private static int resumes;
    private static String lastRoom = "";
    private static String lastResume = "";

    private HideWhenLow() {
    }

    /** The running part is held while it hides (Auto Secret's tick and START return at once). */
    static boolean holding() {
        return state != State.IDLE;
    }

    /** Once, after a hide during the Blood Rush part ends: the part starts again (its Auto Clear was canceled). */
    static boolean takeRushResume() {
        boolean r = rushResume;
        rushResume = false;
        return r;
    }

    private static AutoSecretConfig cfg() {
        return AutoSecretConfig.getInstance();
    }

    private static double percent(LocalPlayer p) {
        return p.getMaxHealth() <= 0 ? 100 : p.getHealth() * 100.0 / p.getMaxHealth();
    }

    /**
     * Dungeons Autopilot's END tick (also while it is off, so a stop or a test hook is seen). @return true while it hides:
     * the caller does nothing else this tick.
     */
    static boolean tick(Minecraft client, Part running) {
        LocalPlayer p = client.player;
        sending = false;
        if (state == State.IDLE) {
            if (running == Part.NONE || p == null || !cfg().isHideWhenLow() || p.isDeadOrDying()
                    || percent(p) >= cfg().getHideBelowPercent()) {
                unsafeSaid = false;
                return false;
            }
            boolean let = running == Part.RUSH
                    ? !ClearExecutor.warpInFlight() && (!Activities.isRunning("autoclear") || cancelRush())
                    : AutoSecretFeature.yieldForHide();
            if (!let) {
                if (!unsafeSaid) {
                    unsafeSaid = true;
                    LOGGER.info("{} health {}% under {}% - waiting for the step's safe point", WHO, fmt(percent(p)),
                            cfg().getHideBelowPercent());
                }
                return false;
            }
            begin(p, running, null);
            ModChat.log(CHAT, ModChat.bad("Low health "), ModChat.value(fmt(percent(p)) + "%"),
                    ModChat.dim(" - hiding until " + until() + "%"));
            return true;
        }
        if (p == null || client.level == null || !test && running != part) {
            cancel(client, "the run ended");
            return false;
        }
        ticks++;
        if (Activities.isRunning("autoroutes")) {
            AutoRoutesFeature.cancelForInteractiveMap(home ? "the trip to the green room"
                    : "Hide When Low");   // a start node he stands on armed
        }
        switch (state) {
            case GO -> go(p);
            case TRAVEL -> {
                if (!Activities.isRunning("mapwarps") || ticks > TRAVEL_TICKS) {
                    if (Activities.isRunning("mapwarps")) {
                        Activities.stop("mapwarps", "");
                    }
                    ClearExecutor.setExternalOwner(false);
                    if (home) {
                        arrived(p);
                    } else {
                        wait(p);
                    }
                } else if (home && ticks % 5 == 0 && manaShort(p) && !walked
                        && DungeonLayout.capture().currentRoom() == homeFrom) {
                    Activities.stop("mapwarps", "");
                    ClearExecutor.setExternalOwner(false);
                    state = State.GO;
                    ticks = 0;
                }
            }
            case WALK -> walk(client, p);
            case WAIT -> heal(client, p);
            case RESTORE -> restore(client, p);
            default -> {
            }
        }
        return true;
    }

    /**
     * Solo ended with nothing left it can reach: to the Entrance (the green room) and stay, the trip starting in this tick.
     * The run stays on, held, until he is there, so his movement keys, the switch and Escape end it as they end any step.
     *
     * @return false when there is nowhere to go (already there, or Dungeons Autopilot is off): the run stops where it is
     */
    static boolean goHome(Minecraft client, String why) {
        return endTrip(client, why, false);
    }

    /**
     * A Party run ended: he takes over where he stands, unless a trap there can reach him. Then to the quickest spot
     * clear of it, as {@link #goHome} goes.
     *
     * @return false when the spot is safe: nothing is done
     */
    static boolean goSafe(Minecraft client, String why) {
        return client.player != null && inDanger(client.player) && endTrip(client, why, true);
    }

    /** In a crusher's sweep, in lava, or in a trap room. */
    private static boolean inDanger(LocalPlayer p) {
        return p.isInLava() || CrusherField.inSweep(p.getX(), p.getY(), p.getZ())
                || isRoom(DungeonLayout.capture().currentRoom(), "TRAP");
    }

    private static boolean isRoom(int room, String type) {
        return room >= 0 && RoomStatus.rooms().stream().anyMatch(r -> r.room() == room && r.isType(type));
    }

    /** Floor blocks near him to stand on out of a trap's reach, nearest first. */
    private static List<BlockPos> safeBlocks(LocalPlayer p, DungeonLayout layout) {
        List<BlockPos> out = new java.util.ArrayList<>();
        BlockPos at = p.blockPosition();
        for (BlockPos b : BlockPos.betweenClosed(at.offset(-SAFE_REACH, -SAFE_RISE, -SAFE_REACH),
                at.offset(SAFE_REACH, SAFE_RISE, SAFE_REACH))) {
            if (!TeleportUtils.standable(b) || CrusherField.inSweepOn(b) || !p.level().getFluidState(b.above()).isEmpty()) {
                continue;
            }
            int room = layout.roomAtWorld(b.getX() + 0.5, b.getZ() + 0.5);
            if (!isRoom(room, "TRAP") && !isRoom(room, "BLOOD")) {
                out.add(b.immutable());
            }
        }
        out.sort(java.util.Comparator.comparingDouble(b -> b.distSqr(at)));
        return out;
    }

    /** One sneaking warp onto the nearest safe block a look reaches: no trip to another room is quicker. */
    private static boolean hopClear(LocalPlayer p, DungeonLayout layout) {
        int tries = 0;
        ClearExecutor.setExternalOwner(true);
        for (BlockPos b : safeBlocks(p, layout)) {
            if (ClearExecutor.etherDirectFast(b, null)) {
                lastRoom = b.toShortString();
                LOGGER.info("{} warping to {}, out of the trap's reach", WHO, lastRoom);
                state = State.TRAVEL;
                ticks = 0;
                return true;
            }
            if (++tries >= SAFE_TRIES) {
                break;
            }
        }
        ClearExecutor.setExternalOwner(false);
        return false;
    }

    private static boolean endTrip(Minecraft client, String why, boolean onlyClear) {
        LocalPlayer p = client.player;
        if (p == null || state != State.IDLE || !DungeonsAutopilot.isOn()) {
            return false;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int here = layout.currentRoom();
        if (!onlyClear && isRoom(here, "ENTRANCE")) {
            return false;
        }
        home = true;
        safe = onlyClear;
        homeWhy = why;
        homeFrom = here;
        homeTries = 0;
        detour = false;
        walked = false;
        useWas = client.options.keyUse.isDown();
        attackWas = client.options.keyAttack.isDown();
        part = Part.SECRETS;
        ticks = 0;
        HAND.mark(p);
        state = State.GO;
        LOGGER.info("{} the run is over ({}) - going {} from {}", WHO, why,
                safe ? "out of the trap's reach" : "to the green room",
                here >= 0 ? layout.name(here) : "?");
        go(p);
        return true;
    }

    /** A fresh use or attack click of his ends the trip to the green room for good (a held one counts from its release). */
    private static boolean hisClick(Minecraft client) {
        if (com.killer560.hub.compat.McCompat.screen(client) != null) {
            return false;
        }
        boolean use = client.options.keyUse.isDown();
        boolean attack = client.options.keyAttack.isDown();
        boolean his = use && !useWas || attack && !attackWas || ActionGate.hisClickQueued(client.options.keyUse)
                || ActionGate.hisClickQueued(client.options.keyAttack);
        useWas = use;
        attackWas = attack;
        if (his) {
            AutoSecretFeature.stop("you clicked", true);
            cancel(client, "you clicked");
        }
        return his;
    }

    /** The run stopped (his key, click or switch, the boss, the world): the trip to the green room ends with it. */
    static void cancelHome(Minecraft client, String why) {
        if (home) {
            cancel(client, why);
        }
    }

    private static boolean manaShort(LocalPlayer p) {
        if (testNoMana) {
            return true;
        }
        int slot = ItemIdentity.findEtherwarpSlot(p);
        return slot >= 0 && com.killer560.hub.modules.Modules.installed("playerstats")
                && com.killer560.hub.playerstats.PlayerStatsFeature.manaTooLowForAotv(p.getInventory().getItem(slot));
    }

    /** No mana to warp out of the room the run ended in: on foot to its nearest open door, which is out of its traps. */
    private static boolean startWalk(Minecraft client, LocalPlayer p, DungeonLayout layout) {
        String because = manaShort(p) ? "mana is short" : "no warp reaches a safe spot";
        walked = true;
        testNoMana = false;
        if (!ShortWalk.mixinApplied() || Activities.isRunning("shortwalk")) {
            return false;
        }
        List<BlockPos> doors = new java.util.ArrayList<>();
        if (safe) {
            safeBlocks(p, layout).stream().limit(SAFE_TRIES).forEach(b -> doors.add(b.above()));
        }
        for (int idx = 0; !safe && idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            int step = (idx % DungeonLayout.GRID) % 2 != 0 ? 1 : DungeonLayout.GRID;
            if (layout.isDoor(idx) && !layout.isLocked(idx) && idx - step >= 0 && idx + step < DungeonLayout.GRID
                    * DungeonLayout.GRID && (layout.roomOfCell(idx - step) == homeFrom
                    || layout.roomOfCell(idx + step) == homeFrom)) {
                doors.add(DungeonLayout.doorBlock(idx));
            }
        }
        doors.sort(java.util.Comparator.comparingDouble(d -> d.distSqr(p.blockPosition())));
        for (BlockPos door : doors) {
            ShortWalk.Plan plan = ShortWalk.plan(client.level, p, door,
                    safe ? at -> !CrusherField.inSweep(at.x, at.y, at.z) : null, true);
            if (plan != null) {
                LOGGER.info("{} {} - walking to {} at {} first", WHO, because, safe ? "a safe spot" : "the door",
                        door.toShortString());
                ShortWalk.start(plan, WHO);
                state = State.WALK;
                ticks = 0;
                return true;
            }
        }
        LOGGER.info("{} {} and no walk leads out - warping", WHO, because);
        return false;
    }

    private static void walk(Minecraft client, LocalPlayer p) {
        BODY.tick(p, true);
        float pitch = net.minecraft.util.Mth.clamp(p.getXRot(), -90f, 90f);
        ShortWalk.Status s = ShortWalk.tick(client.level, p, yaw -> BODY.turn(p, yaw, pitch));
        if (s != ShortWalk.Status.WALKING || ticks > WALK_TICKS) {
            Activities.stop("shortwalk", WHO);
            BODY.giveBack(p);
            state = State.GO;
            ticks = 0;
        }
    }

    /** A trip to the green room ended: there, or one step of the way to it, or it failed and another room is tried. */
    private static void arrived(LocalPlayer p) {
        if (testHome != null) {
            finishHome(p, p.blockPosition().distSqr(testHome) <= 4 ? "arrived" : "short of it");
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int here = layout.currentRoom();
        if (safe ? !inDanger(p) : isRoom(here, "ENTRANCE")) {
            finishHome(p, safe ? "out of the trap's reach" : "in the green room");
        } else if (++homeTries > HOME_TRIES) {
            ModChat.send("Autopilot", ModChat.bad(safe ? "Could not get clear of the trap" : "Could not reach the green room"),
                    ModChat.dim(" - stopping here"));
            finishHome(p, "could not reach it");
        } else {
            detour = !detour;
            LOGGER.info("{} at {} instead of the green room - trying {}", WHO, here >= 0 ? layout.name(here) : "?",
                    detour ? "another safe room first" : "the green room again");
            state = State.GO;
            ticks = 0;
        }
    }

    private static void finishHome(LocalPlayer p, String how) {
        LOGGER.info("{} the run's end trip is over: {}", WHO, how);
        String why = homeWhy;
        home = false;
        test = false;
        testHome = null;
        lastRoom = how;
        state = State.IDLE;
        part = Part.NONE;
        AutoSecretFeature.stopQuietly(why + " - " + how);
    }

    private static void begin(LocalPlayer p, Part running, Boolean forceHealer) {
        hides++;
        home = false;
        safe = false;
        part = running;
        ticks = 0;
        lastCast = -CAST_TICKS;
        lastCircle = -CIRCLE_TICKS;
        HAND.mark(p);
        healer = forceHealer != null ? forceHealer
                : com.killer560.hub.leapmenu.PartyTracker.selfClass() == DungeonClass.HEALER;
        LOGGER.info("{} hiding at {}% (under {}%) during the {} part, {}waits until {}%", WHO, fmt(percent(p)),
                cfg().getHideBelowPercent(), running, healer ? "as Healer (sneak held), " : "", until());
        state = State.GO;
    }

    /** The Blood Rush part's Auto Clear lets go between warps; it starts again after the wait. */
    private static boolean cancelRush() {
        Activities.stop("autoclear", "");
        rushResume = true;
        return true;
    }

    private static int until() {
        return Math.min(100, Math.max(cfg().getHideUntilPercent(), cfg().getHideBelowPercent() + MIN_GAP));
    }

    /** The nearest safe room (the Entrance, or a cleared room that is no puzzle, trap or blood room), pathed by the map. */
    private static void go(LocalPlayer p) {
        if (testHome != null) {
            ClearExecutor.setExternalOwner(true);
            ClearExecutor.etherPath(testHome.below(), null);
            state = State.TRAVEL;
            ticks = 0;
            return;
        }
        DungeonLayout layout = DungeonLayout.capture();
        int here = layout.currentRoom();
        if (home && safe && !inDanger(p)) {
            arrived(p);
            return;
        }
        if (home && !walked && here == homeFrom && manaShort(p) && startWalk(Minecraft.getInstance(), p, layout)) {
            return;
        }
        // No warp reaches a spot from here (a piston or wall in every line): the same spots on foot, before any room trip.
        if (home && safe && (hopClear(p, layout) || !walked && startWalk(Minecraft.getInstance(), p, layout))) {
            return;
        }
        RoomStatus.Room best = null;
        int bestSteps = Integer.MAX_VALUE;
        if (here >= 0) {
            for (RoomStatus.Room r : RoomStatus.rooms()) {
                if (!(r.isType("ENTRANCE") || r.cleared()) || r.isType("PUZZLE") || r.isType("TRAP") || r.isType("BLOOD")) {
                    continue;
                }
                if (home && (safe ? r.room() == homeFrom : detour ? r.room() == here || r.room() == homeFrom
                        : !r.isType("ENTRANCE"))) {
                    continue;
                }
                List<DungeonMapPathfinder.RoomStep> path = r.room() == here ? null
                        : DungeonMapPathfinder.findPath(layout, here, r.room(), false);
                int steps = r.room() == here ? 0 : path == null ? Integer.MAX_VALUE : path.size() - 1;
                if (steps < bestSteps && !(home && steps == Integer.MAX_VALUE)) {
                    bestSteps = steps;
                    best = r;
                }
            }
        }
        if (best != null && bestSteps == 0) {
            lastRoom = best.name();
            LOGGER.info("{} already in {}, a safe room", WHO, best.name());
            if (home) {
                arrived(p);
            } else {
                wait(p);
            }
            return;
        }
        if (best != null) {
            ClearExecutor.setExternalOwner(true);
            if (AutoClearUtils.pathToRoom(layout, best.room(), best.mainTile(), 0)) {
                lastRoom = best.name();
                LOGGER.info("{} pathing to {} ({} room step(s)){}", WHO, best.name(), bestSteps, home ? "" : " to heal");
                state = State.TRAVEL;
                ticks = 0;
                return;
            }
            ClearExecutor.setExternalOwner(false);
        }
        if (home) {
            if (ticks > (detour ? GO_TICKS : GO_TICKS / 8)) {
                arrived(p);
            }
        } else if (ticks > GO_TICKS) {
            lastRoom = here >= 0 ? layout.name(here) : "?";
            LOGGER.info("{} no path to a safe room from {} - healing where he stands", WHO, lastRoom);
            wait(p);
        }
    }

    private static void wait(LocalPlayer p) {
        LOGGER.info("{} waiting in {} at {}% for {}%", WHO, lastRoom, fmt(percent(p)), until());
        state = State.WAIT;
        ticks = 0;
        lastCast = -CAST_TICKS;
        lastCircle = -CIRCLE_TICKS;
    }

    /** One tick of the wait: at most one action (a swap, a turn, a use or Healing Circle), then the health check. */
    private static void heal(Minecraft client, LocalPlayer p) {
        // His own click or a screen of his comes first: no turn, use or sneak under it (the body goes back to his view a
        // tick later), so his use_item_on / container click never carries our look or our sneak (1129-hx-hidelow-same-*).
        boolean his = his(client);
        if (his) {
            turning = false;
        }
        BODY.tick(p, turning);
        if (healer && !his) {
            HeldKeys.press(client.options.keyShift, true);
            sneakOurs = true;
        } else {
            releaseSneak(client);
        }
        if (!test && percent(p) >= until()) {
            resumes++;
            lastResume = fmt(percent(p)) + "% in " + lastRoom;
            LOGGER.info("{} health {}% reached {}% after {} tick(s) - going on", WHO, fmt(percent(p)), until(), ticks);
            ModChat.log(CHAT, ModChat.good("Healed "), ModChat.value(fmt(percent(p)) + "%"), ModChat.dim(" - going on"));
            state = State.RESTORE;
            ticks = 0;
            return;
        }
        int blade = ItemIdentity.findHotbarSlot(p, "HYPERION");   // any wither blade
        // A turn made for a mob casts the next tick: asked only on its count of 5, the use would wait 4 more.
        boolean mob = (turning || mobCastDue(ticks)) && mobNear(client, p);
        if (his) {
            return;
        }
        if (blade >= 0 && (ticks - lastCast >= CAST_TICKS || mob)) {
            impact(client, p, blade);
        } else if (circleDue(ticks) && !HotbarSelect.swapWouldFlag()
                && ActionGate.tryAct(ActionGate.Actor.ROUTE)) {
            // Healing Circle, the Healer's class ability (Drop Stack, see AbilityKeybindsFeature): an orb where he looks.
            // This runs at the END of the tick, after its movement packet: queued for the head of the next one (GrimAC's
            // experimental Post flags an action sent after the tick's flying packet).
            later(() -> {
                p.connection.send(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS,
                        BlockPos.ZERO, Direction.DOWN));
                circles++;
                LOGGER.info("{} Healing Circle at {}%", WHO, fmt(percent(p)));
            }, () -> lastCircle -= CIRCLE_TICKS);
            lastCircle = ticks;
        }
    }

    private static boolean his(Minecraft client) {
        return com.killer560.hub.util.ModScreens.blocksAutomation(client) || client.options.keyUse.isDown()
                || client.options.keyAttack.isDown() || ActionGate.hisClickQueued(client.options.keyUse);
    }

    /** Whether the END that reads {@code t} may cast again for a mob within the blast. */
    private static boolean mobCastDue(int t) {
        return t - lastCast >= MOB_CAST_TICKS && t % 5 == 0;
    }

    private static boolean circleDue(int t) {
        return healer && t - lastCircle >= CIRCLE_TICKS;
    }

    /**
     * A tick the wait leaves free for a melee hit on a mob that followed him in ({@code autoclear/DefendMelee}, at START):
     * no turn of the wait's is held, no use or Healing Circle of its goes out in it, its END starts none and no click of
     * his is down, so the hit never costs a Wither Impact its tick.
     */
    public static boolean quietForMelee(Minecraft client) {
        LocalPlayer p = client.player;
        if (state != State.WAIT || p == null || turning || sending || next != null || BODY.isHeld() || his(client)) {
            return false;
        }
        int t = ticks + 1;   // what this tick's END reads
        return !circleDue(t) && (ItemIdentity.findHotbarSlot(p, "HYPERION") < 0
                || t - lastCast < CAST_TICKS && !mobCastDue(t));
    }

    private static void later(Runnable send, Runnable held) {
        next = send;
        nextHeld = held;
    }

    /**
     * START of the tick (from AutoSecretFeature.tickStart): the action decided at the last END goes at the head of this
     * tick's movement packet, so after every click of his in this tick, and not at all when his use, click or attack already
     * went in it (GrimAC PacketOrderI / PacketOrderN); then it is tried again at the next END.
     */
    static void tickStart() {
        Minecraft client = Minecraft.getInstance();
        LocalPlayer p = client.player;
        // Here, before the keybinds take a queued press: a click of his ends the trip to the green room.
        if (home && p != null && hisClick(client)) {
            return;
        }
        // His click waiting for this tick's keybinds: the body goes back to his look now, before any packet of this tick,
        // so his use or attack carries the look the server hears (GrimAC RotationPlace); our action waits.
        // A use given up for his click once goes first the next time: his click waits a tick. Else clicks at a block, which
        // themselves wait a tick after our turn, fall on every ready use and no Wither Impact goes.
        if (yielded && next != null && !client.options.keyUse.isDown() && !client.options.keyAttack.isDown()
                && ActionGate.hisClickQueued(client.options.keyUse)) {
            ActionGate.holdHisCast(client);
        }
        if (p != null && BODY.isHeld() && (client.options.keyUse.isDown() || client.options.keyAttack.isDown()
                || ActionGate.hisClickQueued(client.options.keyUse) || ActionGate.hisActGoesThisTick(client))) {
            BODY.giveBack(p);
            turning = false;
            if (next != null) {
                next = null;
                nextHeld.run();
                turning = false;
                yielded = true;
            }
            return;
        }
        Runnable send = next;
        Runnable held = nextHeld;
        if (send == null) {
            return;
        }
        next = null;
        sending = true;
        BeforeMove.queue(() -> {
            if (state != State.WAIT) {
                return;
            }
            // A teleport accept in this tick told the server another look: a use at ours now is BadPacketsJ.
            if (HotbarSelect.swapWouldFlag() || com.killer560.hub.util.PlaceRotationGuard.acceptSinceMove()) {
                LOGGER.info("{} held a tick: {} went first", WHO, HotbarSelect.swapWouldFlag()
                        ? "his " + HotbarSelect.orderConflict() : "a teleport accept");
                held.run();
            } else {
                send.run();
            }
        });
    }

    /**
     * The body straight down (the server hears it first), then the blade in hand and the use together at the head of the next
     * tick's movement packet: a swap of its own tick would be undone by his scroll before the use (1129-hx-hidelow-same-swap).
     */
    private static void impact(Minecraft client, LocalPlayer p, int blade) {
        if (!turning || p.getXRot() != 90f || RightClick.mustTurnFirst(p, p.getYRot(), 90f, WHO)) {
            BODY.turn(p, p.getYRot(), 90f);
            turning = true;
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.ROUTE)) {
            return;
        }
        // At the head of the next tick's movement packet (this is the END of the tick, past its flying packet: GrimAC's
        // experimental Post), still with the blade in hand and the body down, or not at all.
        later(() -> {
            int b = ItemIdentity.findHotbarSlot(p, "HYPERION");
            if (client.player == p && b >= 0 && p.getXRot() == 90f) {
                if (p.getInventory().getSelectedSlot() != b) {
                    HotbarSelect.select(client, p, b);   // ahead of the use, as a scroll then a click
                }
                RightClick.beforeUse(client, p, p.getYRot(), 90f, WHO);
                client.gameMode.useItem(p, InteractionHand.MAIN_HAND);
                com.killer560.hub.compat.McCompat.swingUse(p);
                casts++;
                yielded = false;
                LOGGER.info("{} Wither Impact straight down at {}%", WHO, fmt(percent(p)));
            }
        }, () -> {
            lastCast -= CAST_TICKS;
            turning = true;   // the body is still down: the retry goes at the next END, a tick later
        });
        turning = false;
        lastCast = ticks;
    }

    private static boolean mobNear(Minecraft client, LocalPlayer p) {
        return !client.level.getEntitiesOfClass(Monster.class, p.getBoundingBox().inflate(BLAST),
                m -> m.isAlive() && !com.killer560.hub.mobesp.GhostMobs.dead(m)).isEmpty();
    }

    /** The sneak up, the look and the slot he held back (the slot on a tick no use of this one went out in). */
    private static void restore(Minecraft client, LocalPlayer p) {
        releaseSneak(client);
        BODY.giveBack(p);
        if (HotbarSelect.swapWouldFlag() && ticks <= RESTORE_TICKS) {
            return;
        }
        HAND.giveBack(client, p);
        state = State.IDLE;
        part = Part.NONE;
    }

    private static void releaseSneak(Minecraft client) {
        if (sneakOurs) {
            sneakOurs = false;
            HeldKeys.press(client.options.keyShift, false);
        }
    }

    /** Dungeons Autopilot stopped (or the part changed under it): lets go now, the slot left as it is. */
    static void cancel(Minecraft client, String why) {
        if (state == State.IDLE) {
            return;
        }
        LOGGER.info("{} canceled in state {}: {}", WHO, state, why);
        if (state == State.TRAVEL && Activities.isRunning("mapwarps")) {
            Activities.stop("mapwarps", "");
        }
        if (state == State.TRAVEL) {
            ClearExecutor.setExternalOwner(false);
        }
        if (state == State.WALK) {
            Activities.stop("shortwalk", why);
        }
        home = false;
        testHome = null;
        testNoMana = false;
        releaseSneak(client);
        BODY.giveBack(client.player);
        HAND.forget();
        state = State.IDLE;
        part = Part.NONE;
        rushResume = false;
        test = false;
    }

    private static String fmt(double v) {
        return String.format(Locale.US, "%.0f", v);
    }

    // ------------------------------------------------------------------------------------------------- testkit only

    /**
     * Testkit: waits and heals where he stands as if a hide had begun ({@code healer} forces the class), never ending on
     * health; null stops it (the slot left as it is). Runs from Dungeons Autopilot's END tick, so with it off too.
     */
    public static void testHealHere(Boolean healer) {
        Minecraft mc = Minecraft.getInstance();
        cancel(mc, "test");
        if (healer == null || mc.player == null) {
            return;
        }
        test = true;
        begin(mc.player, Part.NONE, healer);
        lastRoom = "test";
        wait(mc.player);
    }

    /** Testkit: the run-end trip to {@code goal} with Dungeons Autopilot off; null ends it. */
    public static void testGoHome(BlockPos goal) {
        Minecraft mc = Minecraft.getInstance();
        cancel(mc, "test");
        if (goal == null || mc.player == null) {
            return;
        }
        test = true;
        home = true;
        testHome = goal;
        homeWhy = "test";
        homeFrom = -1;
        homeTries = 0;
        useWas = mc.options.keyUse.isDown();
        attackWas = mc.options.keyAttack.isDown();
        part = Part.NONE;
        ticks = 0;
        HAND.mark(mc.player);
        state = State.GO;
    }

    /** Testkit: mana reads as short until the walk out of the room has started. */
    public static void testNoMana() {
        testNoMana = true;
    }

    public static int hides() {
        return hides;
    }

    public static int casts() {
        return casts;
    }

    public static int circles() {
        return circles;
    }

    public static int resumes() {
        return resumes;
    }

    public static String lastRoom() {
        return lastRoom;
    }

    public static String lastResume() {
        return lastResume;
    }

    public static String state() {
        return state.name();
    }
}
