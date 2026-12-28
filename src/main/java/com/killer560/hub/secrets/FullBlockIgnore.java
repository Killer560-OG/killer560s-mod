package com.killer560.hub.secrets;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.BuildVariant;
import com.killer560.hub.dungeon.SimHooks;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.simonsays.SimonSaysFeature;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModPaths;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.LongConsumer;

/**
 * Full Block's "Ignore Useless Blocks" (fullblock-ignore-1130, killer560 11-30: "ignore useless blocks in dungeons ...
 * stuff that I tell you specifically"). With the switch on, a block that needs no click keeps its NORMAL vanilla shape:
 * <ul>
 * <li>every block of the bundled list ({@code assets/killer560smod/fullblock-ignore.json}, format in the file) and of his
 *     personal list ({@code /fullblock ignore} at the block he looks at; file {@code killer560smod-secretsignore.json},
 *     shared by every profile). A room entry is stored in the room database's own frame (as secret waypoints and
 *     {@link DummyLevers} do) and resolved through the identified room's corner and rotation; a boss entry is absolute
 *     by floor.</li>
 * <li>every dummy lever ({@link DummyLevers}: one list, never copied here);</li>
 * <li>every button of a clear room that is not a puzzle room (the room database's type);</li>
 * <li>every button in a boss of any floor, except F7/M7's Simon Says buttons, which follow the DYNAMIC rules
 *     ({@link DynamicRule}): only the buttons that still need a click keep the box (killer560 11-30: "for f7 only the
 *     ss should be full block buttons"; other bosses' levers, chests and essence keep the box).</li>
 * </ul>
 * FPS: {@code getShape} only asks {@link #keepVanilla}: a boolean, an array read and one {@code long} set lookup. The sets
 * are rebuilt in a 5-tick pass when the room, floor or a list changes, and a dynamic rule's set when its own state key
 * changes; all cleared on disconnect.
 */
public final class FullBlockIgnore {

    public enum Kind { LEVER, BUTTON, OTHER }

    /** A puzzle whose "needs a click" changes while it runs. Add one to {@link #RULES}; it reads the puzzle's own
     *  tracker and never keeps a second one. */
    public interface DynamicRule {
        /** Whether the puzzle's tracker is running; when false the rule has no say. */
        boolean tracking();

        /** Changes whenever {@link #needed} would answer differently. */
        int stateKey();

        /** Whether this block belongs to the puzzle. */
        boolean covers(BlockPos pos);

        /** The blocks that still need a click: they keep the full box, every other covered block goes vanilla. */
        void needed(LongConsumer out);
    }

    private static final DynamicRule SIMON_SAYS = new DynamicRule() {
        @Override public boolean tracking() {
            return com.killer560.hub.modules.Modules.installed("simonsays") && SimonSaysFeature.fullBoxTracking();
        }
        @Override public int stateKey() {
            return com.killer560.hub.modules.Modules.installed("simonsays") ? SimonSaysFeature.fullBoxKey() : 0;
        }
        @Override public boolean covers(BlockPos pos) {
            return com.killer560.hub.modules.Modules.installed("simonsays") && SimonSaysFeature.isDeviceButton(pos);
        }
        @Override public void needed(LongConsumer out) {
            if (com.killer560.hub.modules.Modules.installed("simonsays")) {
                SimonSaysFeature.fullBoxNeeded(out);
            }
        }
    };

    private static final DynamicRule[] RULES = {SIMON_SAYS};

    private record Entry(String room, String floor, int x, int y, int z) {
        boolean boss() { return room == null; }
    }

    private record Frame(String name, String type, int clayX, int clayZ, int rotation, int shift) {
    }

    private record RoomSnap(LongOpenHashSet fixed, boolean clearButtons, boolean bossButtons) {
    }

    private record DynSnap(DynamicRule[] rules, LongOpenHashSet needed) {
    }

