package com.killer560.hub.autoroutes;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One node of an Auto Route (the reference {@code RouteRing} + its {@code RingAction}, flattened into a single class so it
 * round-trips through the hand-editable routes file without a polymorphic type registry). Cheat build only.
 * <p>
 * Everything spatial is <b>room-relative</b> ({@link RouteCoords}) so a route recorded in one run works when the
 * same room shows up rotated in another. {@link #pathIndex} anchors the node to the recorded movement
 * ({@link RoutePath}): playback performs the node once the path seek reaches that sample, and a route with no
 * recorded path falls back to the "stand in the ring" trigger.
 */
public final class RouteNode {

    /**
     * Node kinds. {@link #START} and {@link #AWAIT} are LEGACY ONLY: nothing creates them (start and await are
     * modifiers on any node); they stay so {@link RouteStore} can fold an old routes file's markers on load.
     */
    public enum Type {
        START, WALK, ETHERWARP, USE_ITEM, DUNGEON_BREAKER, BOOM, AWAIT, ROTATE, UNSNEAK, COMMAND,
        /** Path nodes pair up in number order: the first warps along its saved {@link #pathHops} to the second.
         *  See {@link RoutePathPlanner}. */
        PATH,
        /** Attacks aimed where he looked when placing it, with the Crypt Weapon setting, until one crypt undead or
         *  prince of HIS dies (or {@code await:N} of them). */
        CRYPT,
        /** Like {@link #CRYPT} but for secret bats: Bat Weapon setting, straight down. */
        BAT,
        /** {@link #jumpCount} presses of the jump key, one tick each, each from the ground. */
        JUMP,
        /** AP3's ALIGN: the trigger is a {@link #alignWidth} x {@link #alignLength} box; firing aligns him on the
         *  node's point (the block center). */
        ALIGN;

        public static Type parse(String s) {
            if (s == null) {
                return null;
            }
            String key = s.trim().toLowerCase(Locale.ROOT).replace('-', '_');
            return switch (key) {
                case "start" -> START;
                case "walk", "w" -> WALK;
                case "ew", "etherwarp", "ether", "warp" -> ETHERWARP;
                case "use", "use_item", "useitem", "item" -> USE_ITEM;
                case "breaker", "db", "dungeonbreaker", "dungeon_breaker" -> DUNGEON_BREAKER;
                case "boom", "superboom", "tnt" -> BOOM;
                case "await", "wait" -> AWAIT;
                case "rotate", "rot", "look" -> ROTATE;
                case "unsneak", "unshift" -> UNSNEAK;
                case "command", "cmd" -> COMMAND;
                case "path" -> PATH;
                case "crypt" -> CRYPT;
                case "bat" -> BAT;
                case "jump" -> JUMP;
                case "align" -> ALIGN;
                default -> null;
            };
        }

        /** Short label for chat / the settings tab. */
        public String label() {
            return switch (this) {
                case START -> "Start";
                case WALK -> "Walk";
                case ETHERWARP -> "Etherwarp";
                case USE_ITEM -> "Use Item";
                case DUNGEON_BREAKER -> "Dungeon Breaker";
                case BOOM -> "Superboom";
                case AWAIT -> "Await";
                case ROTATE -> "Rotate";
                case UNSNEAK -> "Unsneak";
                case COMMAND -> "Command";
                case PATH -> "Path";
                case CRYPT -> "Crypt";
                case BAT -> "Bat";
                case JUMP -> "Jump";
                case ALIGN -> "Align";
            };
        }
    }

    /** What an {@link Type#AWAIT} node waits for. */
    public enum AwaitCondition {
        /** {@link #awaitAmount} secrets HE got since the wait began - his clicks on chests/levers/skulls, his item pickups, secret bats appearing near him ({@link AwaitEvents}). */
        SECRET,
        /** {@link #awaitAmount} milliseconds. */
        DELAY
    }

    public static final double DEFAULT_RADIUS = 1.0;

    public Type type = Type.WALK;
    /** Room-relative feet position. */
    public double x;
    public double y;
    public double z;
    /** Room-relative look direction captured when the node was added (see {@link RouteCoords#toRealYaw}). */
    public float yaw;
    public float pitch;
    /** Index into the route's {@link RoutePath} this node is anchored to; 0 for a route with no path. */
    public int pathIndex;
    /** Ring diameter in blocks (the {@code radius} is really a diameter - kept for parity). */
    public double radius = DEFAULT_RADIUS;
    /** Optional per-node ARGB color, or null to use the type / uniform color from the settings. */
    public Integer colour;

    /** The route's start node (at most one; {@link RouteRecorder#addNode} moves the flag). */
    public boolean start;
    /** This node waits for {@link #awaitCondition} / {@link #awaitAmount} BEFORE it fires. */
    public boolean awaitEnabled;

    /** {@link Type#DUNGEON_BREAKER}: room-relative blocks this node breaks, in order. */
    public final List<BlockPos> breakerBlocks = new ArrayList<>();
    /** {@link Type#USE_ITEM}: {@link ItemIdentity} of the item to use. */
    public String item;
    /** {@link Type#AWAIT}. */
    public AwaitCondition awaitCondition = AwaitCondition.SECRET;
    public int awaitAmount = 1;
    /** Fewest and most jumps a {@link Type#JUMP} node takes ({@code /ar add jump <n>}). */
    public static final int MIN_JUMPS = 1;
    public static final int MAX_JUMPS = 20;
    /** {@link Type#JUMP}: how many times it jumps. A node saved before the count existed loads as 1. */
    public int jumpCount = 1;

    /** {@code n} as a jump count, or -1 when it is not one ({@value #MIN_JUMPS}..{@value #MAX_JUMPS}). */
    public static int parseJumps(String s) {
        if (s == null || !s.trim().matches("\\d{1,2}")) {
            return -1;
        }
        int n = Integer.parseInt(s.trim());
        return n >= MIN_JUMPS && n <= MAX_JUMPS ? n : -1;
    }

    /** Smallest and largest side of an {@link Type#ALIGN} box, in blocks (AP3's nodes use the same limits). */
    public static final double MIN_ALIGN_SIZE = com.killer560.hub.pathfinding.TrapWalk.MIN_ALIGN_SIZE;
    public static final double MAX_ALIGN_SIZE = com.killer560.hub.pathfinding.TrapWalk.MAX_ALIGN_SIZE;
    public static final double DEFAULT_ALIGN_SIZE = 1.0;
    /** {@link Type#ALIGN}: the trigger box, width along the room's x and length along its z (room-relative, so a turned
     *  room turns the box with it). Every other type keeps its {@link #radius} ring and ignores these. */
    public double alignWidth = DEFAULT_ALIGN_SIZE;
    public double alignLength = DEFAULT_ALIGN_SIZE;
    /** Any other type in a TRAP room: its trigger is the align box instead of the ring. Saved as "box". */
    public boolean trapBox;

    /** True when the trigger is a W x L box (an align, or a trap room's boxed node) rather than the ring. */
    public boolean hasBox() {
        return type == Type.ALIGN || trapBox;
    }

    public static double clampAlignSize(double v) {
        return Double.isNaN(v) ? DEFAULT_ALIGN_SIZE : Math.max(MIN_ALIGN_SIZE, Math.min(MAX_ALIGN_SIZE, v));
    }

    private static final java.util.regex.Pattern SIZE = java.util.regex.Pattern.compile("\\d{1,3}(?:\\.\\d{1,3})?|\\.\\d{1,3}");

    /**
     * One word of {@code /ar add align ...}, in AP3's spellings ({@code Ap3Commands.parseSpec}): {@code w2} / {@code l2},
     * {@code width:2} / {@code length:2} / {@code len:2}, or {@code 2x3}, any case. Writes {@code box[0]} (width) and/or
     * {@code box[1]} (length). @return 1 when it was a box word, 0 when it is not one (a modifier such as start), -1 when
     * it is a box word whose size is outside {@value #MIN_ALIGN_SIZE}..{@value #MAX_ALIGN_SIZE}.
     */
    public static int parseAlignToken(String raw, double[] box) {
        String t = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        String w = null;
        String l = null;
        if (t.startsWith("width:") || t.startsWith("width=")) {
            w = t.substring(6);
        } else if (t.startsWith("length:") || t.startsWith("length=")) {
            l = t.substring(7);
        } else if (t.startsWith("len:")) {
            l = t.substring(4);
        } else if (t.length() > 1 && t.charAt(0) == 'w' && SIZE.matcher(t.substring(1)).matches()) {
            w = t.substring(1);
        } else if (t.length() > 1 && t.charAt(0) == 'l' && SIZE.matcher(t.substring(1)).matches()) {
            l = t.substring(1);
        } else if (t.indexOf('x') > 0) {
            String[] wl = t.split("x", 2);
            if (SIZE.matcher(wl[0]).matches() && SIZE.matcher(wl[1]).matches()) {
                w = wl[0];
                l = wl[1];
            }
        }
        if (w == null && l == null) {
            return 0;
        }
        if ((w != null && !SIZE.matcher(w).matches()) || (l != null && !SIZE.matcher(l).matches())) {
            return -1;
        }
        double wv = w == null ? box[0] : Double.parseDouble(w);
        double lv = l == null ? box[1] : Double.parseDouble(l);
        if (wv < MIN_ALIGN_SIZE || wv > MAX_ALIGN_SIZE || lv < MIN_ALIGN_SIZE || lv > MAX_ALIGN_SIZE) {
            return -1;
        }
        box[0] = wv;
        box[1] = lv;
        return 1;
    }

    /** Half the trigger box along REAL x in a room turned {@code rotation} degrees: a quarter turn swaps the two sides. */
    public double halfRealX(int rotation) {
        if (!hasBox()) {
            return Math.max(0.1, radius) / 2.0;
        }
        return Math.max(0.05, (quarterTurned(rotation) ? alignLength : alignWidth) / 2.0);
    }

    /** Half the trigger box along REAL z (see {@link #halfRealX}). */
    public double halfRealZ(int rotation) {
        if (!hasBox()) {
            return Math.max(0.1, radius) / 2.0;
        }
        return Math.max(0.05, (quarterTurned(rotation) ? alignWidth : alignLength) / 2.0);
    }

    private static boolean quarterTurned(int rotation) {
        int r = ((rotation % 360) + 360) % 360;
        return r == 90 || r == 270;
    }

    /** {@link Type#COMMAND}: full command line, with or without the leading slash. */
    public String command;
    /** {@link Type#ETHERWARP} / teleporting {@link Type#USE_ITEM}: where the recording landed (room-relative),
     *  used as the "the teleport really happened" confirmation. {@link #hasLanding} says whether it was captured. */
    public double landingX;
    public double landingY;
    public double landingZ;
    public boolean hasLanding;
    /** {@link Type#ETHERWARP}: the room-relative eye the line to the landing block was CLEAR from at placement; a
     *  block on that line at playback makes the warp wait. Unused when {@link #hasPlaceEye} is false. */
    public double placeEyeX;
    public double placeEyeY;
    public double placeEyeZ;
    public boolean hasPlaceEye;

    /**
     * {@link Type#PATH}, on the FIRST node of a pair: the saved etherwarps to the next path node. {@link #planFromX}..
     * and {@link #planToX}.. are where the pair stood when planned; if either moved, the hops are planned again.
     */
    public final List<PathHop> pathHops = new ArrayList<>();
    /** {@link Type#PATH}: which pair it belongs to (0 = not assigned yet; {@link Route} gives one) and whether it is the
     *  pair's END. Saved, so deleting one path node leaves every other pair as it was. */
    public int pairId;
    public boolean pathEnd;
    public double planFromX;
    public double planFromY;
    public double planFromZ;
    public double planToX;
    public double planToY;
    public double planToZ;
    /** {@link RoutePathPlanner#breakerStamp} when the pair was planned: when the route's breaker blocks before the pair
     *  change, the saved plan predates them (it is NOT re-planned on its own - /ar replan; chat says so). */
    public int planBreakers;

    /**
     * One saved warp of a path: stand at {@code (ox, oy, oz)}, look along {@code yaw}/{@code pitch} (relative, as a
     * node's look is) and land on block {@code target}, feet at {@code (lx, ly, lz)}. All room-relative.
     */
    public record PathHop(double ox, double oy, double oz, float yaw, float pitch, BlockPos target,
                          double lx, double ly, double lz) {
    }

    /**
     * {@link Type#PATH} in a trap room, on the FIRST node of a pair: the saved AP3 walk to the second node, one step
     * per tick. Planned from {@link #walkFromX}.. at {@link #walkFromVX}.. with the nodes at {@link #walkSrcX}.. and
     * {@link #walkToX}..: a moved node makes it stale, and a start too far from walkFrom plans afresh.
     */
    public final List<WalkStep> walkSteps = new ArrayList<>();
    public double walkFromX;
    public double walkFromY;
    public double walkFromZ;
    public double walkFromVX;
    public double walkFromVY;
    public double walkFromVZ;
    public boolean walkFromGround;
    /** The movement speed attribute the walk was planned at (0: not known, a walk saved before it was kept). */
    public double walkSpeed;
    public double walkSrcX;
    public double walkSrcY;
    public double walkSrcZ;
    public double walkToX;
    public double walkToY;
    public double walkToZ;

    /** One tick of a saved trap walk: {@code fw}/{@code st} in -1..1, room-relative {@code yaw}. */
    public record WalkStep(int fw, int st, boolean sneak, float yaw, boolean jump, boolean sprint) {
    }

    public RouteNode() {
    }

    public RouteNode(Type type, double x, double y, double z, float yaw, float pitch, int pathIndex) {
        this.type = type;
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.pathIndex = pathIndex;
    }

    // ---- accessors (the fields are public for the codec; the UI reads through these) ----

    public Type type() { return type; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public float yaw() { return yaw; }
    public float pitch() { return pitch; }
    public int pathIndex() { return pathIndex; }
    public double radius() { return radius; }
    /** Per-node ARGB color override, or null. */
    public Integer colour() { return colour; }
    public List<BlockPos> breakerBlocks() { return breakerBlocks; }
    public String item() { return item; }
    public AwaitCondition awaitCondition() { return awaitCondition; }
    public int awaitAmount() { return awaitAmount; }
    public String command() { return command; }

    public Vec3 relativePos() {
        return new Vec3(x, y, z);
    }

    public void setPlaceEye(Vec3 relative) {
        placeEyeX = relative.x;
        placeEyeY = relative.y;
        placeEyeZ = relative.z;
        hasPlaceEye = true;
    }

    public void setLanding(Vec3 relative) {
        landingX = relative.x;
        landingY = relative.y;
        landingZ = relative.z;
        hasLanding = true;
    }

    /** The reference {@code RouteRing.boundingBox}: a flat ring-shaped box around the node's REAL position. An {@link Type#ALIGN}
     *  node's box is its width x length instead, turned with the room ({@code rotation}, the frame's). */
    public AABB boundingBox(Vec3 real, double height, int rotation) {
        double hx = halfRealX(rotation);
        double hz = halfRealZ(rotation);
        return new AABB(real.x - hx, real.y, real.z - hz, real.x + hx, real.y + Math.max(0.1, height), real.z + hz);
    }

    /** {@link #boundingBox(Vec3, double, int)} in {@code frame}'s room (rotation 0 with no frame). */
    public AABB boundingBox(RouteCoords.Frame frame, Vec3 real, double height) {
        return boundingBox(real, height, frame == null ? 0 : frame.rotation());
    }

    /** True when {@code playerBox} (the player's own bounding box) overlaps this node's ring. */
    public boolean contains(RouteCoords.Frame frame, Vec3 real, double height, AABB playerBox) {
        return boundingBox(frame, real, height).intersects(playerBox);
    }

    /** {@link #contains} with no Vec3, array or AABB (same arithmetic): the idle arm test runs it per node per tick. */
    public boolean containsIn(RouteCoords.Frame frame, double height, AABB p) {
        double rx = RouteCoords.realX(frame, x, z);
        double ry = RouteCoords.realY(y);
        double rz = RouteCoords.realZ(frame, x, z);
        double hx = halfRealX(frame.rotation());
        double hz = halfRealZ(frame.rotation());
        double x1 = rx - hx;
        double x2 = rx + hx;
        double y2 = ry + Math.max(0.1, height);
        double z1 = rz - hz;
        double z2 = rz + hz;
        double minX = Math.min(x1, x2);
        double minY = Math.min(ry, y2);
        double minZ = Math.min(z1, z2);
        double maxX = Math.max(x1, x2);
        double maxY = Math.max(ry, y2);
        double maxZ = Math.max(z1, z2);
        return minX < p.maxX && maxX > p.minX && minY < p.maxY && maxY > p.minY && minZ < p.maxZ && maxZ > p.minZ;
    }

    /** The center of the whole block {@code v} is in. Snapped in WORLD space, then made room-relative (a quarter turn
     *  about an integer clay corner maps block centers onto block centers). */
    public static double snapBlockCentre(double v) {
        return Math.floor(v) + 0.5;
    }

    /** The feet height to a thousandth, not floored to the block: a node on carpet, a slab or snow keeps the top surface. */
    public static double snapY(double y) {
        return com.killer560.hub.pathfinding.TrapWalk.snapY(y);
    }

    /**
     * True when {@code other} is on the same block, so the two fire together as one stack ({@link Route#stackOf}).
     * Compared in ROOM-RELATIVE coordinates, so the answer is the same in every rotation.
     */
    public boolean sameTile(RouteNode other) {
        return other != null && Math.floor(x) == Math.floor(other.x) && Math.floor(z) == Math.floor(other.z)
                && Math.floor(y + 0.001) == Math.floor(other.y + 0.001);
    }

    /** {@link #stackRank} of the first types that move him off the tile (etherwarp and path). */
    public static final int MOVER_RANK = 9;

    /**
     * Where this node fires within a stack on one tile: things that need you standing still and aimed first, the
     * things that move you last. The legacy {@link Type#AWAIT} / {@link Type#START} go first.
     */
    public int stackRank() {
        return switch (type) {
            case AWAIT, START -> 0;
            // An align puts him on the point everything else on the tile acts from.
            case ALIGN -> 1;
            case DUNGEON_BREAKER -> 2;
            case BOOM -> 3;
            // After the superboom that opens the crypt.
            case CRYPT, BAT -> 4;
            case USE_ITEM -> 5;
            case COMMAND -> 6;
            case ROTATE -> 7;
            case UNSNEAK -> 8;
            // A path fires in the etherwarp slot.
            case ETHERWARP, PATH -> MOVER_RANK;
            // Ahead of the walk so a jump-and-sprint stack leaves the ground first.
            case JUMP -> 10;
            case WALK -> 11;
        };
    }

    /** Discrete actions wait for confirmation during playback; markers just get passed through. */
    public boolean isDiscreteAction() {
        return switch (type) {
            case START, WALK -> false;
            default -> true;
        };
    }

    /** One-line description for {@code /ar list} and the settings tab. */
    public String describe() {
        StringBuilder sb = new StringBuilder(type.label());
        switch (type) {
            case USE_ITEM -> sb.append(" [").append(item == null ? "empty hand - clicks the block" : item).append(']');
            case DUNGEON_BREAKER -> sb.append(" [").append(breakerBlocks.size()).append(" block(s)]");
            case COMMAND -> sb.append(" [").append(command == null ? "" : command).append(']');
            case JUMP -> sb.append(" [").append(jumpCount).append(jumpCount == 1 ? " jump]" : " jumps]");
            case ALIGN -> sb.append(" [W").append(fmtSize(alignWidth)).append(" L").append(fmtSize(alignLength)).append(']');
            default -> {
            }
        }
        if (trapBox && type != Type.ALIGN) {
            sb.append(" [box W").append(fmtSize(alignWidth)).append(" L").append(fmtSize(alignLength)).append(']');
        }
        if (type == Type.PATH && !pathHops.isEmpty()) {
            sb.append(" [").append(pathHops.size()).append(" warp(s) saved]");
        }
        sb.append(modifierTag());
        sb.append(String.format(Locale.US, " @ %.1f, %.1f, %.1f", x, y, z));
        return sb.toString();
    }

    /** An align box side as typed: "2", "2.5". */
    public static String fmtSize(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.format(Locale.US, "%.2f", v).replaceAll("0+$", "");
    }

    /** " [start]" / " [await ...]" / " [start, await ...]" - the {@code start} / {@code awaitEnabled} modifiers
     *  (see their fields above), shared by {@link #describe()} and the world label so both read the same tags. */
    public String modifierTag() {
        if (!start && !awaitEnabled) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" [");
        if (start) {
            sb.append("start");
        }
        if (awaitEnabled) {
            if (start) {
                sb.append(", ");
            }
            sb.append("await ").append(awaitCondition.name().toLowerCase(Locale.ROOT)).append(' ')
                    .append(awaitAmount).append(awaitCondition == AwaitCondition.DELAY ? "ms" : "");
        }
        sb.append(']');
        return sb.toString();
    }

    /** Decimal places every saved coordinate, angle and landing keeps in the routes file - AP3's figure. */
    public static final int SAVED_DECIMALS = 6;

    /** {@code v} as the routes file will hold it. */
    public static double roundSaved(double v) {
        double f = Math.pow(10, SAVED_DECIMALS);
        return Math.round(v * f) / f;
    }

    /**
     * Rounds this node to exactly what the file will hold, so it behaves the same now as after {@code /ar reload}.
     */
    public void roundToSaved() {
        x = roundSaved(x);
        y = roundSaved(y);
        z = roundSaved(z);
        yaw = (float) roundSaved(yaw);
        pitch = (float) roundSaved(pitch);
        if (hasLanding) {
            landingX = roundSaved(landingX);
            landingY = roundSaved(landingY);
            landingZ = roundSaved(landingZ);
        }
        if (hasPlaceEye) {
            placeEyeX = roundSaved(placeEyeX);
            placeEyeY = roundSaved(placeEyeY);
            placeEyeZ = roundSaved(placeEyeZ);
        }
        planFromX = roundSaved(planFromX);
        planFromY = roundSaved(planFromY);
        planFromZ = roundSaved(planFromZ);
        planToX = roundSaved(planToX);
        planToY = roundSaved(planToY);
        planToZ = roundSaved(planToZ);
        for (int i = 0; i < pathHops.size(); i++) {
            PathHop h = pathHops.get(i);
            pathHops.set(i, new PathHop(roundSaved(h.ox()), roundSaved(h.oy()), roundSaved(h.oz()),
                    (float) roundSaved(h.yaw()), (float) roundSaved(h.pitch()), h.target(), roundSaved(h.lx()),
                    roundSaved(h.ly()), roundSaved(h.lz())));
        }
    }

    public RouteNode copy() {
        RouteNode n = new RouteNode();
        n.copyFrom(this);
        return n;
    }

    /** Overwrites every field of this node with {@code o}'s, keeping this object's identity - the node editor and
     *  its undo change a node IN PLACE, because {@link RouteHistory} and the executor hold the live object. */
    public void copyFrom(RouteNode o) {
        type = o.type;
        x = o.x;
        y = o.y;
        z = o.z;
        yaw = o.yaw;
        pitch = o.pitch;
        pathIndex = o.pathIndex;
        pairId = o.pairId;
        pathEnd = o.pathEnd;
        radius = o.radius;
        colour = o.colour;
        start = o.start;
        awaitEnabled = o.awaitEnabled;
        if (o != this) {
            breakerBlocks.clear();
            breakerBlocks.addAll(o.breakerBlocks);
        }
        item = o.item;
        awaitCondition = o.awaitCondition;
        awaitAmount = o.awaitAmount;
        command = o.command;
        jumpCount = o.jumpCount;
        alignWidth = o.alignWidth;
        alignLength = o.alignLength;
        trapBox = o.trapBox;
        landingX = o.landingX;
        landingY = o.landingY;
        landingZ = o.landingZ;
        hasLanding = o.hasLanding;
        placeEyeX = o.placeEyeX;
        placeEyeY = o.placeEyeY;
        placeEyeZ = o.placeEyeZ;
        hasPlaceEye = o.hasPlaceEye;
        if (o != this) {
            pathHops.clear();
            pathHops.addAll(o.pathHops);
        }
        planFromX = o.planFromX;
        planFromY = o.planFromY;
        planFromZ = o.planFromZ;
        planToX = o.planToX;
        planToY = o.planToY;
        planToZ = o.planToZ;
        planBreakers = o.planBreakers;
        if (o != this) {
            walkSteps.clear();
            walkSteps.addAll(o.walkSteps);
        }
        walkFromX = o.walkFromX;
        walkFromY = o.walkFromY;
        walkFromZ = o.walkFromZ;
        walkFromVX = o.walkFromVX;
        walkFromVY = o.walkFromVY;
        walkFromVZ = o.walkFromVZ;
        walkFromGround = o.walkFromGround;
        walkSpeed = o.walkSpeed;
        walkSrcX = o.walkSrcX;
        walkSrcY = o.walkSrcY;
        walkSrcZ = o.walkSrcZ;
        walkToX = o.walkToX;
        walkToY = o.walkToY;
        walkToZ = o.walkToZ;
    }

    /** True when every stored field matches {@code o}'s - the editor's "nothing changed, push no undo entry". */
    public boolean sameData(RouteNode o) {
        return o != null && type == o.type && x == o.x && y == o.y && z == o.z && yaw == o.yaw && pitch == o.pitch
                && pathIndex == o.pathIndex && pairId == o.pairId && pathEnd == o.pathEnd && radius == o.radius && java.util.Objects.equals(colour, o.colour)
                && start == o.start && awaitEnabled == o.awaitEnabled && breakerBlocks.equals(o.breakerBlocks)
                && java.util.Objects.equals(item, o.item) && awaitCondition == o.awaitCondition
                && awaitAmount == o.awaitAmount && java.util.Objects.equals(command, o.command)
                && jumpCount == o.jumpCount && alignWidth == o.alignWidth && alignLength == o.alignLength
                && trapBox == o.trapBox
                && landingX == o.landingX && landingY == o.landingY && landingZ == o.landingZ
                && hasLanding == o.hasLanding && pathHops.equals(o.pathHops)
                && hasPlaceEye == o.hasPlaceEye && placeEyeX == o.placeEyeX && placeEyeY == o.placeEyeY
                && placeEyeZ == o.placeEyeZ
                && planFromX == o.planFromX && planFromY == o.planFromY && planFromZ == o.planFromZ
                && planToX == o.planToX && planToY == o.planToY && planToZ == o.planToZ
                && walkSteps.equals(o.walkSteps) && walkFromX == o.walkFromX && walkFromY == o.walkFromY
                && walkFromZ == o.walkFromZ && walkFromVX == o.walkFromVX && walkFromVY == o.walkFromVY
                && walkFromVZ == o.walkFromVZ && walkFromGround == o.walkFromGround && walkSpeed == o.walkSpeed && walkSrcX == o.walkSrcX
                && walkSrcY == o.walkSrcY && walkSrcZ == o.walkSrcZ && walkToX == o.walkToX && walkToY == o.walkToY
                && walkToZ == o.walkToZ;
    }
}
