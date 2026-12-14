package com.killer560.hub.etherwarp;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McRender;

/**
 * Personal secret/etherwarp-spot bookmarks: {@code /ew waypoint add [name]} marks the block you stand on. A local-only list, not
 * {@link com.killer560.hub.posmsg.PosmsgFeature}'s wire format (its {@code addAndSend} broadcasts to Party Chat). Storage is
 * room-relative (room TEMPLATE plus a position in its own frame, as {@code RoomEntry.Pos}), so a spot resolves to the right block
 * however the room is rotated or placed; shown and cleared only for the room you are in. It never performs the Etherwarp.
 * The Default set instead draws the bundled waypoints ({@link OdinWaypoints#defaults}), read-only.
 */
public final class EtherwarpFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-etherwarp");
    private static final double MAX_LOOK_DISTANCE = 64.0;

    private EtherwarpFeature() {
    }

    public static void register() {
        EtherwarpWaypointsRenderer.init();
        LevelRenderEvents.COLLECT_SUBMITS.register(com.killer560.hub.util.FeatureGuard.collectFeatures(
                com.killer560.hub.util.FeatureBits.register("Etherwarp Waypoints render", () -> EtherwarpWaypointsConfig.getInstance().isHighlightBlocksRaw()), EtherwarpFeature::onWorldRender));
    }

    /** Where "here" is for every room-relative operation: the room template you stand in plus the clay position/rotation THIS run
     *  placed it at (to translate a saved relative position into a block and back). Null while either half is unknown (not in a
     *  dungeon, in boss, or the room is not identified and rotated yet). */
    public record RoomContext(RoomEntry room, int clayX, int clayZ, int rotation) {
        /** The clay position and rotation as {@code PuzzleCoords} takes them. */
        public int[] frame() {
            return new int[]{clayX, clayZ, rotation};
        }
    }

    public static RoomContext currentRoomContext() {
        RoomEntry room = DungeonModel.currentRoomEntry();
        int[] clayRot = DungeonModel.currentRoomClayAndRotation();
        if (room == null || room.name == null || clayRot == null) {
            return null;
        }
        return new RoomContext(room, clayRot[0], clayRot[1], clayRot[2]);
    }

    /** Draws a numbered box on every waypoint saved for the room you're currently standing in. */
    private static void onWorldRender(LevelRenderContext context) {
        EtherwarpWaypointsConfig cfg = EtherwarpWaypointsConfig.getInstance();
        if (!cfg.isHighlightBlocks()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        // Highlight Blocks is this feature's own switch and ships ON, so with no waypoint saved anywhere skip the room lookup.
        drawn = List.of();
        numberedCount = 0;
        boolean builtIn = cfg.getSet() == EtherwarpWaypointsConfig.WaypointSet.DEFAULT;
        if (client.player == null || !builtIn && EtherwarpWaypointsStore.all().isEmpty() || !DungeonState.isInDungeon()) {
            return;
        }
        // Waypoints only appear in their own room.
        RoomContext ctx = currentRoomContext();
        if (ctx == null) {
            return;
        }
        RoomCache room = roomCache(ctx, cfg);
        if (room.boxes.length == 0) {
            return;
        }
        Vec3 eye = client.player.getEyePosition();
        double maxSq = cfg.getHighlightDistance() * cfg.getHighlightDistance();

        // Only the distance test is per frame: the room's boxes, entries and numbers are built once per room / saved-list change /
        // color. The entry list is fresh each frame: the renderer's callback may read it later in the frame on 26.2.
        List<EtherwarpWaypointsRenderer.Entry> entries = new ArrayList<>(room.boxes.length);
        int[] visible = room.visible;
        int n = 0;
        for (int i = 0; i < room.boxes.length; i++) {
            BlockPos real = room.blocks[i];
            if (eye.distanceToSqr(real.getX() + 0.5, real.getY() + 0.5, real.getZ() + 0.5) > maxSq) {
                continue;
            }
            entries.add(room.entries[i]);
            visible[n++] = i;
        }
        drawn = entries;
        EtherwarpWaypointsRenderer.draw(context, entries);
        if (!builtIn || cfg.isNumbered()) {
            drawNumbers(context, room, n);
        }
    }

    private static List<EtherwarpWaypointsRenderer.Entry> drawn = List.of();

    /** Test hook: the blocks boxed in the last frame. */
    public static List<BlockPos> drawnForTest() {
        return drawn.stream().map(EtherwarpWaypointsRenderer.Entry::pos).toList();
    }

    private static RoomCache numberedRoom;
    private static int numberedCount;

    /** Test hook: the numbers drawn in the last frame, in the order of {@link #drawnForTest}. */
    public static List<String> numbersForTest() {
        List<String> out = new ArrayList<>(numberedCount);
        for (int j = 0; j < numberedCount; j++) {
            out.add(numberedRoom.labels[numberedRoom.visible[j]]);
        }
        return out;
    }

    /** What {@link #onWorldRender} draws for one room, built by {@link #roomCache}. Render thread. */
    private static final class RoomCache {
        final int version;
        final boolean builtIn;
        final String room;
        final int clayX;
        final int clayZ;
        final int rotation;
        /** The tab's color, style and Through Walls, which a waypoint without its own look takes. */
        final int argb;
        final EtherwarpWaypointsConfig.Style style;
        final boolean throughWalls;
        /** The sim's floor height shift the blocks were translated with (0 on Hypixel); a rebuilt floor changes it. */
        final int yOffset;
        final BlockPos[] blocks;
        final AABB[] boxes;
        final EtherwarpWaypointsRenderer.Entry[] entries;
        final String[] labels;
        final int[] visible;

        RoomCache(int version, boolean builtIn, String room, int clayX, int clayZ, int rotation,
                  EtherwarpWaypointsConfig cfg) {
            this.version = version;
            this.builtIn = builtIn;
            this.room = room;
            this.clayX = clayX;
            this.clayZ = clayZ;
            this.rotation = rotation;
            this.argb = cfg.getColor();
            this.style = cfg.getStyle();
            this.throughWalls = cfg.isThroughWalls();
            this.yOffset = com.killer560.hub.livemap.DungeonLayout.simYOffset();
            List<EtherwarpWaypoint> saved = builtIn ? OdinWaypoints.defaults(room) : EtherwarpWaypointsStore.forRoom(room);
            int n = saved.size();
            blocks = new BlockPos[n];
            boxes = new AABB[n];
            entries = new EtherwarpWaypointsRenderer.Entry[n];
            labels = new String[n];
            visible = new int[n];
            // Where the room's +x and +z point in the world.
            BlockPos ux = RoomDatabase.toRealCoord(toPos(1, 0, 0), 0, 0, rotation);
            BlockPos uz = RoomDatabase.toRealCoord(toPos(0, 0, 1), 0, 0, rotation);
            for (int i = 0; i < n; i++) {
                EtherwarpWaypoint w = saved.get(i);
                blocks[i] = com.killer560.hub.puzzlesolvers.PuzzleCoords.real(toPos(w), new int[]{clayX, clayZ, rotation});
                EtherwarpWaypoint.Look look = w.look;
                boolean whole = look == null || look.box() == null;
                boxes[i] = (whole ? new AABB(blocks[i]) : turned(look.box(), blocks[i], ux, uz)).inflate(0.002);
                int color = look == null ? argb : look.argb();
                float alpha = ((color >> 24) & 0xFF) / 255f;
                entries[i] = new EtherwarpWaypointsRenderer.Entry(blocks[i], boxes[i], whole, ((color >> 16) & 0xFF) / 255f,
                        ((color >> 8) & 0xFF) / 255f, (color & 0xFF) / 255f, alpha <= 0f ? 1f : alpha,
                        look == null ? style : look.filled() ? EtherwarpWaypointsConfig.Style.FILLED
                                : EtherwarpWaypointsConfig.Style.OUTLINE,
                        look == null ? throughWalls : !look.depth());
                labels[i] = "#" + w.order;
            }
        }

        private static AABB turned(float[] b, BlockPos at, BlockPos ux, BlockPos uz) {
            double x0 = b[0] - 0.5, z0 = b[2] - 0.5, x1 = b[3] - 0.5, z1 = b[5] - 0.5;
            double cx = at.getX() + 0.5, cz = at.getZ() + 0.5;
            return new AABB(cx + x0 * ux.getX() + z0 * uz.getX(), at.getY() + b[1], cz + x0 * ux.getZ() + z0 * uz.getZ(),
                    cx + x1 * ux.getX() + z1 * uz.getX(), at.getY() + b[4], cz + x1 * ux.getZ() + z1 * uz.getZ());
        }
    }

    private static RoomCache roomCache = null;

    private static RoomCache roomCache(RoomContext ctx, EtherwarpWaypointsConfig cfg) {
        int version = EtherwarpWaypointsStore.version();
        boolean builtIn = cfg.getSet() == EtherwarpWaypointsConfig.WaypointSet.DEFAULT;
        String name = ctx.room().name;
        RoomCache c = roomCache;
        if (c == null || c.version != version || c.builtIn != builtIn || c.argb != cfg.getColor() || c.style != cfg.getStyle()
                || c.throughWalls != cfg.isThroughWalls() || c.clayX != ctx.clayX() || c.clayZ != ctx.clayZ()
                || c.rotation != ctx.rotation() || !c.room.equals(name)
                || c.yOffset != com.killer560.hub.livemap.DungeonLayout.simYOffset()) {
            c = new RoomCache(version, builtIn, name, ctx.clayX(), ctx.clayZ(), ctx.rotation(), cfg);
            roomCache = c;
        }
        return c;
    }

    /** The waypoint's placement-order number, floating just above its box ({@code SecretWaypointsFeature.drawNames}'s billboard
     *  text), a separate pass from the boxes since text goes through the font's own buffer. */
    private static void drawNumbers(LevelRenderContext ctx, RoomCache room, int count) {
        var poseStack = ctx.poseStack();
        if (poseStack == null || count == 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        var cam = McRender.cameraPos(ctx);
        var font = mc.font;
        numberedRoom = room;
        numberedCount = count;
        for (int j = 0; j < count; j++) {
            int i = room.visible[j];
            AABB box = room.boxes[i];
            double x = (box.minX + box.maxX) * 0.5;
            double y = box.maxY + 0.35;
            double z = (box.minZ + box.maxZ) * 0.5;
            double dist = Math.sqrt(cam.distanceToSqr(x, y, z));
            float s = 0.025f * (float) Math.min(6.0, Math.max(1.0, dist / 10.0));
            String label = room.labels[i];
            poseStack.pushPose();
            try {
                poseStack.translate(x - cam.x, y - cam.y, z - cam.z);
                com.killer560.hub.compat.McRender.rotate(poseStack, McRender.cameraRotation(ctx));
                poseStack.scale(s, -s, s);
                McRender.drawText(ctx, font, label, -McRender.textWidth(font, label) / 2f, -font.lineHeight / 2f, 0xFFFFFFFF, false,
                        poseStack, net.minecraft.client.gui.Font.DisplayMode.SEE_THROUGH,
                        0, 0xF000F0);
            } finally {
                poseStack.popPose();
            }
        }
    }

    private static RoomEntry.Pos toPos(EtherwarpWaypoint w) {
        return toPos(w.relX, w.relY, w.relZ);
    }

    private static RoomEntry.Pos toPos(int x, int y, int z) {
        RoomEntry.Pos pos = new RoomEntry.Pos();
        pos.x = x;
        pos.y = y;
        pos.z = z;
        return pos;
    }

    /** What an import brought in; {@code unknown} are room names the room database does not have (kept anyway). */
    private record Imported(int rooms, int added, int skipped, List<String> unknown) {
    }

    /**
     * {@code /ew import [file]} and the tab's button: merges an Odin waypoint export into the player's own set and switches
     * to it. {@code source} is the export itself or the path of a file holding it. @return the line also said in chat.
     */
    public static String importOdin(String source) {
        try {
            String text = source == null ? "" : source.strip();
            if (!text.startsWith("{") && text.length() < 1000) {
                try {
                    java.nio.file.Path file = java.nio.file.Path.of(text.replace("\"", ""));
                    if (java.nio.file.Files.isRegularFile(file)
                            && java.nio.file.Files.size(file) <= OdinWaypoints.MAX_CHARS) {
                        text = java.nio.file.Files.readString(file);
                    }
                } catch (java.io.IOException | java.nio.file.InvalidPathException ignored) {
                    // not a file: parsed as an export string below
                }
            }
            RoomDatabase.ensureLoading();
            java.util.Map<String, List<EtherwarpWaypoint>> rooms = new java.util.LinkedHashMap<>();
            List<String> unknown = new ArrayList<>();
            int total = 0;
            for (var e : OdinWaypoints.parse(text).entrySet()) {
                String name = e.getKey();
                if (RoomDatabase.isReady() && RoomDatabase.lookupByName(name) == null) {
                    if (RoomDatabase.lookupByName(name.replace('-', ' ')) != null) {
                        name = name.replace('-', ' ');
                    } else {
                        unknown.add(name);
                    }
                }
                rooms.put(name, e.getValue());
                total += e.getValue().size();
            }
            int added = EtherwarpWaypointsStore.addAll(rooms).size();
            EtherwarpWaypointsStore.save();
            EtherwarpWaypointsConfig cfg = EtherwarpWaypointsConfig.getInstance();
            cfg.setSet(EtherwarpWaypointsConfig.WaypointSet.CUSTOM);
            cfg.save();
            Imported in = new Imported(rooms.size(), added, total - added, unknown);
            LOGGER.info("[Etherwarp] Odin import: {}", in);
            String line = "Imported " + in.added() + " waypoints in " + in.rooms() + " rooms"
                    + (in.skipped() > 0 ? ", " + in.skipped() + " already saved" : "")
                    + (unknown.isEmpty() ? "." : ". Unknown rooms: " + String.join(", ", unknown));
            ModChat.send(CHAT, ModChat.text(line));
            return "§a" + line;
        } catch (IllegalArgumentException e) {
            String line = "That is not an Odin waypoint export (copy the export, its JSON or the file's path).";
            ModChat.send(CHAT, ModChat.bad(line));
            return "§c" + line;
        }
    }

    /**
     * {@code /ew waypoint add [name]}: the block under your feet, centered. @return a status line.
     */
    public static String addAtFeet(String name) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            return "§c[Etherwarp] You need to be in a world to add a waypoint.";
        }
        if (!EtherwarpWaypointsConfig.getInstance().isHighlightBlocks()) {
            return "§c[Etherwarp] Etherwarp Waypoints is off (Secrets > Etherwarp Waypoints).";
        }
        var below = BlockPos.containing(client.player.getX(), client.player.getY() - 0.05, client.player.getZ());
        return addAt(name, below);
    }

    /** @return a user-facing status message for the command/GUI to show. */
    public static String addAtLookTarget(String name) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.level == null) {
            return "§c[Etherwarp] You need to be in a world to add a waypoint.";
        }
        if (!EtherwarpWaypointsConfig.getInstance().isHighlightBlocks()) {
            return "§c[Etherwarp] Etherwarp Waypoints is off (Secrets > Etherwarp Waypoints).";
        }
        Vec3 pos = resolveLookTarget(client);
        if (pos == null) {
            return "§c[Etherwarp] Not looking at anything within " + (int) MAX_LOOK_DISTANCE + " blocks.";
        }
        return addAt(name, BlockPos.containing(pos.x, pos.y, pos.z));
    }

    /** Shared by {@link #addAtFeet} and {@link #addAtLookTarget}: converts the real block you picked into a
     *  room-relative position for the room you're currently standing in, and saves it. */
    private static String addAt(String name, BlockPos real) {
        if (defaultSet()) {
            ModChat.send(CHAT, ModChat.bad(READ_ONLY));
            return "§c[Etherwarp] " + READ_ONLY;
        }
        RoomContext ctx = currentRoomContext();
        if (ctx == null) {
            return "§c[Etherwarp] Stand in an identified dungeon room before adding a waypoint.";
        }
        // Through PuzzleCoords both ways: toRelativeCoord passes y straight through, so in the sim (floor shifted vertically) a
        // waypoint would store a SHIFTED height as though it were relative.
        BlockPos rel3 = com.killer560.hub.puzzlesolvers.PuzzleCoords.relative(real,
                new int[]{ctx.clayX(), ctx.clayZ(), ctx.rotation()});
        RoomEntry.Pos relative = new RoomEntry.Pos();
        relative.x = rel3.getX();
        relative.y = rel3.getY();
        relative.z = rel3.getZ();
        int order = EtherwarpWaypointsStore.nextOrder(ctx.room().name);
        String n = name == null || name.isBlank() ? "Waypoint " + order : name.trim();
        EtherwarpWaypointsStore.add(new EtherwarpWaypoint(null, n, ctx.room().name, relative.x, relative.y, relative.z, order));
        EtherwarpWaypointsStore.save();
        LOGGER.info("[Etherwarp] Added waypoint \"{}\" at {} (room={}, rel={},{},{}, #{})",
                n, real, ctx.room().name, relative.x, relative.y, relative.z, order);
        // No HUD pop-up on add; the status string is returned so a failed add (wrong room, feature off) can report.
        return String.format(Locale.US, "[Etherwarp] Added \"%s\" in %s (#%d)", n, ctx.room().name, order);
    }

    /** {@code /ew waypoint remove} - the waypoint closest to you among the ones saved for the room you're in. */
    public static String removeClosest() {
        if (defaultSet()) {
            return "§c[Etherwarp] " + READ_ONLY;
        }
        Minecraft client = Minecraft.getInstance();
        RoomContext ctx = currentRoomContext();
        if (client.player == null || ctx == null) {
            return "§c[Etherwarp] Stand in an identified dungeon room first.";
        }
        List<EtherwarpWaypoint> saved = EtherwarpWaypointsStore.forRoom(ctx.room().name);
        if (saved.isEmpty()) {
            return "§c[Etherwarp] No waypoints in this room to remove.";
        }
        EtherwarpWaypoint best = null;
        double bestSq = Double.MAX_VALUE;
        for (EtherwarpWaypoint w : saved) {
            BlockPos real = com.killer560.hub.puzzlesolvers.PuzzleCoords.real(toPos(w),
                    new int[]{ctx.clayX(), ctx.clayZ(), ctx.rotation()});
            double d = client.player.distanceToSqr(real.getX() + 0.5, real.getY() + 0.5, real.getZ() + 0.5);
            if (d < bestSq) {
                bestSq = d;
                best = w;
            }
        }
        EtherwarpWaypointsStore.remove(best.id);
        EtherwarpWaypointsStore.save();
        return "[Etherwarp] Removed \"" + best.name + "\"";
    }

    private static final String CHAT = "Etherwarp";
    private static final String READ_ONLY = "The Default set can't be changed - switch Set to Custom on the Etherwarp Waypoints tab.";

    private static boolean defaultSet() {
        return EtherwarpWaypointsConfig.getInstance().getSet() == EtherwarpWaypointsConfig.WaypointSet.DEFAULT;
    }

    private static boolean refuseOnDefault() {
        if (!defaultSet()) {
            return false;
        }
        ModChat.send(CHAT, ModChat.bad(READ_ONLY));
        return true;
    }
    /** {@code /ew delete} with no number takes the waypoint within this many blocks of your feet... */
    private static final double NEAREST_MAX = 3.0;
    /** ... and only when every other one in the room is at least this much further, as {@code /ap3 delete} does. */
    private static final double NEAREST_MARGIN = 1.0;

    private static String label(EtherwarpWaypoint w) {
        return "#" + w.order + " " + w.name;
    }

    /**
     * {@code /ew undo}: reverts the most recent add, delete or clear, whichever room it was
     * in ({@link EtherwarpWaypointsStore#undo}). With nothing left to undo it does what {@code /ew waypoint undo}
     * always did, as {@code /ap3 undo} does: deletes the last waypoint of the room you stand in (redo puts it back).
     */
    public static boolean undo() {
        if (refuseOnDefault()) {
            return false;
        }
        EtherwarpWaypointsStore.Change c = EtherwarpWaypointsStore.undo();
        if (c != null) {
            EtherwarpWaypointsStore.save();
            sayHistory("Undid ", c);
            return true;
        }
        RoomContext ctx = currentRoomContext();
        List<EtherwarpWaypoint> saved = ctx == null ? List.of() : EtherwarpWaypointsStore.forRoom(ctx.room().name);
        if (saved.isEmpty()) {
            ModChat.send(CHAT, ModChat.bad("Nothing to undo."));
            return false;
        }
        EtherwarpWaypoint last = saved.get(saved.size() - 1);
        EtherwarpWaypointsStore.fallbackRemoved(last);
        EtherwarpWaypointsStore.save();
        LOGGER.info("[Etherwarp] Undo with no history removed \"{}\" in room \"{}\"", last.name, last.roomName);
        ModChat.send(CHAT, ModChat.text("Deleted "), ModChat.value(label(last)), ModChat.dim(" from " + last.roomName));
        return true;
    }

    /** {@code /ew redo}: re-applies the change the last undo reverted. Any new change empties the redo history. */
    public static boolean redo() {
        if (refuseOnDefault()) {
            return false;
        }
        EtherwarpWaypointsStore.Change c = EtherwarpWaypointsStore.redo();
        if (c == null) {
            ModChat.send(CHAT, ModChat.bad("Nothing to redo."));
            return false;
        }
        EtherwarpWaypointsStore.save();
        sayHistory("Redid ", c);
        return true;
    }

    private static void sayHistory(String verb, EtherwarpWaypointsStore.Change c) {
        String what = switch (c.kind()) {
            case ADD -> "add " + label(c.added().get(0));
            case DELETE -> "delete " + label(c.removed().get(0));
            case CLEAR -> {
                int n = c.removed().size();
                yield "clear (" + n + " waypoint" + (n == 1 ? "" : "s") + ")";
            }
            case IMPORT -> "import (" + c.added().size() + " waypoints)";
        };
        LOGGER.info("[Etherwarp] {}{} in room \"{}\"", verb, what, c.roomName());
        ModChat.send(CHAT, ModChat.text(verb), ModChat.value(what),
                ModChat.dim(c.roomName() == null ? "" : " in " + c.roomName()));
    }

    /** {@code /ew delete|remove <n>}: the waypoint numbered {@code n} (its on-screen #) in the room you stand in. */
    public static boolean deleteNumber(int number) {
        if (refuseOnDefault()) {
            return false;
        }
        RoomContext ctx = currentRoomContext();
        if (ctx == null) {
            ModChat.send(CHAT, ModChat.bad("Stand in an identified dungeon room first."));
            return false;
        }
        for (EtherwarpWaypoint w : EtherwarpWaypointsStore.forRoom(ctx.room().name)) {
            if (w.order == number) {
                return deleteAndSay(w);
            }
        }
        ModChat.send(CHAT, ModChat.bad("No waypoint #" + number + " in " + ctx.room().name + "."));
        return false;
    }

    /**
     * {@code /ew delete|remove} with no number - the same rule as {@code /ap3 delete}: the waypoint you clearly stand
     * nearest, within {@value #NEAREST_MAX} blocks and every other one at least {@value #NEAREST_MARGIN} further,
     * else it says so and deletes nothing. Distance is from your feet to the top center of the waypoint's block.
     */
    public static boolean deleteNearest() {
        if (refuseOnDefault()) {
            return false;
        }
        Minecraft client = Minecraft.getInstance();
        RoomContext ctx = currentRoomContext();
        if (client.player == null || ctx == null) {
            ModChat.send(CHAT, ModChat.bad("Stand in an identified dungeon room first."));
            return false;
        }
        List<EtherwarpWaypoint> saved = EtherwarpWaypointsStore.forRoom(ctx.room().name);
        if (saved.isEmpty()) {
            ModChat.send(CHAT, ModChat.bad("No waypoints in " + ctx.room().name + "."));
            return false;
        }
        Vec3 feet = client.player.position();
        EtherwarpWaypoint best = null;
        double bestDist = Double.MAX_VALUE;
        double second = Double.MAX_VALUE;
        for (EtherwarpWaypoint w : saved) {
            BlockPos real = com.killer560.hub.puzzlesolvers.PuzzleCoords.real(toPos(w),
                    new int[]{ctx.clayX(), ctx.clayZ(), ctx.rotation()});
            double d = feet.distanceTo(new Vec3(real.getX() + 0.5, real.getY() + 1.0, real.getZ() + 0.5));
            if (d < bestDist) {
                second = bestDist;
                bestDist = d;
                best = w;
            } else if (d < second) {
                second = d;
            }
        }
        if (best == null || bestDist > NEAREST_MAX) {
            ModChat.send(CHAT, ModChat.bad(String.format(Locale.US,
                    "No waypoint within %.0f blocks - stand next to one or give its number.", NEAREST_MAX)));
            return false;
        }
        if (second < bestDist + NEAREST_MARGIN) {
            ModChat.send(CHAT, ModChat.bad(String.format(Locale.US,
                    "Two waypoints are about as close (#%d and one %.1f blocks off) - give the number.", best.order, second)));
            return false;
        }
        return deleteAndSay(best);
    }

    private static boolean deleteAndSay(EtherwarpWaypoint w) {
        EtherwarpWaypointsStore.remove(w.id);
        EtherwarpWaypointsStore.save();
        LOGGER.info("[Etherwarp] Deleted \"{}\" (#{}) in room \"{}\"", w.name, w.order, w.roomName);
        ModChat.send(CHAT, ModChat.text("Deleted "), ModChat.value(label(w)), ModChat.dim(" from " + w.roomName));
        return true;
    }

    /** Prefers the block/entity under your crosshair (vanilla's hit result); falls back to a point a few blocks in front of you. */
    private static Vec3 resolveLookTarget(Minecraft client) {
        HitResult hit = client.hitResult;
        if (hit != null && hit.getType() == HitResult.Type.BLOCK && hit instanceof BlockHitResult blockHit) {
            var blockPos = blockHit.getBlockPos();
            return new Vec3(blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5);
        }
        if (hit != null && hit.getType() != HitResult.Type.MISS) {
            return hit.getLocation();
        }
        if (client.player != null) {
            Vec3 eye = client.player.getEyePosition();
            Vec3 look = client.player.getLookAngle();
            return eye.add(look.scale(5));
        }
        return null;
    }

    /** For the GUI tab: every waypoint saved for the room you're in, in placement order; empty while you aren't in an identified room. */
    public static List<EtherwarpWaypoint> waypointsHere() {
        RoomContext ctx = currentRoomContext();
        return ctx == null ? List.of() : EtherwarpWaypointsStore.forRoom(ctx.room().name);
    }

    public static void remove(String id) {
        EtherwarpWaypointsStore.remove(id);
        EtherwarpWaypointsStore.save();
        LOGGER.info("[Etherwarp] Removed waypoint id={}", id);
    }

    /** {@code /ew clear}: clears only the waypoints of the room you are in. Says in chat how many went; {@code /ew undo} puts them all back. */
    public static boolean clearCurrentRoom() {
        if (refuseOnDefault()) {
            return false;
        }
        RoomContext ctx = currentRoomContext();
        if (ctx == null) {
            ModChat.send(CHAT, ModChat.bad("Stand in an identified dungeon room first."));
            return false;
        }
        int removed = EtherwarpWaypointsStore.clearRoom(ctx.room().name);
        if (removed == 0) {
            ModChat.send(CHAT, ModChat.bad("No waypoints in " + ctx.room().name + " to clear."));
            return false;
        }
        EtherwarpWaypointsStore.save();
        LOGGER.info("[Etherwarp] Cleared {} waypoint(s) in room \"{}\"", removed, ctx.room().name);
        ModChat.send(CHAT, ModChat.text("Cleared "), ModChat.value(removed + " waypoint" + (removed == 1 ? "" : "s")),
                ModChat.dim(" in " + ctx.room().name));
        return true;
    }
}