    private static final String BUNDLED = "/assets/killer560smod/fullblock-ignore.json";
    private static final RoomSnap NO_ROOM = new RoomSnap(new LongOpenHashSet(), false, false);
    private static final DynSnap NO_DYN = new DynSnap(new DynamicRule[0], new LongOpenHashSet());

    private static volatile RoomSnap room = NO_ROOM;
    private static volatile DynSnap dyn = NO_DYN;
    private static int roomKey = 0;
    private static int[] ruleKeys = new int[RULES.length];
    private static boolean[] ruleOn = new boolean[RULES.length];
    private static int tickCount = 0;
    private static int version = 0;
    private static List<Entry> bundled;
    private static List<Entry> personal;

    private FullBlockIgnore() {
    }

    // ---- the shape hook ----

    /** True when this block keeps its vanilla shape. Asked by the five Full Block mixins after they decided to expand. */
    public static boolean keepVanilla(Kind kind, BlockPos pos) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return false;
        SecretsConfig cfg = SecretsConfig.getInstance();
        // Lights Device: Solve Levers Only (its own switch): the device's other levers keep the vanilla shape.
        if (kind == Kind.LEVER && cfg.isLightsSolveOnly() && pos.getZ() == 142 && pos.getX() >= 58 && pos.getX() <= 62
                && pos.getY() >= 133 && pos.getY() <= 136 && DungeonState.isF7OrM7()
                && !com.killer560.hub.dungeon.LightsLevers.has(pos)) {
            return true;
        }
        if (!cfg.isIgnoreUseless()) return false;
        RoomSnap r = room;
        if (r.fixed().contains(pos.asLong())) return true;
        if (kind == Kind.LEVER) return DummyLevers.isDummy(pos);
        if (kind != Kind.BUTTON) return false;
        if (r.clearButtons()) return true;
        DynSnap d = dyn;
        for (DynamicRule rule : d.rules()) {
            if (rule.covers(pos)) return !d.needed().contains(pos.asLong());
        }
        // A boss (any floor): every button is vanilla; F7/M7's Simon Says buttons follow the rule above, or stay
        // expanded while its tracker is not running (Simon Says off).
        return r.bossButtons() && !SIMON_SAYS.covers(pos);
    }

    // ---- snapshots ----

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) return;
        LiveMapFeature.addScanConsumer("FullBlockIgnore", () -> SecretsConfig.getInstance().isIgnoreUseless());
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("FullBlockIgnore.tick", client -> tick()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> reset());
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("fullblock")
                        .then(ClientCommands.literal("ignore").executes(c -> { edit(true); return 1; }))
                        .then(ClientCommands.literal("unignore").executes(c -> { edit(false); return 1; }))
                        .then(ClientCommands.literal("ignorelist").executes(c -> { list(); return 1; }))));
    }

    private static void reset() {
        room = NO_ROOM;
        dyn = NO_DYN;
        roomKey = 0;
        ruleKeys = new int[RULES.length];
        ruleOn = new boolean[RULES.length];
    }

    private static void tick() {
        if (!SecretsConfig.getInstance().isIgnoreUseless() || !DungeonState.isInDungeon()) {
            if (room != NO_ROOM || dyn != NO_DYN) reset();
            return;
        }
        if (tickCount++ % 5 == 0) roomPass();
        dynPass();
    }

    private static volatile Frame forcedFrame;
    private static volatile boolean forcedOtherBoss;

    /** Test hook: pretend he stands in this room (name null: no override) or in a boss of a floor other than F7/M7. */
    public static void forceForTest(String name, String type, int clayX, int clayZ, int rotation, boolean otherBoss) {
        forcedFrame = name == null ? null : new Frame(name, type, clayX, clayZ, rotation, 0);
        forcedOtherBoss = otherBoss;
        refreshNow();
    }

    /** Test hook: the world positions the lists resolve to right now. */
    public static long[] fixedForTest() {
        return room.fixed().toLongArray();
    }

    /** Test hook: rebuild both snapshots now. */
    public static void refreshNow() {
        roomKey = 0;
        roomPass();
        dynPass();
    }

    private static void roomPass() {
        boolean boss = DungeonState.isBossPhaseActive();
        boolean otherBoss = !boss && (forcedOtherBoss || LiveMapFeature.isInBoss());
        Frame f = boss || otherBoss ? null : frame();
        String floor = boss ? DungeonState.getFloor() : null;
        int key = Objects.hash(f, floor, otherBoss, version);
        if (key == roomKey && room != NO_ROOM) return;
        roomKey = key;
        LongOpenHashSet set = new LongOpenHashSet();
        for (Entry e : entries()) {
            if (e.boss()) {
                if (floor != null && sameFloor(e.floor(), floor)) set.add(BlockPos.asLong(e.x(), e.y(), e.z()));
            } else if (f != null && e.room().equals(f.name())) {
                RoomEntry.Pos p = new RoomEntry.Pos();
                p.x = e.x();
                p.y = e.y();
                p.z = e.z();
                set.add(RoomDatabase.toRealCoord(p, f.clayX(), f.clayZ(), f.rotation()).above(f.shift()).asLong());
            }
        }
        room = new RoomSnap(set, f != null && !"PUZZLE".equalsIgnoreCase(f.type()), boss || otherBoss);
    }

    private static void dynPass() {
        boolean changed = false;
        for (int i = 0; i < RULES.length; i++) {
            boolean on = RULES[i].tracking();
            int k = on ? RULES[i].stateKey() : 0;
            if (on != ruleOn[i] || k != ruleKeys[i]) {
                ruleOn[i] = on;
                ruleKeys[i] = k;
                changed = true;
            }
        }
        if (!changed) return;
        List<DynamicRule> active = new ArrayList<>();
        LongOpenHashSet needed = new LongOpenHashSet();
        for (int i = 0; i < RULES.length; i++) {
            if (ruleOn[i]) {
                active.add(RULES[i]);
                RULES[i].needed(needed::add);
            }
        }
        dyn = new DynSnap(active.toArray(new DynamicRule[0]), needed);
    }

    /** "F7" lists match M7 too. */
    private static boolean sameFloor(String listed, String floor) {
        return listed.equalsIgnoreCase(floor) || listed.length() > 1 && floor.length() > 1
                && listed.substring(1).equals(floor.substring(1)) && "F".equalsIgnoreCase(listed.substring(0, 1));
    }

    /** The room he stands in with its corner and rotation, the way Secret Waypoints finds it (the sim answers from
     *  its own room index); null in a corridor, an unidentified room or a boss. */
    private static Frame frame() {
        Frame forced = forcedFrame;
        if (forced != null) return forced;
        int idx = LiveMapFeature.currentRoomIndex();
        if (idx < 0) return null;
        if (SimHooks.isActive()) {
            for (int[] r : SimHooks.identifiedRoomsWithRotation()) {
                RoomEntry e = SimHooks.roomHasCell(r[0], idx) ? SimHooks.roomEntryAt(r[0]) : null;
                if (e != null) return new Frame(e.name, e.type, r[1], r[2], r[3], DungeonLayout.simYOffset());
            }
            return null;
        }
        int[] cr = LiveMapFeature.currentRoomClayAndRotation();
        RoomEntry e = LiveMapFeature.roomEntryAt(idx);
        return cr == null || e == null ? null : new Frame(e.name, e.type, cr[0], cr[1], cr[2], 0);
    }

    // ---- lists ----

    private static List<Entry> entries() {
        if (bundled == null) bundled = read(readBundled());
        if (personal == null) personal = new ArrayList<>(read(ConfigJson.read(personalPath())));
        List<Entry> all = new ArrayList<>(bundled);
        all.addAll(personal);
        return all;
    }

    private static Path personalPath() {
        return ModPaths.config("killer560smod-secretsignore.json");
    }

    private static JsonObject readBundled() {
        try (InputStream in = FullBlockIgnore.class.getResourceAsStream(BUNDLED)) {
            return in == null ? null : JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
    }

    private static List<Entry> read(JsonObject obj) {
        List<Entry> out = new ArrayList<>();
        if (obj == null) return out;
        for (JsonElement el : ConfigJson.getArray(obj, "rooms")) {
            JsonObject o = el.getAsJsonObject();
            out.add(new Entry(ConfigJson.getString(o, "room", ""), null, ConfigJson.getInt(o, "x", 0),
                    ConfigJson.getInt(o, "y", 0), ConfigJson.getInt(o, "z", 0)));
        }
        for (JsonElement el : ConfigJson.getArray(obj, "boss")) {
            JsonObject o = el.getAsJsonObject();
            out.add(new Entry(null, ConfigJson.getString(o, "floor", "F7"), ConfigJson.getInt(o, "x", 0),
                    ConfigJson.getInt(o, "y", 0), ConfigJson.getInt(o, "z", 0)));
        }
        return out;
    }

    private static void savePersonal() {
        JsonObject obj = new JsonObject();
        JsonArray rooms = new JsonArray();
        JsonArray boss = new JsonArray();
        for (Entry e : personal) {
            JsonObject o = new JsonObject();
            if (e.boss()) o.addProperty("floor", e.floor()); else o.addProperty("room", e.room());
            o.addProperty("x", e.x());
            o.addProperty("y", e.y());
            o.addProperty("z", e.z());
            (e.boss() ? boss : rooms).add(o);
        }
        obj.add("rooms", rooms);
        obj.add("boss", boss);
        ConfigJson.write(personalPath(), obj);
        version++;
    }

    /** Test hook: drop the loaded lists so the next pass re-reads the files. */
    public static void reloadLists() {
        bundled = null;
        personal = null;
        version++;
    }

    // ---- /fullblock ignore | unignore | ignorelist ----

    /** The entry for the lever, button, chest or essence at his crosshair, or null with the reason sent to chat. */
    private static Entry lookedAt() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            ModChat.send("Full Block", ModChat.bad("Look at a lever, button, chest or essence first."));
            return null;
        }
        BlockPos pos = hit.getBlockPos();
        BlockState st = mc.level.getBlockState(pos);
        if (!(st.getBlock() instanceof LeverBlock || st.getBlock() instanceof ButtonBlock
                || st.getBlock() instanceof ChestBlock || st.getBlock() instanceof AbstractSkullBlock)) {
            ModChat.send("Full Block", ModChat.bad("That is not a lever, button, chest or essence."));
            return null;
        }
        if (DungeonState.isBossPhaseActive()) {
            return new Entry(null, DungeonState.getFloor(), pos.getX(), pos.getY(), pos.getZ());
        }
        Frame f = frame();
        if (f == null) {
            ModChat.send("Full Block", ModChat.bad("Stand in an identified dungeon room or the F7/M7 boss."));
            return null;
        }
        RoomEntry.Pos rel = RoomDatabase.toRelativeCoord(pos.below(f.shift()), f.clayX(), f.clayZ(), f.rotation());
        return new Entry(f.name(), null, rel.x, rel.y, rel.z);
    }

    private static void edit(boolean add) {
        Entry e = lookedAt();
        if (e == null) return;
        entries();
        boolean had = personal.contains(e);
        if (add && !had) personal.add(e);
        if (!add) personal.remove(e);
        if (add != had) savePersonal();
        String where = e.boss() ? "the " + e.floor() + " boss" : e.room();
        ModChat.send("Full Block", ModChat.text((add ? had ? "Already ignored in " : "Ignoring this block in "
                : had ? "No longer ignoring this block in " : "This block was not ignored in ") + where + "."));
    }

    private static void list() {
        entries();
        ModChat.send("Full Block", ModChat.text("Your ignored blocks: " + personal.size()));
        for (Entry e : personal) {
            ModChat.send("Full Block", ModChat.dim((e.boss() ? e.floor() + " boss" : e.room()) + " " + e.x() + " " + e.y() + " " + e.z()));
        }
    }
}
