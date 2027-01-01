package com.killer560.hub.i4sensors;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "I4" (the F7/M7 P3 section-4 arrow device right before Necron's P4) shared state: whether the player is near
 * the device, and the i4 timeline counted from Storm's death line.
 * <p>
 * Layout: a 3x3 wall of target blocks at z=50, x in {68,66,64}, y in {130,128,126}; a lit target is
 * {@code EMERALD_BLOCK}, a hit one {@code BLUE_TERRACOTTA}; the player stands at y~127, x 62-65, z 34-37.
 * <p>
 * Nothing here clicks, rotates, or changes anything. Always on (no toggle) near the device on hypixel.net or p3sim.net.
 */
public final class I4SensorsFeature {

    // Target wall: index = row * 3 + col, row 0 = top (y 130), col 0 = x 68.
    static final List<BlockPos> DEV_BLOCKS = List.of(
            new BlockPos(68, 130, 50), new BlockPos(66, 130, 50), new BlockPos(64, 130, 50),
            new BlockPos(68, 128, 50), new BlockPos(66, 128, 50), new BlockPos(64, 128, 50),
            new BlockPos(68, 126, 50), new BlockPos(66, 126, 50), new BlockPos(64, 126, 50));
    private static final AABB NEAR_BOX = new AABB(45, 110, 20, 85, 150, 65);
    private static final String STORM_START_LINE = "[BOSS] Storm: Pathetic Maxor, just like expected.";
    private static final String STORM_DEATH_LINE = "[BOSS] Storm: I should have known that I stood no chance.";
    /** P3's start line, as in TickTimersFeature / Floor7Tracker. */
    private static final String GOLDOR_START_LINE = "[BOSS] Goldor: Who dares trespass into my domain?";
    /** Storm's death line to Goldor's (P3's start): 64 server ticks, shared with Tick Timers' Goldor "Start:". */
    static final long STORM_TO_GOLDOR_MS = com.killer560.hub.ticktimers.TickTimersFeature.GOLDOR_START_TICKS * 50L;

    private static final Pattern DEVICE_DONE = Pattern.compile("^([A-Za-z0-9_]{1,16}) completed a device! \\((\\d)/(\\d)\\)(?:\\s.*)?$");
    private static int solvedPopups;
    private static boolean near = false;

    // Timeline: persists across sessions within a world, reset on world change.
    private static long stormDeathAtMs = 0L;
    private static int stormDeathClientTick = -1;
    private static int goldorLineClientTick = -1;
    private static int clientTick = 0;
    private static Object lastLevel = null;

    private I4SensorsFeature() {
    }

    public static void register() {
        // Fabric's CHAT/GAME events never fire for a line another mod cancels via ALLOW_GAME and re-adds to
        // ChatComponent (Terminal Splits does this to "completed a device!"); ChatObserver sees both paths.
        com.killer560.hub.leveraura.P3SectionTracker.register();
        ChatObserver.subscribe(message -> onChatMessage(message, false));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("I4SensorsFeature", client -> tick()));
    }

    private static void onChatMessage(Component message, boolean overlay) {
        if (overlay) {
            return;
        }
        String plain = com.killer560.hub.util.ChatObserver.strip(message);
        Minecraft client = Minecraft.getInstance();
        if (!isOnDungeonServer(client)) {
            return;
        }
        onDeviceLine(client, plain);
        if (plain.equals(STORM_START_LINE)) {
            // A second fight in one world (the sim): the last one's lines time nothing here.
            stormDeathClientTick = goldorLineClientTick = -1;
            return;
        }
        if (plain.equals(STORM_DEATH_LINE)) {
            stormDeathAtMs = System.currentTimeMillis();
            stormDeathClientTick = clientTick;
            goldorLineClientTick = -1;
            return;
        }
        if (plain.equals(GOLDOR_START_LINE)) {
            goldorLineClientTick = clientTick;
        }
    }

    /**
     * A "name completed a device!" line from a player standing on the i4 pad is the i4 device (the other devices are
     * elsewhere): the Solver stops marking it and the "I4 Solved Popup" shows. A finisher too far away to be loaded
     * counts in section 4, whose only device is i4.
     */
    public static void onDeviceLine(Minecraft client, String plain) {
        I4SensorsConfig cfg = I4SensorsConfig.getInstance();
        if (client.level == null || !plain.endsWith(")") || !plain.contains(" completed a device! (")) {
            return;
        }
        Matcher m = DEVICE_DONE.matcher(plain);
        if (!m.matches()) {
            return;
        }
        int section = com.killer560.hub.leveraura.P3SectionTracker.section();
        // The tracker may already have moved on to 5 when this line finished section 4.
        boolean i4 = section == 4 || section == 5 && m.group(2).equals(m.group(3));
        for (net.minecraft.world.entity.player.Player p : client.level.players()) {
            if (p.getGameProfile().name().equals(m.group(1))) {
                i4 = isOnDevice(p.position());
                break;
            }
        }
        if (!i4) {
            return;
        }
        I4SolverFeature.completed();
        if (cfg.isSolvedPopup() && (!cfg.isSolvedPopupBersOnly()
                || com.killer560.hub.leapmenu.PartyTracker.selfClass() == com.killer560.hub.dungeonclass.DungeonClass.BERSERKER)) {
            solvedPopups++;
            com.killer560.hub.util.Alerts.showPriorityTitle("§aI4 Solved", "§7" + m.group(1), 0, 30, 5);
        }
    }

    /** For the testkit: popups shown since the client started. */
    public static int solvedPopups() {
        return solvedPopups;
    }

    private static void tick() {
        clientTick++;
        Minecraft client = Minecraft.getInstance();
        if (client.level != lastLevel) {
            if (lastLevel != null) {
                stormDeathAtMs = 0L;
                stormDeathClientTick = -1;
                goldorLineClientTick = -1;
            }
            lastLevel = client.level;
        }
        LocalPlayer player = client.player;
        boolean nowNear = player != null && client.level != null && isOnDungeonServer(client) && com.killer560.hub.util.SkyblockGate.allows()
                && NEAR_BOX.contains(player.position());
        near = nowNear;
    }

    /** Whether the always-on sensors' session is active: on hypixel.net/p3sim.net and inside the area around i4. */
    static boolean isNearDevice() {
        return near;
    }

    /**
     * Whether Auto i4 may prefire before the device's first target lights. The window opens {@code leadMs}
     * before Goldor's expected line ({@link #STORM_TO_GOLDOR_MS} after Storm's death), or at the line itself
     * if first. Closed before Storm's death this world.
     */
    static boolean inPrefireWindow(int leadMs) {
        if (stormDeathClientTick < 0) {
            return false;
        }
        return goldorLineClientTick >= 0 ? true : (clientTick - stormDeathClientTick) * 50L >= STORM_TO_GOLDOR_MS - leadMs;
    }

    /** Client ticks since Storm's death line, or -1 with none in this world. */
    static int ticksSinceStormDeath() {
        return stormDeathClientTick < 0 ? -1 : clientTick - stormDeathClientTick;
    }

    /** Client ticks since Goldor's opening line, or -1 before it. */
    static int ticksSinceGoldorLine() {
        return goldorLineClientTick < 0 ? -1 : clientTick - goldorLineClientTick;
    }

    /** Whether P3 began with no Storm death leading to it (a sim start at P3, a rejoin): his line is missing or long past. */
    static boolean goldorWithoutStorm() {
        return goldorLineClientTick >= 0 && (stormDeathClientTick < 0 || goldorLineClientTick - stormDeathClientTick
                > 3 * com.killer560.hub.ticktimers.TickTimersFeature.GOLDOR_START_TICKS);
    }

    /** The client tick this fight's timing starts from, one per fight: Storm's death line, or Goldor's line without one. */
    static int fightTick() {
        return goldorWithoutStorm() ? goldorLineClientTick : stormDeathClientTick;
    }

    /** Wall-clock ms of the last Storm death line (0 = none) - changes when a new timeline starts. */
    static long stormDeathAtMs() {
        return stormDeathAtMs;
    }

    /** The isOnDev: |y - 127| &lt; 0.5, x in [62, 65], z in [34, 37]. */
    static boolean isOnDevice(Vec3 p) {
        return Math.abs(p.y - 127.0) < 0.5 && p.x >= 62.0 && p.x <= 65.0 && p.z >= 34.0 && p.z <= 37.0;
    }

    /** The Skyblock id from CustomData "id", or "" if none. */
    static String skyblockId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return "";
        }
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(data);
        return tag.contains("id") ? tag.getStringOr("id", "") : "";
    }

    // The address checks run every tick and chat line: answers are cached while the address string is the same object.
    private static String cachedIp = null;
    private static boolean cachedHypixelOrSim = false;
    private static boolean cachedP3sim = false;

    private static void refreshServer(Minecraft client) {
        net.minecraft.client.multiplayer.ServerData server = client.getCurrentServer();
        String raw = server == null ? null : server.ip;
        if (raw == cachedIp) {
            return;
        }
        cachedIp = raw;
        String ip = raw == null ? "" : raw.toLowerCase(Locale.ROOT);
        cachedP3sim = ip.contains("p3sim.net");
        cachedHypixelOrSim = ip.contains("hypixel.net") || cachedP3sim;
    }

    static boolean isOnDungeonServer(Minecraft client) {
        refreshServer(client);
        // The mod's own dungeon sim counts, as in CheatUtils.isOnDungeonServer.
        return cachedHypixelOrSim || com.killer560.hub.util.HypixelServer.byBrand(client) || cachedIp == null && com.killer560.hub.dungeon.SimHooks.canAct(client)
                || com.killer560.hub.dungeon.SimHooks.isGuest(client); // a co-op sim guest (read-only)
    }

    static boolean isOnP3Sim(Minecraft client) {
        refreshServer(client);
        return cachedP3sim;
    }

    static String blockId(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
    }

    static String fmt(Vec3 v) {
        return String.format(Locale.US, "(%.2f, %.2f, %.2f)", v.x, v.y, v.z);
    }
}
