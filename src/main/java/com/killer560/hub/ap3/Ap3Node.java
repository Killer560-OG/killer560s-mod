package com.killer560.hub.ap3;

import com.killer560.hub.dungeonclass.DungeonClass;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * One node of an AP3 chain (F7/M7 boss-fight movement, any phase). Cheat build only. Flattened into a single
 * class, like {@code autoroutes/RouteNode}, so it round-trips through the hand-editable chains file without a
 * polymorphic type registry.
 * <p>
 * Everything spatial is in <b>absolute world coordinates</b>: the boss arena is fixed, so none of Auto Routes'
 * room-relative transform applies here.
 * <p>
 * <b>Trigger box.</b> Every node owns a box {@link #width} x {@link #length} blocks (width across, length along
 * the grid-snapped {@link #boxYaw()}; 0.5 x 0.5 by default) centered on the node. Every node is armed on its own: walking INTO its box fires it, in whatever order
 * you reach the nodes (killer560, 2026-09-20: "node one, then node two, then node 4, then node 18, they should all
 * fire ... The order never matters"); same-tick collisions fire one per tick by {@link Type#priority()}. "/ap3 add
 * walk w1 l1" sets the box "in whole blocks, any size". A held Walk carries you into the next box.
 * <p>
 * <b>Snapping</b> (killer560: "All align nodes snap you to .5/.5 on the block by default. '/ap3 add align precise'
 * uses your exact current coordinates instead"): X and Z snap to the block center ONCE at placement
 * ({@link #snapCentre}) unless the node is {@link #precise}; Y snaps to the block floor.
 * <p>
 * <b>Modifiers</b> (his "modifiers, replacing the wait node", and they apply to ANY node): {@link #waitAfterMs}
 * holds the next queued node by that long after this one is done. (The {@code close} modifier, which made a node
 * wait for a manual left click or a closed GUI, was removed on 2026-10-06.)
 * <p>
 * A stored {@link #yaw} is <b>data</b>: it is only ever turned into a world direction ({@link #dir()}) or handed to
 * {@code RouteRotation} as a target that becomes a wrapped delta on the live yaw. It is never written to the player
 * (Rotation 360 rule).
 */
public final class Ap3Node {

    /** Node kinds. Aliases in {@link #parse} are the {@code /ap3 add <type>} spellings; the pre-2026-09-20 names
     *  (LINE, AXIS_LINE, LEAP_DETECTOR) still parse so a recorded chain keeps loading. WAIT and BREAKER are gone
     *  (a modifier and Breaker Aura respectively) - {@link Ap3Store} migrates those, {@link #parse} does not. */
    public enum Type {
        ALIGN, AXIS_ALIGN, WALK, RUN, LEAP, LEAP_COUNTER, TERMINAL, STOP, LOOK, BOOM, STOPWATCH, JUMP, EDGE, BLOCK, FAST_ALIGN,
        PATH, NO_GO, TERM_AURA, USE, BLINK_CHARGE, BLINK_RELEASE, CRYSTAL;

        public static Type parse(String s) {
            if (s == null) {
                return null;
            }
            String key = s.trim().toLowerCase(Locale.ROOT).replace('-', '_');
            return switch (key) {
                // killer560 (2026-09-29): "add a use node for things to ap3 that uses an item at the angle
                // the player was looking when they made the node."
                case "use", "rightclick", "right_click", "u" -> USE;
                case "align", "line", "l", "a" -> ALIGN;
                case "axisalign", "axis_align", "axisline", "axis_line", "axis", "al", "aa", "wall" -> AXIS_ALIGN;
                case "walk", "w" -> WALK;
                case "run", "r", "sprint" -> RUN;
                case "leap" -> LEAP;
                case "leapcounter", "leap_counter", "counter", "lc", "leapdetector", "leap_detector", "ld" -> LEAP_COUNTER;
                case "terminal", "term", "t" -> TERMINAL;
                case "stop" -> STOP;
                case "look", "rotate" -> LOOK;
                case "boom", "superboom", "tnt" -> BOOM;
                case "stopwatch", "sw", "timer" -> STOPWATCH;
                case "jump", "j" -> JUMP;
                case "block", "place", "slab", "b" -> BLOCK;
                case "edge", "edgejump", "edge_jump", "ej" -> EDGE;
                // Named Test Align while it was being tried out; "fastalign" also parsed to a plain Align between
                // the old Fast Align being removed (2026-09-21) and this one taking the name, so both words land here.
                case "fastalign", "fast_align", "fast", "fa", "testalign", "test_align", "ta" -> FAST_ALIGN;
                case "path", "route", "gate", "p" -> PATH;
                case "nogo", "no_go", "avoid", "blacklist", "keepout" -> NO_GO;
                case "termaura", "term_aura", "taura", "opento" -> TERM_AURA;
                // killer560 (2026-10-26): "/ap3 add blinkcharge and /ap3 add blinkrelease".
                case "blinkcharge", "blink_charge", "bcharge" -> BLINK_CHARGE;
                case "blinkrelease", "blink_release", "brelease" -> BLINK_RELEASE;
                // killer560 (2026-11-01): "add a crystal node. It should work for getting crystals with spring boots."
                case "crystal", "springboots", "spring_boots", "spring", "cr" -> CRYSTAL;
                default -> null;
            };
        }

        /** Short label for chat / the settings tab / world labels. */
        public String label() {
            return switch (this) {
                case ALIGN -> "Align";
                case AXIS_ALIGN -> "Axis Align";
                case WALK -> "Walk";
                case RUN -> "Run";
                case LEAP -> "Leap";
                case LEAP_COUNTER -> "Leap Counter";
                case TERMINAL -> "Terminal";
                case STOP -> "Stop";
                case LOOK -> "Look";
                case USE -> "Use";
                case BOOM -> "Boom";
                case STOPWATCH -> "Stopwatch";
                case JUMP -> "Jump";
                case EDGE -> "Edge Jump";
                case BLOCK -> "Block";
                case FAST_ALIGN -> "Fast Align";
                case PATH -> "Path";
                case NO_GO -> "No Go";
                case TERM_AURA -> "Term Aura";
                case BLINK_CHARGE -> "Blink Charge";
                case BLINK_RELEASE -> "Blink Release";
                case CRYSTAL -> "Crystal";
            };
        }

        /** The two alignment nodes - the ones that END a held walk. */
        public boolean isAlign() {
            return this == ALIGN || this == AXIS_ALIGN || this == FAST_ALIGN;
        }

        /** Nodes that fire WITHOUT ending a held walk - every type but the four that are about movement itself.
         *  killer560 (2026-10-06): "hitting a node doesnt stop another node unless it is something like i am using a
         *  run and hit a walk i should start walking or if i hit a stop node or align node." So only WALK / RUN
         *  (they replace the hold), STOP and the aligns end it, plus LEAP (a teleport: "drops all movement") and
         *  PATH (the route takes the movement over). Before that it was a list of exceptions (JUMP, EDGE, BLOCK, USE,
         *  STOPWATCH) and a LOOK, BOOM, TERMINAL, LEAP_COUNTER or TERM_AURA silently stopped the run.
         *  TERM_AURA stops him like a STOP since 2026-11-01 (killer560: "for ap3 make it so a termaura node will make you
         *  stop as well just like a stop node"): the walk ends, nothing is pressed, and it brakes as a STOP does. */
        public boolean keepsHold() {
            return switch (this) {
                // A Blink Charge stops him where it is: Charge banks only ticks he stands still in.
                // A Crystal charges the Spring Boots standing: the walk ends and he crouches where the node is.
                case WALK, RUN, STOP, ALIGN, AXIS_ALIGN, FAST_ALIGN, LEAP, PATH, BLINK_CHARGE, TERM_AURA, CRYSTAL -> false;
                default -> true;
            };
        }

        /** The nodes that take over or end the movement (see {@link #keepsHold}): a WALK / RUN / JUMP / EDGE hit
         *  while one of these is being performed or waits ahead of it in the queue waits its turn. */
        public boolean ownsMovement() {
            return !keepsHold() && !isMover();
        }

        /** The two movers (they start a held walk that lasts until any other node fires). */
        public boolean isMover() {
            return this == WALK || this == RUN;
        }

        /**
         * The universal priority when more than one node triggers on the same tick - LOWER fires first, one per
         * tick. killer560 (2026-09-20): "There should be a universal priority though. stop should go first, then
         * align, then look, then walk, then boom, then leap. So if i hit a boom and leap node on the same tick then
         * it should boom then the next tick leap." He named those six; the rest are slotted in: a STOPWATCH split is
         * a timestamp and belongs at the instant you hit the box, ahead of a stop that takes ticks to settle; the two
         * waits (TERMINAL, LEAP_COUNTER) sit after look and before walk, so "stop, do the terminal, walk on" reads in
         * that order and a walk in the same box does not start and get cut by the terminal's own hold-drop.
         */
        public int priority() {
            return switch (this) {
                case STOPWATCH -> 0;
                case STOP -> 1;
                case ALIGN, AXIS_ALIGN, FAST_ALIGN -> 2;
                case LOOK -> 3;
                case TERMINAL -> 4;
                case LEAP_COUNTER -> 5;
                case WALK, RUN -> 6;
                // right after a walk in the same box, so the walk is already driving when the jump goes in
                // A Use fires in the box like a Boom does, after the movement nodes have had it.
                case USE -> 7;
                case JUMP, EDGE, BLOCK -> 7;
                // A Path node starts / continues the optimized route; No Go is data for the planner and never fires.
                case PATH -> 6;
                case NO_GO -> 99;
                // Opening the terminal is the point of standing here: before a walk carries you past it.
                case TERM_AURA -> 4;
                case BOOM -> 8;
                case LEAP -> 9;
                // A charge waits like a terminal does (stand, charge, walk on); a release fires along the movement, so
                // after a walk in the same box has started it.
                case BLINK_CHARGE -> 4;
                case BLINK_RELEASE -> 7;
                // Charging waits like a terminal or a Blink Charge does: stand, charge, jump.
                case CRYSTAL -> 4;
            };
        }

        /**
         * Whether a node of this type reads its {@link Ap3Node#yaw}: the travel direction of a WALK / RUN, and the aim of
         * the four nodes that look somewhere ({@link #usesPitch()}). Every other type is placed and run without it
         * (traced through {@code Ap3Executor}, {@code Ap3Renderer} and the route planner, 2026-10-06), so its yaw is
         * neither shown in the editor nor saved - killer560 (2026-10-06): "For nodes like align i do not need yaw or
         * pitch so dont have it saved". The trigger box's orientation is the one thing a yaw also decided for those
         * types; {@link #clearUnusedFields()} keeps that exact by turning the box instead.
         */
        public boolean usesYaw() {
            return this == WALK || this == RUN || usesPitch();
        }

        /** Whether a node of this type reads its {@link Ap3Node#pitch}: the nodes that aim (LOOK, BOOM, BLOCK, USE). */
        public boolean usesPitch() {
            return this == LOOK || this == BOOM || this == BLOCK || this == USE;
        }

        /** Whether {@link Ap3Node#useItemId} means anything: only a USE swaps to an item. */
        public boolean usesItem() {
            return this == USE;
        }

        /** Whether {@link Ap3Node#name} means anything: only a STOPWATCH reports its time under a name. */
        public boolean usesName() {
            return this == STOPWATCH;
        }

        /** Whether {@link Ap3Node#blinkTicks} means anything: the two Blink nodes. */
        public boolean usesBlinkTicks() {
            return this == BLINK_CHARGE || this == BLINK_RELEASE;
        }

        /** Whether the Precise flag can be set from the editor - the types {@code /ap3 set <n> precise} accepts. */
        public boolean usesPrecise() {
            return isAlign() || this == PATH;
        }

        /** Nodes that block waiting for something outside the executor's control. A manual LEFT-CLICK satisfies
         *  any of them (killer560: "if I ever left click manually, then it should act like the terminal was
         *  completed. Same thing for leaps or any other type of wait modifier"). */
        public boolean isWaiting() {
            return this == LEAP || this == LEAP_COUNTER || this == TERMINAL || this == BLINK_CHARGE;
        }
    }

    /** What a {@link Type#LEAP} node targets. */
    public enum LeapMode {
        /** Whoever Fast Leap's target for this area resolves to. */
        DEFAULT,
        /** First alive teammate of {@link Ap3Node#leapClass} (through {@code ClassOverrides}). */
        CLASS,
        /** A specific IGN ({@link Ap3Node#leapIgn}). */
        IGN;

        public static LeapMode parse(String s) {
            if (s == null) {
                return null;
            }
            return switch (s.trim().toLowerCase(Locale.ROOT)) {
                case "default", "auto", "fastleap", "none" -> DEFAULT;
                case "class", "c" -> CLASS;
                case "ign", "name", "player" -> IGN;
                default -> null;
            };
        }
    }

    /** Every node starts at half a block each way - killer560 (2026-09-21): "by default our nodes should be .5 .5 of
     *  a block" and "For other nodes they should also default to that .5 .5." Only the placement default: a saved
     *  size is kept exactly. */
    public static final double DEFAULT_LENGTH = 0.5;
    public static final double DEFAULT_WIDTH = 0.5;
    public static final double MIN_LENGTH = 0.5;
    public static final double MAX_LENGTH = 64.0;
    public static final double MIN_WIDTH = com.killer560.hub.pathfinding.TrapWalk.MIN_ALIGN_SIZE;
    public static final double MAX_WIDTH = com.killer560.hub.pathfinding.TrapWalk.MAX_ALIGN_SIZE;
    /** Matches {@code Ap3Commands.MAX_WAIT_MS}, which is what the command and the tooltip promise. */
    public static final int MAX_WAIT_MS = 120_000;
    public static final int MAX_LEAP_COUNT = 4;
    /** The most ticks a Blink node charges or releases: Blink Charge's own limit (Hypixel sets a longer shot back). */
    public static final int MAX_BLINK_TICKS = 20;
    /** A node counts as reached while your feet are within this much of its floor (stairs, a small ledge). */
    public static final double BOX_Y_TOLERANCE = 1.5;
    private static final double BOX_EPS = 0.02;

    public Type type = Type.WALK;
    /** Absolute feet position (snapped to the block center unless {@link #precise}). */
    public double x;
    public double y;
    public double z;
    /** Look direction captured when the node was placed (WALK/RUN travel direction, box orientation, LOOK / BOOM
     *  target). */
    public float yaw;
    public float pitch;
    /** Trigger box: extent along the yaw. */
    public double length = DEFAULT_LENGTH;
    /** Trigger box: extent across the yaw. */
    public double width = DEFAULT_WIDTH;
    /** ALIGN / AXIS_ALIGN: the coordinates were kept exactly as recorded ({@code /ap3 add align precise}). */
    public boolean precise;
    /** {@link Type#AXIS_ALIGN}: the world side of the wall you were touching at placement; null when unknown. */
    public Direction wallDir;
    /** Modifier ({@code wait:1000}): milliseconds to hold the chain after this node before the next one; 0 = none. */
    public int waitAfterMs;
    /** Modifier on ANY node ({@code close}, 2026-10-27 - killer560: "ap3 needs a close suffix to only go after a
     *  terminal is closed"): held by the node gate until a terminal screen closes after the node was reached. Saved as
     *  "termClose" ({@code Ap3Store}); the old "close" key of the gate removed on 2026-10-06 stays unread. */
    public boolean closeGate;
    /** Modifier on ANY node ({@code sectiondone:<n>}, 2026-10-27 - killer560: "add a suffix for leap on section end"):
     *  1-4 = held by the node gate until P3 section n is complete this run (leveraura.P3SectionTracker#sectionDone),
     *  wherever he stands; 0 = none. */
    public int sectionDone;
    /** Modifier on ANY node ({@code crystals:<n>}, killer560 2026-11-09): 1 or 2 = held by the node gate until that many Maxor
     *  crystal PHASES are complete this run (each ends on its "2/2 Energy Crystals are now active!" line); 0 = none. Saved as "crystalWait". */
    public int crystalWait;
    /** Modifier on ANY node ({@code phase}, ap3phasewait-1204, killer560: "only work after a phase finishes ... any phase"): held by the
     *  node gate until the NEXT P3 section or Maxor crystal phase finishes after the node was reached. Saved as "phaseWait". */
    public boolean phaseWait;
    /** Modifier on ANY node ({@code crouch:<n>}, ap3-newroutes-1203): hold sneak for n SERVER ticks from the tick the node fires
     *  (1-{@link #MAX_CROUCH_TICKS}); 0 = none. In the air this is the 1.5-tall crouched body, which fits through a gap a
     *  standing body cannot (the i4 -> S1 Breaker window); the pose stays crouched after while standing would not fit. */
    public int crouchTicks;
    public static final int MAX_CROUCH_TICKS = 200;
    /**
     * Modifier on ANY node ({@code ss}): the node fires only once Simon Says is done this run. killer560 (2026-10-18):
     * "For ap3 add a ss trailer that will only trigger that node after ss finishes just like close is after a term
     * finishes but for ss." Entered before then, it waits (the queue's gate) and goes the tick the S1 device's
     * "completed a device!" line arrives ({@code leveraura.P3SectionTracker#ssCompleted}); entered after, it fires at
     * once. A manual left click releases it, as it does every other wait.
     */
    public boolean ssGate;
    /** Modifier on ANY node (killer560, 2026-09-21: "/ap3 add run edge ... should run at the right degree then jump
     *  at the edge"): once this node has done its thing, jump (JUMP) or jump at the edge (EDGE). */
    public JumpMod jumpMod = JumpMod.NONE;
    /** STOPWATCH: an optional name ("s3") - only the node that STARTS the stopwatch matters; the time is reported
     *  under it (killer560, 2026-09-21). Null = unnamed. */
    /**
     * The item a USE node swaps to - the one he was holding when he made the node.
     *
     * <p>killer560 (2026-09-29): "For use make sure it will swap to the proper item as well the item that I
     * was holding when I placed the node." Recorded as the SKYBLOCK id where the item has one, because a
     * hotbar slot moves between runs and a vanilla item id cannot tell a Hyperion from a Valkyrie. Null means
     * "use whatever is in hand", which is what a node made with an empty hand gets.
     */
    public String useItemId;

    public String name;
    /** When this stopwatch node last fired (System.currentTimeMillis), or 0. Always on: a stopwatch that fired
     *  within the last second does not fire again, so walking off and back on (an align) cannot restart the timer. */
    public transient long lastStopwatchFiredMs;

    public enum JumpMod { NONE, JUMP, EDGE }
    /** {@link Type#LEAP}. */
    public LeapMode leapMode = LeapMode.DEFAULT;
    public DungeonClass leapClass;
    public String leapIgn;
    /** {@link Type#LEAP_COUNTER}: how many teammates must leap to you. A legacy type since 2026-10-26: files and the
     *  {@code /ap3 add leapcounter} command turn it into a Stop carrying the {@link #leapCounter} suffix. */
    public int leapCount = 1;
    /**
     * The {@code leapcounter:<n>} suffix (killer560, 2026-10-26: "if i have a leapcounter on a node then it shouldnt be
     * able to fire any node other than align till that counter goes off. also the leapcounter should be a suffix
     * option"): when this node is reached it first waits for n teammates to leap to him, and until they have, no node
     * but an align fires. 0 = none.
     */
    public int leapCounter;
    /**
     * {@link Type#BLINK_CHARGE} / {@link Type#BLINK_RELEASE} (killer560, 2026-10-26: "if i do /ap3 add blinkcharge 3 it
     * should charge 3 packets while frozen then /blinkrelease 3 would release 3. if no number have it go to the max"):
     * ticks to bank, or to fire, 1 to {@link #MAX_BLINK_TICKS}. 0 = the max: a charge banks Blink's Charge Ticks setting,
     * a release fires everything banked.
     */
    public int blinkTicks;
    /**
     * {@link Type#BLINK_CHARGE} with the {@code stop} suffix: the old plain stop (the walk ends, he brakes, then banks
     * standing). Off by default: the charge freezes his momentum instead (killer560, 2026-10-27: "freeze momentum while it
     * is charging so once the blink is done charging it still has all its momentum") - a banked tick sends nothing, so no
     * game time passes for him on the server either, and the client skips his physics tick to match.
     */
    public boolean blinkStop;
    /**
     * {@link Type#CRYSTAL} (killer560, 2026-11-01: "add a crystal node. It should work for getting crystals with spring
     * boots. Itll hold crouch once it hits that node till it has enough height to get the crystal then release crouch"):
     * the Spring Boots height (blocks, as the Spring Boots HUD counts it) to charge before letting go of the crouch.
     * 0 = from the nearest end crystal above the node; with none in sight, the full charge.
     */
    public double crystalHeight;
    public static final double MAX_CRYSTAL_HEIGHT = 61.0;
    /**
     * {@link Type#PATH}: which step of the route this node is - killer560 (2026-09-22): "allow me to do add path one,
     * add path four etc. so that way it knows what number in the path it should be. It should always default such
     * that if I don't label it it goes to the lowest number available". Nodes SHARING a number are one step that has
     * to be done in NO particular order ("select both levers... it just needs to get both"), so a run between two of
     * them can take both at once.
     */
    public int pathIndex = 1;
    /**
     * {@link Type#PATH}: this node opens a route, and this one closes it. killer560 (2026-09-22): "make it so i
     * have to do /ap3 add path start and path end. That way it knows which ones are start and end. If i want to add
     * more I need to delete the end, and replace it. That way it knows which ones I want the line between incase I
     * have multiple in one section."
     * <p>
     * So a section may hold several separate routes, and these are what tell them apart: stepping on any Path node
     * runs the stretch from the {@code start} at or before it to the {@code end} at or after it, and nothing
     * outside that. A chain with neither flag set behaves exactly as it always did - every Path node from the one
     * stepped on to the end of the chain - so nothing he has already built changes.
     */
    public boolean pathStart, pathEnd;
    /**
     * {@link Type#PATH}: the speed the route must be traveling at when it crosses this node, blocks/tick; negative
     * means "any". killer560 asked for "a certain position with a certain velocity or range of velocity".
     */
    public double minSpeed = -1, maxSpeed = -1;
    /** {@link Type#PATH}: an optional heading requirement at the crossing (MC yaw of the travel direction). */
    public boolean hasDir;
    public double dirDeg;
    public double dirTolDeg = 15.0;
    /**
     * {@link Type#PATH}: the route STOPS here and waits for a terminal / menu to be closed before the next leg -
     * killer560: "a way for me to add things like on term close to them so it knows it will have to wait for a term
     * to close and thus lose its speed". The approach is planned to arrive stopped, and the next leg starts from rest.
     */
    public boolean termWait;

    /** Optional per-node ARGB color, or null to use the type / uniform color from the settings. */
    public Integer colour;

    public Ap3Node() {
    }

    public Ap3Node(Type type, double x, double y, double z, float yaw, float pitch) {
        this.type = type;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        // Box: DEFAULT_WIDTH x DEFAULT_LENGTH (0.5 x 0.5) for every type - the field initializers. An align still
        // pulls you in from ALIGN_REACH once it fires, so a small box does not mean it is easy to miss.
    }

    /** The nearest half-block line: a block center ({@code n.5}) - killer560's ".5/.5 on the block" - or, when you
     *  stand closer to it, the seam between two blocks ({@code n.0}) (2026-09-21: "if I am closer to being halfway
     *  between blocks then the node snaps there as well. So it could snap in the middle of 4 blocks, or just 2").
     *  Per axis, so one .0 axis is between 2 blocks and two .0 axes the middle of 4. */
    public static double snapCentre(double v) {
        return Math.round(v * 2.0) / 2.0;
    }

    /** The feet height itself, to a thousandth - no longer floored to the block (killer560, 2026-09-21: "if a node
     *  is placed on carpet it is placed through the carpet and I cannot see it. Have the height not be fixed to a
     *  block"). Carpet, slabs and snow layers keep the node on their top surface. */
    public static double snapY(double y) {
        return com.killer560.hub.pathfinding.TrapWalk.snapY(y);
    }

    // ---- accessors (public fields for the codec; the UI reads through these) -------------------------------

    public Type type() { return type; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public float yaw() { return yaw; }
    public float pitch() { return pitch; }

    /** Decimal places the node file keeps for every coordinate, angle and box size. */
    public static final int SAVED_DECIMALS = 6;

    /** Rounds a value exactly as {@code Ap3Store} writes it. */
    public static double roundSaved(double v) {
        double f = Math.pow(10, SAVED_DECIMALS);
        return Math.round(v * f) / f;
    }

    /**
     * A FLOAT angle (yaw, pitch) as the decimal it was typed or recorded as: the shortest decimal that reads back as this
     * float ({@link Float#toString}), at most {@link #SAVED_DECIMALS} places. Widening the float to double first is what
     * wrote and showed 167.9 as 167.899994 (killer560, 2026-10-26: "it tends to round of digits after editing to be
     * something like 167.899994 instead of .9 flat"). Never wraps; a file that already holds 167.899994 loads as the same
     * float as 167.9 and is shown and saved as 167.9 from then on.
     */
    public static double savedAngle(float v) {
        return !Float.isFinite(v) ? 0.0 : roundSaved(Double.parseDouble(Float.toString(v)));
    }

    /**
     * Rounds this node to exactly what the file will hold, so a node behaves the same the moment it is placed or
     * edited as it will after a reload (killer560, 2026-10-05: "if I place a node then hit it again without
     * reloading it is still that truncated value"). Called wherever a node gets new values.
     */
    public void roundToSaved() {
        x = roundSaved(x);
        y = roundSaved(y);
        z = roundSaved(z);
        yaw = (float) savedAngle(yaw);
        pitch = (float) savedAngle(pitch);
        width = roundSaved(width);
        length = roundSaved(length);
        clearUnusedFields();
    }

    /**
     * Drops what this node's type never reads ({@link Type#usesYaw()} and the rest), so memory holds exactly what
     * {@code Ap3Store} writes: a type without a yaw is saved without one and reloads with 0, and this makes the node
     * read 0 the moment it is placed or edited too, not only after a restart.
     *
     * <p>The trigger box is laid out along {@link #boxYaw()}, so for a non-square box the yaw also decided which way
     * round the box lay. Dropping it to 0 must not turn the box: a box whose yaw snapped to east or west has its
     * width and length swapped instead, which is the same rectangle on the ground with length along Z. (That is also
     * how the route planner already read a Path node's box, X = width, Z = length, whatever its yaw.)
     */
    public void clearUnusedFields() {
        if (!type.usesYaw()) {
            if (yaw != 0f && Math.abs(Math.abs(boxYaw()) - 90f) < 1e-3f) {
                double w = width;
                width = length;
                length = w;
            }
            yaw = 0f;
        }
        if (!type.usesPitch()) {
            pitch = 0f;
        }
        if (!type.usesItem()) {
            useItemId = null;
        }
        if (!type.usesName()) {
            name = null;
        }
        if (!type.usesBlinkTicks()) {
            blinkTicks = 0;
        }
        if (type != Type.BLINK_CHARGE) {
            blinkStop = false;
        }
        if (type != Type.CRYSTAL) {
            crystalHeight = 0;
        }
        // closeGate is the `close` suffix again since 2026-10-27 (killer560: "ap3 needs a close suffix to only go after a
        // terminal is closed"); any node type takes it, so nothing to drop here.
    }
    public double length() { return length; }
    public double width() { return width; }
    public boolean precise() { return precise; }
    public Direction wallDir() { return wallDir; }
    public int waitAfterMs() { return waitAfterMs; }
    public boolean closeGate() { return closeGate; }
    public LeapMode leapMode() { return leapMode; }
    public DungeonClass leapClass() { return leapClass; }
    public String leapIgn() { return leapIgn; }
    public int leapCount() { return leapCount; }
    public Integer colour() { return colour; }

    public void setLength(double v) {
        if (Double.isFinite(v)) {
            length = Math.max(MIN_LENGTH, Math.min(MAX_LENGTH, v));
        }
    }

    public void setWidth(double v) {
        if (Double.isFinite(v)) {
            width = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, v));
        }
    }

    public void setWaitAfterMs(int ms) {
        waitAfterMs = Math.max(0, Math.min(MAX_WAIT_MS, ms));
    }

    public void setLeapCount(int n) {
        leapCount = Math.max(1, Math.min(MAX_LEAP_COUNT, n));
    }

    /** This node leaves a held walk running ({@link Type#keepsHold}); a momentum-keeping Blink Charge does too. */
    public boolean keepsHoldNow() {
        return type.keepsHold() || (type == Type.BLINK_CHARGE && !blinkStop) || skippedForBlinkOff();
    }

    /** A Blink node while Blink is off (or not in this build) is invisible to AP3: nothing queues, stops or waits (killer560, 2026-11-09). */
    public boolean skippedForBlinkOff() {
        return (type == Type.BLINK_CHARGE || type == Type.BLINK_RELEASE)
                && (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED
                || !com.killer560.hub.blink.BlinkConfig.getInstance().isEnabled());
    }

    /** {@link Type#ownsMovement}, for this node ({@link #keepsHoldNow}). */
    public boolean ownsMovementNow() {
        return !keepsHoldNow() && !type.isMover();
    }

    /** A Crystal node's height, 0 (from the crystal) to {@link #MAX_CRYSTAL_HEIGHT}. */
    public void setCrystalHeight(double h) {
        crystalHeight = Double.isFinite(h) ? Math.max(0, Math.min(MAX_CRYSTAL_HEIGHT, h)) : 0;
    }

    /** A Blink node's tick count, 0 (the max) to {@link #MAX_BLINK_TICKS}. */
    public void setBlinkTicks(int n) {
        blinkTicks = Math.max(0, Math.min(MAX_BLINK_TICKS, n));
    }

    /** The {@code leapcounter:} suffix, 0 (none) to {@link #MAX_LEAP_COUNT}. */
    public void setLeapCounter(int n) {
        leapCounter = Math.max(0, Math.min(MAX_LEAP_COUNT, n));
    }

    public Vec3 pos() {
        return new Vec3(x, y, z);
    }

    /** Horizontal unit direction the node's yaw points in - Minecraft's {@code (-sin yaw, 0, cos yaw)}. */
    public Vec3 dir() {
        double r = Math.toRadians(yaw);
        return new Vec3(-Math.sin(r), 0.0, Math.cos(r));
    }

    /** Horizontal unit vector to the node's LEFT ({@code (cos yaw, 0, sin yaw)}) - the lateral axis. */
    public Vec3 left() {
        double r = Math.toRadians(yaw);
        return new Vec3(Math.cos(r), 0.0, Math.sin(r));
    }

    /**
     * The yaw the TRIGGER BOX is laid out along: the nearest cardinal of the placement yaw, for EVERY type, so the
     * box is always square to the block grid. killer560 (2026-09-21) for aligns: the box "rotates ... if I'm not
     * centered"; then for the rest: "for something like walk if i place it at an angle still have the node squared
     * to a block face like the align does, but have that arrow facing away." Only the box snaps - {@link #yaw},
     * {@link #dir()} and {@link #left()} (the walk's travel direction, the arrow, a LOOK / BOOM target) keep the real
     * angle untouched. Old nodes need no migration: the snap is applied when the yaw is read. Width stays across
     * and length along the snapped direction, so a {@code w1 l3} walk placed facing roughly east is 3 long east-west.
     */
    public float boxYaw() {
        return Math.round(Mth.wrapDegrees(yaw) / 90f) * 90f;
    }

    /** {@link #dir()} for the trigger box - see {@link #boxYaw()}. */
    public Vec3 boxDir() {
        double r = Math.toRadians(boxYaw());
        return new Vec3(-Math.sin(r), 0.0, Math.cos(r));
    }

    /** {@link #left()} for the trigger box - see {@link #boxYaw()}. */
    public Vec3 boxLeft() {
        double r = Math.toRadians(boxYaw());
        return new Vec3(Math.cos(r), 0.0, Math.sin(r));
    }

    /** Signed lateral offset of {@code p} from the trigger box's center line (positive = to the box's left). */
    public double lateralOffset(Vec3 p) {
        Vec3 l = boxLeft();
        return (p.x - x) * l.x + (p.z - z) * l.z;
    }

    /** Signed distance of {@code p} along the trigger box's direction from its center (positive = ahead). */
    public double alongOffset(Vec3 p) {
        Vec3 d = boxDir();
        return (p.x - x) * d.x + (p.z - z) * d.z;
    }

    /** True while the box is still the 0.5x0.5 every node is placed with - only decides whether chat / labels print
     *  the size; every box is drawn and tested at its exact size. */
    public boolean hasDefaultBox() {
        return width == DEFAULT_WIDTH && length == DEFAULT_LENGTH;
    }

    /** The trigger box's four floor corners at {@code y}, in world space, in ring order (a, b, c, d). */
    public Vec3[] triggerCorners(double y) {
        Vec3 d = boxDir();
        Vec3 l = boxLeft();
        double hl = length / 2.0;
        double hw = width / 2.0;
        return new Vec3[]{
                new Vec3(x + d.x * hl + l.x * hw, y, z + d.z * hl + l.z * hw),
                new Vec3(x + d.x * hl - l.x * hw, y, z + d.z * hl - l.z * hw),
                new Vec3(x - d.x * hl - l.x * hw, y, z - d.z * hl - l.z * hw),
                new Vec3(x - d.x * hl + l.x * hw, y, z - d.z * hl + l.z * hw)
        };
    }

    /** The trigger box as a world AABB of the given height - exact, since every box is square to the grid
     *  ({@link #boxYaw()}); the same corners {@link #contains} tests against. */
    public AABB triggerBox(double height) {
        Vec3[] c = triggerCorners(y);
        double minX = c[0].x, maxX = c[0].x, minZ = c[0].z, maxZ = c[0].z;
        for (int i = 1; i < c.length; i++) {
            minX = Math.min(minX, c[i].x);
            maxX = Math.max(maxX, c[i].x);
            minZ = Math.min(minZ, c[i].z);
            maxZ = Math.max(maxZ, c[i].z);
        }
        return new AABB(minX, y, minZ, maxX, y + Math.max(0.1, height), maxZ);
    }

    /** Whether feet position {@code p} is inside this node's trigger box. */
    public boolean contains(Vec3 p) {
        if (Math.abs(p.y - y) > BOX_Y_TOLERANCE) {
            return false;
        }
        return Math.abs(alongOffset(p)) <= length / 2.0 + BOX_EPS && Math.abs(lateralOffset(p)) <= width / 2.0 + BOX_EPS;
    }

    /**
     * How far from the box's center {@code p} is, as a fraction of the box: 0 at the center, 1 on its edge (the larger
     * of the two axes, each over its half-extent), so boxes of different sizes compare fairly. Used to pick the RUN /
     * WALK he is "more in the center of" when two overlap (killer560, 2026-10-18).
     */
    public double edgeFraction(Vec3 p) {
        double a = Math.abs(alongOffset(p)) / Math.max(1e-6, length / 2.0);
        double l = Math.abs(lateralOffset(p)) / Math.max(1e-6, width / 2.0);
        return Math.max(a, l);
    }

    /** Horizontal distance from {@code p} to the node center. */
    public double horizontalDistance(Vec3 p) {
        double dx = p.x - x;
        double dz = p.z - z;
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Unit world vector of the AXIS_ALIGN wall side, or null when none was recorded. */
    public Vec3 wallVector() {
        return wallDir == null ? null : new Vec3(wallDir.getStepX(), 0.0, wallDir.getStepZ());
    }

    /** The nearest horizontal world direction to the node's yaw ("front"), for migrating old FRONT/LEFT/RIGHT walls. */
    public static Direction nearestHorizontal(float yaw) {
        return Direction.fromYRot(Mth.wrapDegrees(yaw));
    }

    /** One-line description for {@code /ap3 list} and the settings tab (no index - the caller prefixes the
     *  1-based number so every place agrees on it). */
    public String describe() {
        StringBuilder sb = new StringBuilder(type.label());
        switch (type) {
            case ALIGN -> sb.append(precise ? " [precise]" : " [center]");
            case AXIS_ALIGN -> sb.append(" [wall ").append(wallDir == null ? "?" : wallDir.getName())
                    .append(precise ? ", precise]" : "]");
            case WALK, RUN -> sb.append(String.format(Locale.US, " [@ %.0f deg]", yaw));
            case LEAP -> sb.append(" [").append(leapDescription()).append(']');
            case LEAP_COUNTER -> sb.append(" [").append(leapCount).append(leapCount == 1 ? " leap]" : " leaps]");
            case LOOK, BOOM, BLOCK -> sb.append(String.format(Locale.US, " [%.1f / %.1f]", yaw, pitch));
            case USE -> sb.append(String.format(Locale.US, " [%s @ %.1f / %.1f]",
                    useItemId == null || useItemId.isBlank() ? "held item" : useItemId, yaw, pitch));
            case STOPWATCH -> {
                if (name != null) {
                    sb.append(" [").append(name).append(']');
                }
            }
            case PATH -> {
                sb.append(' ').append(pathIndex);
                if (pathStart) {
                    sb.append(" start");
                }
                if (pathEnd) {
                    sb.append(" end");
                }
                sb.append(precise ? " [exact" : " [box");
                if (minSpeed >= 0 || maxSpeed >= 0) {
                    sb.append(String.format(Locale.US, ", speed %s-%s",
                            minSpeed < 0 ? "any" : fmt(minSpeed), maxSpeed < 0 ? "any" : fmt(maxSpeed)));
                }
                if (hasDir) {
                    sb.append(String.format(Locale.US, ", heading %.0f+-%.0f", dirDeg, dirTolDeg));
                }
                if (termWait) {
                    sb.append(", waits for a term");
                }
                sb.append(']');
            }
            case NO_GO -> sb.append(" [the route may not enter]");
            case TERM_AURA -> sb.append(" [opens a term in range]");
            case BLINK_CHARGE -> sb.append(" [").append(blinkTicks > 0 ? blinkTicks + (blinkTicks == 1 ? " tick" : " ticks")
                    : "max").append(blinkStop ? ", stop" : ", momentum kept").append(']');
            case BLINK_RELEASE -> sb.append(" [").append(blinkTicks > 0 ? blinkTicks + (blinkTicks == 1 ? " tick" : " ticks")
                    : "all").append(']');
            case CRYSTAL -> sb.append(crystalHeight > 0 ? " [charges " + fmt(crystalHeight) + " blocks]"
                    : " [charges to the crystal above]");
            default -> {
            }
        }
        if (!hasDefaultBox()) {
            sb.append(String.format(Locale.US, " box %sx%s", fmt(width), fmt(length)));
        }
        if (waitAfterMs > 0) {
            sb.append(" wait:").append(waitAfterMs);
        }
        if (jumpMod != JumpMod.NONE) {
            sb.append(jumpMod == JumpMod.EDGE ? " edge" : " jump");
        }
        if (ssGate) {
            sb.append(" ss");
        }
        if (closeGate) {
            sb.append(" close");
        }
        if (sectionDone > 0) {
            sb.append(" sectiondone:").append(sectionDone);
        }
        if (crystalWait > 0) {
            sb.append(" crystals:").append(crystalWait);
        }
        if (phaseWait) {
            sb.append(" phase");
        }
        if (crouchTicks > 0) {
            sb.append(" crouch:").append(crouchTicks);
        }
        if (leapCounter > 0) {
            sb.append(" leapcounter:").append(leapCounter);
        }
        sb.append(String.format(Locale.US, " @ %.2f, %.1f, %.2f", x, y, z));
        return sb.toString();
    }

    public String leapDescription() {
        return switch (leapMode) {
            case CLASS -> leapClass == null ? "class ?" : leapClass.displayName();
            case IGN -> leapIgn == null || leapIgn.isBlank() ? "ign ?" : leapIgn;
            default -> "Fast Leap target";
        };
    }

    /** "3" for a whole number, "2.5" otherwise. */
    static String fmt(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.US, "%.1f", v);
    }

    /** A copy of EVERY field (unlike {@link #copy()}, which predates the use item and the Path fields and is
     *  kept as it is for its callers) - what {@code Ap3History} snapshots before an edit and puts back on undo. */
    public Ap3Node snapshot() {
        Ap3Node n = new Ap3Node();
        n.copyFrom(this);
        return n;
    }

    /** Overwrites every field with {@code o}'s, keeping this object's identity (the chain and the executor hold
     *  the live node, so undo / redo restore a node in place rather than swapping it for a new one). */
    public void copyFrom(Ap3Node o) {
        type = o.type;
        x = o.x;
        y = o.y;
        z = o.z;
        yaw = o.yaw;
        pitch = o.pitch;
        length = o.length;
        width = o.width;
        precise = o.precise;
        wallDir = o.wallDir;
        waitAfterMs = o.waitAfterMs;
        closeGate = o.closeGate;
        ssGate = o.ssGate;
        jumpMod = o.jumpMod;
        useItemId = o.useItemId;
        name = o.name;
        leapMode = o.leapMode;
        leapClass = o.leapClass;
        leapIgn = o.leapIgn;
        leapCount = o.leapCount;
        leapCounter = o.leapCounter;
        sectionDone = o.sectionDone;
        crystalWait = o.crystalWait;
        phaseWait = o.phaseWait;
        crouchTicks = o.crouchTicks;
        blinkTicks = o.blinkTicks;
        blinkStop = o.blinkStop;
        crystalHeight = o.crystalHeight;
        pathIndex = o.pathIndex;
        pathStart = o.pathStart;
        pathEnd = o.pathEnd;
        minSpeed = o.minSpeed;
        maxSpeed = o.maxSpeed;
        hasDir = o.hasDir;
        dirDeg = o.dirDeg;
        dirTolDeg = o.dirTolDeg;
        termWait = o.termWait;
        colour = o.colour;
    }

    /** True when every field matches {@code o}'s - an edit that changed nothing records no undo step. */
    public boolean sameData(Ap3Node o) {
        return o != null && type == o.type && x == o.x && y == o.y && z == o.z && yaw == o.yaw && pitch == o.pitch
                && length == o.length && width == o.width && precise == o.precise && wallDir == o.wallDir
                && waitAfterMs == o.waitAfterMs && closeGate == o.closeGate && ssGate == o.ssGate && jumpMod == o.jumpMod
                && java.util.Objects.equals(useItemId, o.useItemId) && java.util.Objects.equals(name, o.name)
                && leapMode == o.leapMode && leapClass == o.leapClass && java.util.Objects.equals(leapIgn, o.leapIgn)
                && leapCount == o.leapCount && leapCounter == o.leapCounter && sectionDone == o.sectionDone && crystalWait == o.crystalWait && phaseWait == o.phaseWait && crouchTicks == o.crouchTicks && blinkTicks == o.blinkTicks && blinkStop == o.blinkStop && crystalHeight == o.crystalHeight && pathIndex == o.pathIndex && pathStart == o.pathStart
                && pathEnd == o.pathEnd && minSpeed == o.minSpeed && maxSpeed == o.maxSpeed && hasDir == o.hasDir
                && dirDeg == o.dirDeg && dirTolDeg == o.dirTolDeg && termWait == o.termWait
                && java.util.Objects.equals(colour, o.colour);
    }

    public Ap3Node copy() {
        Ap3Node n = new Ap3Node(type, x, y, z, yaw, pitch);
        n.length = length;
        n.width = width;
        n.precise = precise;
        n.wallDir = wallDir;
        n.waitAfterMs = waitAfterMs;
        n.closeGate = closeGate;
        n.ssGate = ssGate;
        n.jumpMod = jumpMod;
        n.name = name;
        n.leapMode = leapMode;
        n.leapClass = leapClass;
        n.leapIgn = leapIgn;
        n.leapCount = leapCount;
        n.leapCounter = leapCounter;
        n.sectionDone = sectionDone;
        n.crystalWait = crystalWait;
        n.phaseWait = phaseWait;
        n.crouchTicks = crouchTicks;
        n.blinkTicks = blinkTicks;
        n.blinkStop = blinkStop;
        n.crystalHeight = crystalHeight;
        n.colour = colour;
        return n;
    }
}
