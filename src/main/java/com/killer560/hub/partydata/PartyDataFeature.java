package com.killer560.hub.partydata;

import com.killer560.hub.autoclear.ClearHooks;
import com.killer560.hub.autosecret.PartyLoopPlan;
import com.killer560.hub.util.FeatureGuard;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.interop.InteropConfig;
import com.killer560.hub.interop.InteropSource;
import com.killer560.hub.interop.PartyInteropState;
import com.killer560.hub.livemap.DungeonLayout;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.relay.RelayClient;
import com.killer560.hub.relay.RelayListener;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.witherdragons.WitherDragon;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

/**
 * Shares dungeon facts THIS client already worked out with the rest of the party over
 * {@code killer560s-mod-relay}, and folds in what a party mate's copy of this mod sends back - the same kind
 * of data the reference ({@code RoomSecrets[cur/total, roomId]}, {@code SecretTracker[name, n]}) and the reference
 * (rooms/doors discovered, mimic/prince/bat/M7 dragon events) already share over their own party sockets,
 * now shared over ours. Wire format: {@code killer560s-mod-relay/PROTOCOL.md}'s {@code dg.v1.*} keys, built
 * and parsed by {@link PartyDataProtocol}.
 * <p>
 * <b>Publish.</b> Nothing here re-derives a single fact from a raw packet or chat line. Every outgoing packet
 * is read straight out of somewhere that already worked it out:
 * <ul>
 * <li>Flags, run counters and per-room secrets - {@link PartyInteropState}'s own SELF-sourced facts (written
 * by {@link com.killer560.hub.interop.SelfDerivation} and {@code ScoreCalculatorFeature}). This class only
 * watches for a SELF fact appearing or changing and relays it on; it never calls {@code offerXxx} for these.</li>
 * <li>M7 dragon spawn/alive events - {@link WitherDragon}'s own public {@code state()}/{@code timesSpawned()},
 * which {@code WitherDragonsFeature} already maintains from Hypixel's flame-particle burst and dragon
 * entities. Read-only: nothing here touches {@code WitherDragonsFeature}. A transition is also offered into
 * {@link PartyInteropState} with {@link InteropSource#SELF} so the Interop tab shows it too - that offer was
 * simply never wired up before this feature (nothing called
 * {@link PartyInteropState#offerDragonSpawn} at all), not something this feature invented.</li>
 * <li>Rooms and doors - {@link DungeonLayout#current()}, this client's own map scan. Sent once per
 * grid cell, the moment that cell resolves to a named room or a door, never re-derived from world blocks
 * directly.</li>
 * <li>Your own secret count for the run ({@code dg.v1.playerSecrets}, only the number) - the SELF fact
 * {@link com.killer560.hub.interop.SelfDerivation} reads off the end-of-run Stats block. Run Stats shows the ones
 * teammates send.</li>
 * </ul>
 * <p>
 * <b>Consume.</b> Every inbound packet is checked against {@link PartyDataProtocol}'s strict schema (known
 * key, correct types, sane ranges) before it touches anything, and only while connected to a {@code party:}
 * room (never a {@code lobby:} one - dungeon facts are for your actual party, not everyone sharing your
 * Hypixel instance) and while this client is itself in a dungeon. Accepted facts go into
 * {@link PartyInteropState} with {@link InteropSource#RELAY} and the relay-verified sender name; rooms,
 * doors and per-player secrets have no existing home there, so they land in {@link PartyRoomIntel} instead -
 * see that class's doc for exactly what {@code livemap} would need to actually place a party mate's room on
 * this client's own map.
 * <p>
 * <b>Gating.</b> Publishing needs {@link PartyDataConfig#isShareEnabled()} (this feature's own toggle),
 * {@link InteropConfig#isEnabled()} + {@link InteropConfig#isRelayData()} (nobody would accept it otherwise),
 * and a live {@code party:} relay connection - which today only {@code ModChatFeature} ever opens (see its
 * class doc). If Mod Chat is off, the relay never connects and this feature does nothing at all, by design -
 * see {@link PartyDataConfig}'s class doc on why the setting's default depends on exactly this.
 */
