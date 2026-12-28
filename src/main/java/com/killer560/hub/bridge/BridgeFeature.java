package com.killer560.hub.bridge;

import com.killer560.hub.util.FeatureGuard;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.interop.InteropConfig;
import com.killer560.hub.interop.InteropSource;
import com.killer560.hub.interop.PartyInteropState;
import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.partydata.PartyDataFeature;
import com.killer560.hub.partydata.PartyRoomIntel;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.scores.PlayerTeam;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Cross-Mod Bridge: this mod speaks Devonian's and Odin's own party sockets, so party data flows between our users and
 * theirs in both directions. Identifier translation is in {@link BridgeTables}, the wire formats are {@link DevonianCodec}
 * and {@link OdinCodec}, the shared connection rules {@link SocketAdapter}. This class is the client-thread glue:
 * <ul>
 * <li><b>Out:</b> every 5 ticks it reads a {@link BridgeContext} (including {@link PartyDataFeature#selfFactSnapshot()}, the
 * facts our own relay publishes) and hands it to each adapter, which translates and queues what its mod understands.</li>
 * <li><b>In:</b> adapters decode and validate on their own threads, then call back here on the client thread, where facts go
 * into {@link PartyInteropState} as {@link InteropSource#SOCKET} (below our own relay and the local-mod bridge, above party
 * chat) or into {@link PartyRoomIntel}/{@link MelodyIntel}.</li>
 * </ul>
 * <b>Hard rules</b> (enforced in the adapters' {@code decide}): never connect to a mod's socket when that mod is installed
 * here (it holds the connection); Hypixel only; only while the grouping applies and the per-mod toggle is on; never any
 * identity but the signed-in account's own.
 * <p>
 * <b>No NoammAddons socket.</b> Its owner asked us to stop authenticating into {@code ws.noamm.org}, so this mod never opens
 * it and {@code util/ModNet} refuses it; NoammAddons' own state is read in-process by {@code interop/LocalModBridge}.
 */
public final class BridgeFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-bridge");
    private static final int TICK_DIVISOR = 5;
    private static final int SERVER_CODE_DIVISOR = 20;

    private static final DevonianAdapter DEVONIAN = new DevonianAdapter();
    private static final OdinAdapter ODIN = new OdinAdapter();
    private static final OdinMapAdapter ODIN_MAP = new OdinMapAdapter();
    private static final List<SocketAdapter> ADAPTERS = List.of(DEVONIAN, ODIN, ODIN_MAP);

    private static int tickCounter;
    private static int serverCodeCounter;
    private static String serverCode;
    private static Object serverCodeLevel;
    private static boolean wasInDungeon;
    private static int runEpoch;
    private static volatile boolean p3Active;
    /** Client thread: a failure in {@link #context} / an inbound apply has already been logged at WARN. */
    private static boolean warnedContext;
    private static boolean warnedInbound;

    private BridgeFeature() {
    }

    public static void register() {
        if (com.killer560.hub.modules.Modules.installed("lib-dungeon")) {
            // Both send the rooms this client scanned; the Melody socket does not.
            LiveMapFeature.addScanConsumer("Bridge", () -> DEVONIAN.isReady() || ODIN_MAP.isReady());
        }
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BridgeFeature.tick", BridgeFeature::tick));
        ChatObserver.subscribe(message -> onChat(ChatObserver.strip(message)));
        LOGGER.info("[Bridge] Registered");
    }

    /** For the settings tab. */
    public static List<SocketAdapter> adapters() {
        return ADAPTERS;
    }

    /** A toggle changed: let a "gave up for this session" adapter try again on demand. */
    public static void onSettingsChanged() {
        for (SocketAdapter adapter : ADAPTERS) {
            adapter.resetSession();
        }
    }

    /** Test hook: when set, every bridge tick hands this context to the adapters instead of reading the game. */
    private static volatile BridgeContext contextOverrideForTest;

    /** Test hook (testkit, by reflection): {@code ctx} replaces the context every bridge tick reads, until set back to null. Never set by the mod itself. */
    public static void setContextOverrideForTest(BridgeContext ctx) {
        contextOverrideForTest = ctx;
    }

    private static void tick(Minecraft client) {
        boolean inDungeon = DungeonState.isInDungeon() && !DungeonState.isSimOverrideActive();
        if (inDungeon != wasInDungeon) {
            wasInDungeon = inDungeon;
            if (inDungeon) {
                runEpoch++;
            }
            p3Active = false;
            MelodyIntel.clear();
        }
        if (++tickCounter < TICK_DIVISOR) {
            return;
        }
        tickCounter = 0;
        BridgeContext ctx = contextOverrideForTest;
        try {
            if (ctx == null) {
                ctx = context(client, inDungeon);
            }
        } catch (Throwable t) {
            // WARN the first time (DEBUG never reaches the log), then keep trying every tick quietly.
            if (!warnedContext) {
                warnedContext = true;
                LOGGER.warn("[Bridge] context failed (logged once per session): {}", t.toString(), t);
            }
            return;
        }
        for (SocketAdapter adapter : ADAPTERS) {
            adapter.clientTick(ctx);
        }
    }

    private static void onChat(String plain) {
        if (plain == null || plain.isEmpty() || !plain.startsWith("[BOSS] Goldor: ") && !plain.startsWith("The Core ")) {
            return; // P3_START / CORE_OPEN are anchored on these
        }
        if (OdinCodec.P3_START.matcher(plain).matches()) {
            p3Active = true;
        } else if (OdinCodec.CORE_OPEN.matcher(plain).matches()) {
            // spec 3.3: Odin shuts its socket and clears every player's melody here
            p3Active = false;
            MelodyIntel.clear();
        }
    }

    private static BridgeContext context(Minecraft client, boolean inDungeon) {
        BridgeConfig cfg = BridgeConfig.getInstance();
        boolean anyOn = cfg.isEnabled() && (cfg.isDevonian() || cfg.isOdin());
        if (!anyOn || client.player == null || client.level == null) {
            return new BridgeContext(false, false, false, null, null, null, List.of(), null, null,
                    List.of(), false, runEpoch);
        }
        boolean active = InteropConfig.getInstance().isEnabled();
        boolean onHypixel = onHypixel(client);

        String selfName = null;
        UUID selfUuid = null;
        if (client.getUser() != null && client.getUser().getName() != null
                && client.getUser().getName().equals(client.player.getGameProfile().name())) {
            selfName = client.getUser().getName();
            selfUuid = client.getUser().getProfileId();
        }
        List<String> teammates = List.copyOf(PartyTracker.teammates());

        if (++serverCodeCounter >= SERVER_CODE_DIVISOR / TICK_DIVISOR || client.level != serverCodeLevel) {
            serverCodeCounter = 0;
            if (client.level != serverCodeLevel) {
                serverCodeLevel = client.level;
                serverCode = null;
            }
            String code = readServerCode(client);
            if (code != null) {
                serverCode = code;
            }
        }

        String partyHash = inDungeon && onHypixel ? devonianPartyHash(client, selfUuid, teammates) : null;

        List<PartyDataFeature.SelfFact> selfFacts = inDungeon && active && onHypixel && DEVONIAN.isReady()
                ? PartyDataFeature.selfFactSnapshot() : List.of();
        return new BridgeContext(active, onHypixel, inDungeon, DungeonState.getFloor(), selfName, selfUuid,
                teammates, partyHash, serverCode, selfFacts, p3Active, runEpoch);
    }

    /** hypixel.net only: p3sim has none of the identifiers these sockets group by, so it is excluded. */
    private static boolean onHypixel(Minecraft client) {
        ServerData server = client.getCurrentServer();
        return server != null && server.ip != null && server.ip.toLowerCase(Locale.ROOT).contains("hypixel.net");
    }

    /**
     * Devonian's party hash (spec 1.3), or null unless it can be computed EXACTLY: our UUID plus every party mate's, each
     * resolved from the player list. Unresolvable -> null -> do not connect. Hypixel's fake tab entries use version-2 UUIDs;
     * a real account is always version 4, so only those count.
     */
    static String devonianPartyHash(Minecraft client, UUID self, List<String> teammates) {
        ClientPacketListener connection = client.getConnection();
        if (self == null || connection == null || teammates.isEmpty() || teammates.size() > 4) {
            return null;
        }
        List<UUID> members = new ArrayList<>(teammates.size() + 1);
        members.add(self);
        for (String name : teammates) {
            PlayerInfo info = connection.getPlayerInfo(name);
            if (info == null || info.getProfile() == null) {
                return null;
            }
            UUID id = info.getProfile().id();
            if (id == null || id.version() != 4 || members.contains(id)) { // v4 only: Devonian's hash takes Mojang account ids
                return null;
            }
            members.add(id);
        }
        return DevonianCodec.partyHash(members);
    }

    /** The sidebar date line's server code, exactly the way Odin reads it: each scoreboard team's prefix + suffix, formatting stripped, through the shared regex. */
    private static String readServerCode(Minecraft client) {
        try {
            for (PlayerTeam team : client.level.getScoreboard().getPlayerTeams()) {
                String text = ChatFormatting.stripFormatting(team.getPlayerPrefix().getString() + team.getPlayerSuffix().getString());
                String code = OdinCodec.serverCode(text);
                if (code != null) {
                    return code;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ------------------------------------------------------------------ inbound (client thread)

    static void applyOnClientThread(Runnable action) {
        Minecraft.getInstance().execute(() -> {
            try {
                action.run();
            } catch (Throwable t) {
                // WARN the first time (DEBUG never reaches the log); later messages are still applied.
                if (!warnedInbound) {
                    warnedInbound = true;
                    LOGGER.warn("[Bridge] inbound failed (logged once per session): {}", t.toString(), t);
                }
            }
        });
    }

    /** Inbound facts are per-run facts: only while this client is itself in a real run with Interop on. */
    private static boolean acceptInbound() {
        return BridgeConfig.getInstance().isEnabled() && InteropConfig.getInstance().isEnabled()
                && DungeonState.isInDungeon() && !DungeonState.isSimOverrideActive();
    }

    /** The signed-in account's own UUID when it is the player in the world (as {@link #context} reads it), else null. */
    private static UUID selfUuid(Minecraft client) {
        if (client.player == null || client.getUser() == null || client.getUser().getName() == null
                || !client.getUser().getName().equals(client.player.getGameProfile().name())) {
            return null;
        }
        return client.getUser().getProfileId();
    }

    /**
     * Team check for a Devonian frame: Devonian's {@code RoomSecrets} carries no sender, so the frame counts only
     * if it came in on the group whose party hash is exactly this team's right now (self plus every current
     * teammate). A frame from a group left behind by a party change, or with no party, is dropped.
     */
    private static boolean devonianGroupIsTeam(String target) {
        Minecraft client = Minecraft.getInstance();
        List<String> teammates = List.copyOf(PartyTracker.teammates());
        if (target == null || teammates.isEmpty()) {
            return false;
        }
        String hash = devonianPartyHash(client, selfUuid(client), teammates);
        return hash != null && target.equals(DevonianAdapter.TARGET_PREFIX + hash);
    }

    static void applyDevonian(DevonianCodec.Message msg, String target) {
        if (!acceptInbound() || !devonianGroupIsTeam(target)) {
            return;
        }
        if (msg instanceof DevonianCodec.RoomSecrets rs) {
            String name = resolveDevonianRoom(rs.devonianRoomId());
            BridgeTables.Room known = BridgeTables.room(name);
            if (known == null || rs.total() != known.secrets()) {
                return; // unmapped id, ambiguous Blaze, or a total that disagrees with the room database
            }
            PartyInteropState.offerRoomSecrets(name, rs.found(), rs.total(), InteropSource.SOCKET, "Devonian");
        } else if (msg instanceof DevonianCodec.SecretTracker st) {
            String teammate = teammate(st.ign());
            if (teammate != null) {
                PartyInteropState.offerPlayerSecrets(teammate, st.secrets(), InteropSource.SOCKET);
            }
        }
    }

    /** Devonian id -> our room name; for the one id that covers two of ours (Blaze), whichever of the two our
     *  own map scan found this run - or null if neither/both (never a guess). */
    private static String resolveDevonianRoom(int devonianId) {
        List<BridgeTables.Room> rooms = BridgeTables.roomsForDevonianId(devonianId);
        if (rooms.size() == 1) {
            return rooms.get(0).name();
        }
        if (rooms.isEmpty()) {
            return null;
        }
        Set<String> onMap = new HashSet<>();
        DungeonLayout layout = DungeonLayout.current();
        for (int i = 0; i < layout.roomCount(); i++) {
            onMap.add(layout.name(i));
        }
        String match = null;
        for (BridgeTables.Room room : rooms) {
            if (onMap.contains(room.name())) {
                if (match != null) {
                    return null;
                }
                match = room.name();
            }
        }
        return match;
    }

    static void applyOdin(OdinCodec.Update update) {
        if (!acceptInbound() || !DungeonState.isF7OrM7()) {
            return;
        }
        // Odin has no authentication (spec 3.2): only names our own party list vouches for, never ourselves.
        String teammate = teammate(update.ign());
        if (teammate != null) {
            MelodyIntel.offer(teammate, update.type(), update.slot());
        }
    }

    /**
     * An Odin map sync frame (room entered / found secrets): from a current teammate only, never ourselves. A room our
     * own scan also has must match its tiles (as Odin requires), else the frame is dropped. Secrets go to
     * {@link PartyInteropState} (a count never goes down, and never above the room's maximum, checked in the codec);
     * the tiles go to {@link PartyRoomIntel}, which the live map draws as a reported room where it has none of its own.
     */
    static void applyOdinMap(OdinMapCodec.Frame frame) {
        String teammate = acceptInbound() ? teammate(frame.player()) : null;
        BridgeTables.Room known = teammate == null ? null : BridgeTables.room(frame.room());
        if (known == null) {
            return;
        }
        DungeonLayout layout = DungeonLayout.current();
        boolean ours = false;
        boolean same = false;
        for (int r = 0; r < layout.roomCount(); r++) {
            if (frame.room().equals(layout.name(r))) {
                ours = true;
                same |= sameTiles(layout.tiles(r), frame.tiles());
            }
        }
        if (ours && !same) {
            return;
        }
        PartyInteropState.Fact<PartyInteropState.RoomSecrets> held = PartyInteropState.roomSecrets(frame.room());
        if (frame.found() != null && (held == null || frame.found() >= held.value().found())) {
            PartyInteropState.offerRoomSecrets(frame.room(), frame.found(), known.secrets(), InteropSource.SOCKET, "Odin");
        }
        for (int t : frame.tiles()) {
            int col = t % OdinMapCodec.GRID * 2;
            int row = t / OdinMapCodec.GRID * 2;
            BlockPos at = DungeonLayout.cellCenter(col, row);
            PartyRoomIntel.offerRoom(frame.room(), at.getX(), at.getZ(), col, row, teammate);
        }
    }

    /** Our room's tile cells (11x11 grid, even cells are tiles) against a frame's sorted {@code z * 6 + x} tiles. */
    private static boolean sameTiles(int[] cells, int[] tiles) {
        if (cells.length != tiles.length) {
            return false;
        }
        int[] mine = new int[cells.length];
        for (int i = 0; i < cells.length; i++) {
            mine[i] = cells[i] / DungeonLayout.GRID / 2 * OdinMapCodec.GRID + cells[i] % DungeonLayout.GRID / 2;
        }
        java.util.Arrays.sort(mine);
        return java.util.Arrays.equals(mine, tiles);
    }

    /** @return the party list's spelling of this name if it is a current teammate (not us), else null. */
    private static String teammate(String ign) {
        if (ign == null) {
            return null;
        }
        for (String name : PartyTracker.teammates()) {
            if (name.equalsIgnoreCase(ign)) {
                return name;
            }
        }
        return null;
    }

    /** Case-preserving (unlike {@code PartyDataProtocol}'s reader, which lower-cases). */
    static String str(JsonObject o, String field) {
        JsonElement el = o == null ? null : o.get(field);
        return el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString() ? el.getAsString() : null;
    }

    static Integer integer(JsonObject o, String field) {
        JsonElement el = o == null ? null : o.get(field);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            double d = el.getAsDouble();
            return d == Math.rint(d) && Math.abs(d) <= 1_000_000 ? (int) d : null;
        } catch (Exception e) {
            return null;
        }
    }
}