public final class PartyDataFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-partydata");

    /** Scans PartyInteropState/the map/the dragons at ~2 Hz - matches LocalModBridge's poll rate; none of
     *  this changes faster than that. */
    private static final int SCAN_TICKS = 10;
    private static final int MAX_QUEUE = 64;

    private static boolean wasInDungeon = false;
    private static int tickCounter = 0;

    // ---- outgoing dedupe (reset per run): SelfFact id -> the payload JSON last queued for it ----
    private static final Map<String, String> SENT = new HashMap<>();
    private static final Map<WitherDragon, WitherDragon.State> LAST_DRAGON_STATE = new EnumMap<>(WitherDragon.class);

    // ---- outgoing rate limit: conservative next to the relay's own 20-burst/4-per-sec bucket ----
    private static final LinkedList<JsonObject> QUEUE = new LinkedList<>();
    private static double tokens = 8.0;
    private static long lastRefillMs = System.currentTimeMillis();

    // ---- per-run packet counters by kind (no names, no contents), logged once when the run ends ----
    private static final Map<String, int[]> PACKETS_IN = new java.util.TreeMap<>();
    private static final Map<String, int[]> PACKETS_OUT = new java.util.TreeMap<>();
    private static int packetsRejected;

    private PartyDataFeature() {
    }

    private static void count(Map<String, int[]> by, String key) {
        if (key.length() <= 24 && (by.size() < 16 || by.containsKey(key))) {
            by.computeIfAbsent(key, k -> new int[1])[0]++;
        }
    }

    private static String counts(Map<String, int[]> by) {
        StringBuilder sb = new StringBuilder();
        by.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : ", ").append(k).append('=').append(v[0]));
        return sb.isEmpty() ? "none" : sb.toString();
    }

    public static void register() {
        RelayClient.addListener(new Listener());
        if (com.killer560.hub.modules.Modules.installed("lib-dungeon")) {
            LiveMapFeature.addScanConsumer("PartyData", PartyDataFeature::publishActive);
        }
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PartyDataFeature", client -> tick()));
        LOGGER.info("[PartyData] Registered");
    }

    /** Drops every per-run party report and send memory: a dungeon entered or left, or the live map's grid reset (a world
     *  change that keeps isInDungeon true, e.g. a transfer into a second dungeon, must not carry the first one's rooms). */
    public static void resetRun() {
        SENT.clear();
        LAST_DRAGON_STATE.clear();
        QUEUE.clear();
        PartyRoomIntel.reset();
        if (LOOP) {
            ClearHooks.partyLoopReset.run();
        }
        loopSentMs = 0;
        loopSentTasks = "";
        loopOpen = false;
    }

    private static void tick() {
        boolean inDungeon = DungeonState.isInDungeon();
        if (inDungeon != wasInDungeon) {
            wasInDungeon = inDungeon;
            if (!inDungeon && (!PACKETS_IN.isEmpty() || !PACKETS_OUT.isEmpty() || packetsRejected > 0)) {
                LOGGER.info("[PartyData] run ended: packets in {} (rejected {}), out {}",
                        counts(PACKETS_IN), packetsRejected, counts(PACKETS_OUT));
            }
            PACKETS_IN.clear();
            PACKETS_OUT.clear();
            packetsRejected = 0;
            resetRun();
        }
        drainQueue();
        if (!inDungeon || !(publishActive() || melodyPublishActive() || loopPublishActive())) return;
        if (++tickCounter < SCAN_TICKS) return;
        tickCounter = 0;
        noteDragonTransitions();
        publishSnapshot();
        publishLoop();
    }

    /** The party loop: Dungeons Autopilot is on (or its last "done" is still to go out) and a party room, whatever the other
     *  sharing switches say. */
    private static boolean loopPublishActive() {
        return LOOP && (loopOpen || ClearHooks.partyLoopOn.getAsBoolean()) && inPartyRoom();
    }

    private static long loopSentMs;
    private static String loopSentTasks = "";
    /** The last state sent was a running Autopilot's: once it is switched off, one "done" gives its rooms back. */
    private static boolean loopOpen;

    /** His pilot state: a new task or phase at once, a step into another map cell at most every 2 s (each one took a token
     *  from the facts behind it), and at least every 5 s (a member not heard from for 12 s is dropped). */
    private static void publishLoop() {
        if (!loopPublishActive()) {
            return;
        }
        PartyLoopPlan.Member self = ClearHooks.partyLoopSelf.get();
        if (self == null) {
            return;
        }
        JsonObject payload = PartyDataProtocol.loopPayload(self);
        String json = payload.toString();
        JsonObject noCell = payload.deepCopy();
        noCell.remove("cell");
        String tasks = noCell.toString();
        long now = System.currentTimeMillis();
        long wait = json.equals(SENT.get("loop")) ? 5_000L : tasks.equals(loopSentTasks) ? 2_000L : 0L;
        if (now - loopSentMs >= wait && enqueue(KEY_LOOP, payload)) {
            SENT.put("loop", json);
            loopSentTasks = tasks;
            loopSentMs = now;
        }
    }

    /** Whether a queued packet may still go out: the loop only with the Autopilot, Team Melody on its own switch, the rest on all. */
    private static boolean mayPublish(String key, boolean all) {
        if (KEY_LOOP.equals(key)) {
            return loopPublishActive();
        }
        return all || KEY_MELODY.equals(key);
    }

    /** Everything publishing needs, besides "we found something new to say" - see the class doc. */
    private static boolean publishActive() {
        if (!PartyDataConfig.getInstance().isShareEnabled()) return false;
        InteropConfig cfg = InteropConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isRelayData()) return false;
        return inPartyRoom();
    }

    private static final boolean MELODY = com.killer560.hub.modules.Modules.installed("melody");
    /** The party loop's hooks are the automation library's. */
    private static final boolean LOOP = com.killer560.hub.modules.Modules.installed("lib-auto");

    /** Team Melody shares by default whatever the other sharing settings say (killer560, 2026-11-01: "by default make sure
     *  it shares no matter what setting on or off"): only its own Share My Progress (on by default) and a party room. */
    private static boolean melodyPublishActive() {
        return MELODY && com.killer560.hub.melody.MelodyHudConfig.getInstance().isShareProgress() && inPartyRoom();
    }

    private static boolean inPartyRoom() { return RelayClient.isConnected() && RelayClient.room().startsWith("party:"); }

    // ------------------------------------------------------------------ publish: what we know ourselves

    /** Wire keys, public so {@code com.killer560.hub.bridge} (the Cross-Mod Bridge) can tell facts apart
     *  without reaching into the package-private {@link PartyDataProtocol}. */
    public static final String KEY_FLAG = PartyDataProtocol.KEY_FLAG;
    public static final String KEY_COUNTER = PartyDataProtocol.KEY_COUNTER;
    public static final String KEY_ROOM_SECRETS = PartyDataProtocol.KEY_ROOM_SECRETS;
    public static final String KEY_ROOM = PartyDataProtocol.KEY_ROOM;
    public static final String KEY_DOOR = PartyDataProtocol.KEY_DOOR;
    public static final String KEY_DRAGON = PartyDataProtocol.KEY_DRAGON;
    public static final String KEY_MELODY = PartyDataProtocol.KEY_MELODY;
    public static final String KEY_LOOP = PartyDataProtocol.KEY_LOOP;

    /**
     * One fact this client worked out itself, already in {@code dg.v1.*} wire form. {@code id} names WHICH
     * fact it is (e.g. {@code flag:mimic}, {@code roomSecrets:Water Board}, {@code door:37}) so a consumer can
     * de-duplicate on "same id, same payload" without knowing the schema.
     */
    public record SelfFact(String key, String id, JsonObject payload) {
    }

    /**
     * Every SELF fact this feature publishes, as of right now - the single source of truth for "what do we
     * know ourselves", shared by the relay publisher below and by the Cross-Mod Bridge
     * ({@code com.killer560.hub.bridge}), which translates the same list into the
     * format instead of re-deriving any of it. Pure read, no side effects, no dedupe - callers keep their own
     * "already sent" state. Client thread only ({@link DungeonLayout#current()}).
     * <p>
     * Sources, unchanged from before this was factored out: {@link PartyInteropState}'s SELF-sourced flags,
     * counters and room secrets; {@link WitherDragon}'s public state (a SPAWNING or ALIVE dragon, with its spawn
     * count in the id so each new spawn is a new fact); and {@link DungeonLayout#current()}'s named rooms and
     * doors.
     */
    public static List<SelfFact> selfFactSnapshot() {
        List<SelfFact> out = new ArrayList<>();
        for (PartyInteropState.Flag flag : PartyInteropState.Flag.values()) {
            PartyInteropState.Fact<Boolean> fact = PartyInteropState.flagFact(flag);
            if (fact != null && fact.source() == InteropSource.SELF) {
                String wire = PartyDataProtocol.wireName(flag);
                out.add(new SelfFact(KEY_FLAG, "flag:" + wire, PartyDataProtocol.flagPayload(wire)));
            }
        }
        for (PartyInteropState.Counter counter : PartyInteropState.Counter.values()) {
            PartyInteropState.Fact<Integer> fact = PartyInteropState.counterFact(counter);
            if (fact != null && fact.source() == InteropSource.SELF) {
                String wire = PartyDataProtocol.wireName(counter);
                out.add(new SelfFact(KEY_COUNTER, "counter:" + wire,
                        PartyDataProtocol.counterPayload(wire, fact.value())));
            }
        }
        for (Map.Entry<String, PartyInteropState.Fact<PartyInteropState.RoomSecrets>> entry
                : PartyInteropState.roomSnapshot().entrySet()) {
            PartyInteropState.Fact<PartyInteropState.RoomSecrets> fact = entry.getValue();
            if (fact.source() == InteropSource.SELF) {
                out.add(new SelfFact(KEY_ROOM_SECRETS, "roomSecrets:" + entry.getKey(),
                        PartyDataProtocol.roomSecretsPayload(entry.getKey(), fact.value().found(), fact.value().total())));
            }
        }
        PartyInteropState.Fact<Integer> own = PartyInteropState.ownSecrets();
        if (own != null) {
            out.add(new SelfFact(PartyDataProtocol.KEY_PLAYER_SECRETS, "playerSecrets",
                    PartyDataProtocol.playerSecretsPayload(own.value())));
        }
        for (WitherDragon d : WitherDragon.values()) {
            WitherDragon.State state = d.state();
            if (state != WitherDragon.State.SPAWNING && state != WitherDragon.State.ALIVE) continue;
            String colour = d.colourName.toLowerCase(java.util.Locale.ROOT);
            String event = state == WitherDragon.State.SPAWNING ? "spawning" : "alive";
            // timesSpawned only ticks up on ALIVE (WitherDragonsFeature), so ids run "spawning:n", "alive:n+1",
            // then the next spawn's "spawning:n+1" - every real transition gets its own id, i.e. exactly the
            // edges the old scanDragons() sent.
            out.add(new SelfFact(KEY_DRAGON, "dragon:" + colour + ":" + event + ":" + d.timesSpawned(),
                    PartyDataProtocol.dragonPayload(colour, event)));
        }
        DungeonLayout layout = DungeonLayout.current();
        for (int room = 0; room < layout.roomCount(); room++) {
            String name = layout.name(room);
            if (name == null || name.isBlank() || "Unknown".equals(name)) continue;
            int col = Math.round(layout.labelGX(room));
            int row = Math.round(layout.labelGZ(room));
            if (col < 0 || col >= DungeonLayout.GRID || row < 0 || row >= DungeonLayout.GRID) continue;
            BlockPos centre = DungeonLayout.cellCenter(row * DungeonLayout.GRID + col);
            out.add(new SelfFact(KEY_ROOM, "room:" + room + ":" + name,
                    PartyDataProtocol.roomPayload(name, centre.getX(), centre.getZ(), col, row)));
        }
        for (int idx = 0; idx < DungeonLayout.GRID * DungeonLayout.GRID; idx++) {
            if (!layout.isDoor(idx)) continue;
            String type = PartyDataProtocol.doorTypeWireName(layout.doorType(idx));
            if (type == null) continue;
            BlockPos pos = DungeonLayout.doorBlock(idx);
            out.add(new SelfFact(KEY_DOOR, "door:" + idx,
                    PartyDataProtocol.doorPayload(pos.getX(), pos.getZ(), idx % DungeonLayout.GRID,
                            idx / DungeonLayout.GRID, type)));
        }
        // Melody (2026-09-21, com.killer560.hub.melody): our own read-only tracker's own reading of our own
        // open terminal, gated by its own "Share My Progress" toggle on top of this feature's master one -
        // unlike every other fact above, sharing your live terminal clicks is more exposing than passive
        // room/door/flag data, so it gets its own opt-in rather than riding the master toggle alone.
        if (MELODY && com.killer560.hub.melody.MelodyHudConfig.getInstance().isShareProgress()) {
            com.killer560.hub.melody.MelodyTrackerFeature.SelfMelody self =
                    com.killer560.hub.melody.MelodyTrackerFeature.selfSnapshot();
            if (self != null) {
                if (self.clayRow() >= com.killer560.hub.bridge.BridgeTables.MELODY_MIN_CLAY_ROW
                        && self.clayRow() <= com.killer560.hub.bridge.BridgeTables.MELODY_MAX_CLAY_ROW) {
                    out.add(new SelfFact(KEY_MELODY, "melody:clay", PartyDataProtocol.melodyPayload(
                            com.killer560.hub.bridge.BridgeTables.MELODY_TYPE_CLAY, self.clayRow())));
                }
                if (self.target() >= com.killer560.hub.bridge.BridgeTables.MELODY_MIN_COLUMN
                        && self.target() <= com.killer560.hub.bridge.BridgeTables.MELODY_MAX_COLUMN) {
                    out.add(new SelfFact(KEY_MELODY, "melody:target", PartyDataProtocol.melodyPayload(
                            com.killer560.hub.bridge.BridgeTables.MELODY_TYPE_PURPLE, self.target())));
                }
                if (self.current() >= com.killer560.hub.bridge.BridgeTables.MELODY_MIN_COLUMN
                        && self.current() <= com.killer560.hub.bridge.BridgeTables.MELODY_MAX_COLUMN) {
                    out.add(new SelfFact(KEY_MELODY, "melody:current", PartyDataProtocol.melodyPayload(
                            com.killer560.hub.bridge.BridgeTables.MELODY_TYPE_PANE, self.current())));
                }
            }
            // Finished (2026-11-01): teammates show 100% instead of the last row forever. The id carries the finish time, so a
            // second Melody in the same run is a new fact.
            long doneAt = MELODY ? com.killer560.hub.melody.MelodyTrackerFeature.selfDoneAtMs() : 0L;
            if (doneAt > 0 && System.currentTimeMillis() - doneAt <= com.killer560.hub.bridge.MelodyIntel.STALE_MS) {
                out.add(new SelfFact(KEY_MELODY, "melody:done:" + doneAt, PartyDataProtocol.melodyPayload(
                        com.killer560.hub.bridge.BridgeTables.MELODY_TYPE_DONE, 0)));
            }
        }
        return out;
    }

    /** Queues every fact in {@link #selfFactSnapshot()} whose payload differs from what was last queued for
     *  its id this run. A fact is only marked sent once {@link #enqueue} accepts it. */
    private static void publishSnapshot() {
        boolean all = publishActive();
        for (SelfFact fact : selfFactSnapshot()) {
            if (!all && !KEY_MELODY.equals(fact.key())) {
                // Party Dungeon Data or the relay data switch is off: only Team Melody goes out.
                continue;
            }
            String json = fact.payload().toString();
            if (json.equals(SENT.get(fact.id()))) continue;
            if (enqueue(fact.key(), fact.payload())) {
                SENT.put(fact.id(), json);
            }
        }
    }

    /** The one side effect the old per-type dragon scan had: a transition is also offered into
     *  {@link PartyInteropState} as SELF so the Interop tab shows it. Same edge logic as before, minus the send
     *  (which now comes from {@link #selfFactSnapshot()} like every other fact). */
    private static void noteDragonTransitions() {
        for (WitherDragon d : WitherDragon.values()) {
            WitherDragon.State state = d.state();
            WitherDragon.State last = LAST_DRAGON_STATE.get(d);
            if (state == last) continue;
            LAST_DRAGON_STATE.put(d, state); // track DEAD too, so the next SPAWNING is still an edge
            if (state == WitherDragon.State.SPAWNING || state == WitherDragon.State.ALIVE) {
                // Never called anywhere before this feature - see the class doc's dragon bullet.
                PartyInteropState.offerDragonSpawn(d.colourName.toLowerCase(java.util.Locale.ROOT),
                        InteropSource.SELF, null);
            }
        }
    }

    // ------------------------------------------------------------------ publish: send queue

    /** What goes out first: his pilot's state (0), then what changes as the run is played (1), then the map's rooms and
     *  doors (2), which fill the queue at the run's start and take it ~30 s to send. */
    private static int rank(String key) {
        return KEY_LOOP.equals(key) ? 0 : KEY_ROOM.equals(key) || KEY_DOOR.equals(key) ? 2 : 1;
    }

    /** Queued in {@link #rank} order; a pilot state still waiting is replaced by the new one.
     *  @return true if the packet was queued (i.e. will be sent) - callers only mark a fact "sent" once this
     *  returns true, so a full queue does not silently drop a dedupe entry for a fact that never went out. */
    private static boolean enqueue(String key, JsonObject payload) {
        int rank = rank(key);
        if (rank == 0) {
            QUEUE.removeIf(p -> KEY_LOOP.equals(p.get("key").getAsString()));
        } else if (QUEUE.size() >= (rank == 1 ? 2 * MAX_QUEUE : MAX_QUEUE)) {
            com.killer560.hub.util.EventRing.party(2, key, QUEUE.size(), 0);
            return false;
        }
        JsonObject packet = new JsonObject();
        packet.addProperty("key", key);
        packet.addProperty("at", System.currentTimeMillis());
        com.killer560.hub.util.EventRing.party(0, key, QUEUE.size() + 1, 0);
        packet.add("payload", payload);
        int at = QUEUE.size();
        while (at > 0 && rank(QUEUE.get(at - 1).get("key").getAsString()) > rank) {
            at--;
        }
        QUEUE.add(at, packet);
        return true;
    }

    private static void drainQueue() {
        if (QUEUE.isEmpty()) return;
        refillTokens();
        while (!QUEUE.isEmpty() && tokens >= 1.0) {
            boolean all = publishActive();
            if (!all && !melodyPublishActive() && !loopPublishActive()) {
                // Sharing (or the relay connection) turned off mid-run - drop what's queued rather than
                // send it the moment it turns back on with a stale run's facts.
                QUEUE.clear();
                return;
            }
            JsonObject packet = QUEUE.poll();
            String key = packet.get("key").getAsString();
            if (!mayPublish(key, all)) {
                // Only Team Melody is shared with the other data switches off (2026-11-01: "no matter what setting"). This
                // check used to clear the whole queue, Melody included, so with Party Dungeon Data or relay data off
                // publishSnapshot queued the board and it was dropped here every time (testkit 1102-boss-melody-relay).
                continue;
            }
            JsonElement payload = packet.get("payload");
            if (RelayClient.sendData(key, payload)) {
                com.killer560.hub.util.EventRing.party(1, key, QUEUE.size(), System.currentTimeMillis() - packet.get("at").getAsLong());
                tokens -= 1.0;
                count(PACKETS_OUT, key);
                if (KEY_LOOP.equals(key)) {
                    loopOpen = !PartyLoopPlan.DONE.equals(payload.getAsJsonObject().get("phase").getAsString());
                }
            } else {
                // Not actually connected after all (e.g. dropped between the gate check and here) - stop
                // for this tick rather than spin through the rest of the queue failing the same way.
                QUEUE.addFirst(packet);
                return;
            }
        }
    }

    private static void refillTokens() {
        long now = System.currentTimeMillis();
        double elapsedSec = Math.max(0, now - lastRefillMs) / 1000.0;
        lastRefillMs = now;
        tokens = Math.min(8.0, tokens + elapsedSec * 2.0); // 2/sec refill, well under the relay's 4/sec
    }


    private static final class Listener implements RelayListener {
        @Override
        public void onData(String from, String key, JsonElement value) {
            if (key == null || from == null || from.isBlank()) return;
            Minecraft.getInstance().execute(() -> handleData(from, key, value));
        }
    }

    private static void handleData(String from, String key, JsonElement value) {
        com.killer560.hub.util.EventRing.party(3, key, 0, 0);
        InteropConfig cfg = InteropConfig.getInstance();
        // Team Melody is received whatever the relay data switches say, like it is sent (2026-11-01).
        boolean melody = PartyDataProtocol.KEY_MELODY.equals(key);
        // The party loop is received only while the Autopilot is on (PartyLoop.offer checks it), like it is sent.
        boolean own = melody || PartyDataProtocol.KEY_LOOP.equals(key);
        if ((!own && (!cfg.isEnabled() || !cfg.isRelayData())) || !DungeonState.isInDungeon()) {
            packetsRejected++;
            return;
        }
        // The relay only ever delivers a packet to sockets already in the room it broadcasts to, so being
        // here already proves the sender shares our room - this is a second, cheap check that the room
        // itself is a party (never a lobby-wide) one, per the class doc.
        if (!inPartyRoom()) {
            packetsRejected++;
            return;
        }
        // The relay lets only the players on the party's name list into its room, but until a member shows that list the
        // room is open to anyone who knows the names. So the relay's verified sender must also be on HIS team as this
        // client knows it (Hypixel's party list or the dungeon tab list), or the packet is dropped. The relay's own
        // "online" list is not used: it lists whoever joined the room, an intruder included.
        // Without the Party Commands module only the party list counts.
        if (!(com.killer560.hub.modules.Modules.installed("partycommands")
                ? com.killer560.hub.partycommands.PartyCommandsFeature.isTeammate(from)
                : com.killer560.hub.leapmenu.PartyTracker.teammates().stream().anyMatch(n -> n.equalsIgnoreCase(from)))) {
            packetsRejected++;
            return;
        }
        count(PACKETS_IN, key);
        switch (key) {
            case PartyDataProtocol.KEY_FLAG -> {
                PartyInteropState.Flag flag = PartyDataProtocol.readFlag(value);
                if (flag != null) {
                    PartyInteropState.offerFlag(flag, InteropSource.RELAY, from);
                }
            }
            case PartyDataProtocol.KEY_COUNTER -> {
                PartyInteropState.Counter counter = PartyDataProtocol.readCounterName(value);
                int v = PartyDataProtocol.readCounterValue(value);
                if (counter != null && v >= 0) {
                    PartyInteropState.offerCounter(counter, v, InteropSource.RELAY, from);
                }
            }
            case PartyDataProtocol.KEY_ROOM_SECRETS -> {
                String room = PartyDataProtocol.readRoomName(value);
                int found = PartyDataProtocol.readFound(value);
                int total = PartyDataProtocol.readTotal(value);
                if (room != null && found >= 0 && total != -2) {
                    PartyInteropState.offerRoomSecrets(room, found, total, InteropSource.RELAY, from);
                }
            }
            case PartyDataProtocol.KEY_ROOM -> {
                PartyDataProtocol.RoomFields fields = PartyDataProtocol.readRoom(value);
                if (fields != null) {
                    PartyRoomIntel.offerRoom(fields.name(), fields.x(), fields.z(), fields.col(), fields.row(), from);
                }
            }
            case PartyDataProtocol.KEY_DOOR -> {
                PartyDataProtocol.DoorFields fields = PartyDataProtocol.readDoor(value);
                if (fields != null) {
                    PartyRoomIntel.offerDoor(fields.x(), fields.z(), fields.col(), fields.row(), fields.type(), from);
                }
            }
            case PartyDataProtocol.KEY_DRAGON -> {
                String colour = PartyDataProtocol.readDragonColour(value);
                String event = PartyDataProtocol.readDragonEvent(value);
                if (colour != null && event != null) {
                    PartyInteropState.offerDragonSpawn(colour, InteropSource.RELAY, from);
                }
            }
            case PartyDataProtocol.KEY_PLAYER_SECRETS -> {
                int secrets = PartyDataProtocol.readPlayerSecrets(value);
                if (secrets >= 0) {
                    PartyInteropState.offerPlayerSecrets(from, secrets, InteropSource.RELAY);
                }
            }
            case PartyDataProtocol.KEY_MELODY -> {
                // Same store BridgeFeature.applyOdin already writes teammates' Odin-sourced progress into -
                // one place for the Team Melody HUD regardless of which of our own users' Melody state came
                // from. "from" is the relay-verified sender, never a claimed field in the payload.
                Integer type = PartyDataProtocol.readMelodyType(value);
                if (type != null) {
                    int slot = PartyDataProtocol.readMelodySlot(value, type);
                    if (slot >= 0) {
                        com.killer560.hub.bridge.MelodyIntel.offer(from, type, slot);
                    }
                }
            }
            case PartyDataProtocol.KEY_LOOP -> {
                if (LOOP) {
                    ClearHooks.partyLoopOffer.accept(PartyDataProtocol.readLoop(from, value));
                }
            }
            default -> {
                // Unknown key (older/newer protocol version, or a foreign client) - ignored, not logged, so
                // a party with a mismatched build doesn't spam warnings every packet.
            }
        }
    }
}
