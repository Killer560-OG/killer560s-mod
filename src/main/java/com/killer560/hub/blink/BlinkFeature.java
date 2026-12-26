package com.killer560.hub.blink;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ServerCorrections;
import com.killer560.hub.util.SkyblockGate;
import io.netty.channel.ChannelFutureListener;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Blink (cheat build only): while a hold is on, every packet this client sends is kept back in order and on release
 * all go out together, like a lag spike; nothing is reordered or invented.
 *
 * <p><b>Where.</b> {@code mixin/BlinkConnectionMixin} sits at the head of {@code Connection.send}, below every feature's
 * own send tap, so only the wire is late. Only the client's own serverbound connection is held.
 *
 * <p><b>How long.</b> A hold is counted in client ticks (one held {@code ServerboundClientTickEndPacket}). At
 * {@link BlinkConfig#getHoldTicks()} it is released at the next tick boundary and the key must come up before the next
 * one; bursts are whole ticks. A hold with no tick-ends is released after {@link #MAX_HOLD_MS}, one past
 * {@link #MAX_HELD_PACKETS} at once.
 *
 * <p><b>The server's word is final.</b> A server teleport while holding (etherwarp, leap, pearl) is held through:
 * what was held goes out in order, then the confirm and landing move go live and the hold restarts from the landing.
 * A teleport back to where the hold started is the server refusing the blink: all is released ahead of the setback's
 * accept and reported through {@link ServerCorrections}. A world change or configuration switch releases everything in
 * order; a disconnect drops the queue. After either the blink is off until pressed again.
 *
 * <p><b>Nothing is written.</b> Position, velocity, rotation and input are never touched. Other features can drive a
 * hold through {@link #begin} / {@link #release}.
 */
public final class BlinkFeature {

    /** A hold that sends no tick-end at all (the game frozen, a world loading) is released after this long. */
    public static final long MAX_HOLD_MS = 15_000L;
    /** A hold is released at once when it grows past this many packets. */
    public static final int MAX_HELD_PACKETS = 8192;
    /** A position packet this many ticks after a release, moving him more than {@link #RUBBERBAND_BLOCKS}, is reported. */
    private static final int RUBBERBAND_WATCH_TICKS = 40;
    private static final double RUBBERBAND_BLOCKS = 0.5;

    /** Test hook: stands in for the Blink key (a harness key press never reaches the GLFW poll). Null in play. */
    public static volatile Boolean keyHeldForTest;

    private record Held(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
    }

    private static final Object LOCK = new Object();
    private static final ArrayDeque<Held> queue = new ArrayDeque<>();
    /** The connection the current hold belongs to; only its packets are held. */
    private static Connection holdConnection;
    private static volatile boolean holding;
    private static int heldTicks;
    private static int heldMoves;
    private static long holdStartMs;
    private static String holdOwner = "";

    /** What the key (or a caller of {@link #begin}) asks for; the tick turns it into holds. */
    private static boolean wanted;
    /** Who asked: "key" for the player, or the feature name passed to {@link #begin}. */
    private static String wantedBy = "key";
    /** Hold mode only: the limit released the hold while the key was still down; wait for the key to come up. */
    private static boolean holdLatched;
    private static boolean keyWasDown;

    /** Hold Ticks, cut on Hypixel to one more than Charge's bank there: both then leave the same 900 ms between ticks. */
    static int holdLimit(BlinkConfig cfg) {
        int t = cfg.getHoldTicks();
        return BlinkCharge.onHypixel() ? Math.min(t, BlinkCharge.HYPIXEL_MAX_TICKS + 1) : t;
    }

    /** Where the server last heard he was (the last move packet that actually left), for the box. */
    private static volatile Vec3 serverPos;
    /** Where the server had him when the current (or last) hold started: a teleport back here is the server refusing it. */
    private static volatile Vec3 holdStartServerPos;
    /** Teleports held through, and holds the server refused (set back to where they started), for the testkit and log. */
    private static long teleportsHeld;
    private static long refused;
    /** Frames the HUD line and the server box were actually drawn, and why the box last was not (diagnostics). */
    static volatile long hudFrames;
    static volatile long boxFrames;
    /** Frames the charge landing box was drawn (diagnostics). */
    static volatile long landingFrames;
    static volatile String boxSkip = "never asked";
    private static int ticksSinceRelease = Integer.MAX_VALUE;

    /** Totals since the game started, for the testkit and the log. */
    private static long releasedHolds;
    private static long releasedPackets;
    private static int longestHoldTicks;
    private static int lastHoldTicks;
    private static int lastHoldPackets;

    private BlinkFeature() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("BlinkFeature.tick", BlinkFeature::tick));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> onDisconnect());
        com.killer560.hub.hud.HudElementRegistry.register(new BlinkHud());
        BlinkRender.register();
    }

    /**
     * {@code mixin/BlinkConnectionMixin}, at the head of {@code Connection.send(Packet, listener, flush)} on any thread.
     * Returns true when the packet was kept back (the mixin then cancels the send).
     */
    public static boolean onSend(Connection connection, Packet<?> packet, ChannelFutureListener listener, boolean flush) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || packet == null) {
            return false;
        }
        // A look a banked Charge tick took with it rides on the next move, held or not.
        if (BlinkCharge.carryOwedLook(connection, packet, listener, flush)) {
            return true;
        }
        if (!holding) {
            // A released burst is sent as it was held, past Charge's hook (which would bank tick-ends and reorder answers).
            if (releasingThread != Thread.currentThread()
                    && BlinkCharge.onSend(connection, packet, listener, flush)) {
                return true;
            }
            noteSent(connection, packet);
            return false;
        }
        synchronized (LOCK) {
            if (!holding || connection != holdConnection || releasingThread == Thread.currentThread()) {
                noteSent(connection, packet);
                return false;
            }
            if (passTeleport != 0 && (passTeleport == 1
                    ? packet instanceof net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket
                    : packet instanceof ServerboundMovePlayerPacket)) {
                // A teleport's confirm (1) and vanilla's landing move right behind it (2) go live, then the hold goes on.
                passTeleport = passTeleport == 1 ? 2 : 0;
                noteSent(connection, packet);
                return false;
            }
            // Nothing releases a hold but the key; hits, digs and item uses are held too. Menu clicks go out now: they
            // do not depend on where he stands.
            if (isMenuClick(packet) && !clicksJoinHold) {
                clicksLive++;
                return false;
            }
            queue.addLast(new Held(packet, listener, flush));
            if (packet instanceof ServerboundClientTickEndPacket) {
                heldTicks++;
            } else if (packet instanceof ServerboundMovePlayerPacket) {
                heldMoves++;
            }
            if (queue.size() > peakQueue) {
                peakQueue = queue.size();
            }
            if (queue.size() >= MAX_HELD_PACKETS) {
                // Released right here, this packet included; Hold mode waits for the key to come up before restarting.
                releaseLocked("packet limit", false);
                holdLatched = true;
                wanted = false;
            }
            return true;
        }
    }

    private static long clicksLive;
    /** A teleport while holding: 1 = its confirm passes next, 2 = then the landing move; reset at the next tick start. */
    private static int passTeleport;
    /** The thread sending a released burst right now: its sends skip Charge's hook. */
    private static volatile Thread releasingThread;
    private static long clicksAtStart;
    /** The largest the held queue has been (the testkit's leak check and {@code /blink debug}). */
    private static int peakQueue;
    /** Where the client was when the current (or last) hold started, for the release line's distance. */
    private static Vec3 holdStartClientPos;
    /** A hold was wanted and the Skyblock gate said no; logged once until the key comes up. */
    private static boolean gateRefusalLogged;

    public static int peakQueue() {
        return peakQueue;
    }

    /**
     * Inventory Walk's held clicks join the hold behind his still tick instead of going out live (GrimAC MultiActionsC).
     * Render thread, only around that send.
     */
    public static boolean clicksJoinHold;

    private static boolean isMenuClick(Packet<?> packet) {
        return packet instanceof net.minecraft.network.protocol.game.ServerboundContainerClickPacket
                || packet instanceof net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
    }

    public static long clicksLive() {
        return clicksLive;
    }

    /** A packet that really left: a move updates where the server thinks he is. */
    private static void noteSent(Connection connection, Packet<?> packet) {
        com.killer560.hub.invwalk.InventoryWalkFeature.noteLeft(packet);
        if (packet instanceof ServerboundClientTickEndPacket) {
            BlinkCharge.noteFlyingLeft();
        }
        if (connection.getSending() != PacketFlow.SERVERBOUND) {
            return;
        }
        if (!(packet instanceof ServerboundMovePlayerPacket move)) {
            return;
        }
        BlinkCharge.noteFlyingLeft();
        Vec3 was = serverPos;
        if (move.hasPosition()) {
            double bx = was == null ? 0 : was.x;
            double by = was == null ? 0 : was.y;
            double bz = was == null ? 0 : was.z;
            serverPos = new Vec3(move.getX(bx), move.getY(by), move.getZ(bz));
        }
    }

    static void tick(Minecraft client) {
        passTeleport = 0;
        if (ticksSinceRelease < Integer.MAX_VALUE) {
            ticksSinceRelease++;
        }
        BlinkConfig cfg = BlinkConfig.getInstance();
        ClientPacketListener listener = client.getConnection();
        if (client.player != null && client.level != null) {
            // Counted whether Blink is on or not, or a pending settle would delay the first hold after switching it on.
            tickSpawnWait(client);
        }
        // Multi Warps' Auto Charge is its own consent: with the card off only ITS charge ticks, no Hold and no keys.
        boolean autoOnly = com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && !cfg.isEnabled() && listener != null
                && (BlinkCharge.autoCharging()
                || com.killer560.hub.zpew.ZeroPingEtherwarpConfig.getInstance().wantsAutoCharge());
        if (autoOnly) {
            wanted = false;
            if (keyWasDown) {
                holdLatched = true;
            }
            keyWasDown = false;
            if (holding) {
                release("switched off");
            }
            if (BlinkCharge.isActive() && !BlinkCharge.autoCharging()) {
                BlinkCharge.reset("switched off"); // his key's or a feature's charge ends with the card
            }
            if (client.player != null && client.level != null) {
                BlinkCharge.tick(client, SkyblockGate.allows(), listener, false);
            }
            return;
        }
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !cfg.isEnabled() || listener == null) {
            // Blink switched off, or no connection: the only ends besides his own release.
            wanted = false;
            // A Hold key down when the connection went waits for it to come up, or a rejoin would start a hold in the join.
            if (keyWasDown) {
                holdLatched = true;
            }
            keyWasDown = false;
            if (holding) {
                release(cfg.isEnabled() ? "no connection" : "switched off");
            }
            BlinkCharge.reset(cfg.isEnabled() ? "disconnect" : "switched off");
            return;
        }
        if (client.player == null || client.level == null) {
            // Connected with no world (loading, configuration): a hold cannot go on; Charge and its bank carry on.
            if (holding) {
                release("no world - loading");
            }
            return;
        }

        readKey(client, cfg);

        if (holding) {
            boolean overTicks = heldTicks >= holdLimit(cfg);
            // On Hypixel a hold also goes before its gap reaches the re-sync (a slow tick or lag makes it sooner).
            boolean overGap = heldTicks > 0 && !BlinkCharge.withholdFits();
            boolean overTime = System.currentTimeMillis() - holdStartMs > MAX_HOLD_MS;
            if (overTicks || overGap || overTime) {
                release(overTicks ? "tick limit" : overGap ? "Hypixel's limit" : "time limit");
                if ("key".equals(wantedBy)) {
                    wanted = false;
                    holdLatched = true;
                    BlinkLog.event("Hold key still down after the limit - the next hold waits for it to come up");
                } else if ("command".equals(wantedBy)) {
                    wanted = false; // a command is one hold
                }
            }
        }
        if (holding && !wanted) {
            release("key".equals(holdOwner) ? "key up" : "ended by " + holdOwner);
        }
        if (!holding && wanted && (spawnWaitTicks > 0 || spawnSettle)) {
            // A new world: the hold waits until the server's spawn teleport has been confirmed.
        } else if (!holding && wanted) {
            if (!SkyblockGate.allows()) {
                if (!gateRefusalLogged) {
                    gateRefusalLogged = true;
                    BlinkLog.event("hold wanted by %s but not started: Skyblock Only is on and this is not Skyblock", wantedBy);
                }
                wanted = false;
            } else {
                start(listener.getConnection(), wantedBy);
            }
        }
        BlinkCharge.tick(client, SkyblockGate.allows(), listener, true);
    }

    /** The Hold key: held, a hold; up, the release. A limit release waits for the key to come up. */
    private static void readKey(Minecraft client, BlinkConfig cfg) {
        boolean down = keyDown(client, cfg);
        keyWasDown = down;
        if (!down) {
            gateRefusalLogged = false;
            holdLatched = false;
            if ("key".equals(wantedBy)) {
                wanted = false;
            }
            return;
        }
        if (!holdLatched) {
            wanted = true;
            wantedBy = "key";
        }
    }

    private static boolean keyDown(Minecraft client, BlinkConfig cfg) {
        Boolean forced = keyHeldForTest;
        if (forced != null) {
            return forced;
        }
        int code = cfg.getHoldKeyCode();
        if (code == KeyUtil.NONE || client.getWindow() == null) {
            return false;
        }
        if (!BlinkCharge.keysReadUnder(client)) {
            // Chat, pause, the death screen, a mod screen: the key keeps the state it had, so opening one neither ends a
            // hold nor (typing the key's letter) starts one (killer560 2026-10-27: never drop a blink he did not release).
            return keyWasDown;
        }
        return KeyUtil.isBindDown(client.getWindow(), code);
    }

    private static void start(Connection connection, String owner) {
        if (holding) {
            return;
        }
        if (connection == null || !connection.isConnected()) {
            BlinkLog.event("hold wanted by %s but not started: no connection", owner);
            return;
        }
        // Charging: the waiting answers go first (TransactionOrder) and the bank is dropped, or its ticks would add to
        // the hold's (more than GrimAC allows).
        String charge = BlinkCharge.dropForHold();
        synchronized (LOCK) {
            if (holding || !connection.isConnected()) {
                return;
            }
            holdConnection = connection;
            heldTicks = 0;
            heldMoves = 0;
            holdStartMs = System.currentTimeMillis();
            holdOwner = owner;
            holdStartServerPos = serverPos;
            clicksAtStart = clicksLive;
            holding = true;
        }
        Minecraft mc = Minecraft.getInstance();
        holdStartClientPos = mc.player == null ? null : mc.player.position();
        BlinkLog.event("hold started by %s at %s; server has him at %s; %s%s", owner, BlinkLog.fmt(holdStartClientPos),
                BlinkLog.fmt(serverPos), BlinkLog.settings(), charge);
        if (BlinkConfig.getInstance().isChatMessages()) {
            ModChat.send("Blink", ModChat.text("holding packets"));
        }
    }

    /** Releases the current hold, if any, sending everything held in order. Callable from any thread. */
    public static void release(String why) {
        synchronized (LOCK) {
            releaseLocked(why, false);
        }
    }

    /**
     * @param dropStale drop the held moves and tick-ends and send the rest. No caller does: what is left draws GrimAC
     *                  Post.
     */
    private static void releaseLocked(String why, boolean dropStale) {
        if (!holding) {
            return;
        }
        holding = false;
        Connection connection = holdConnection;
        holdConnection = null;
        List<Held> out = new ArrayList<>(queue);
        queue.clear();
        int ticks = heldTicks;
        int sent = 0;
        int dropped = 0;
        if (connection != null && connection.isConnected()) {
            for (Held h : out) {
                if (dropStale && (h.packet() instanceof ServerboundMovePlayerPacket
                        || h.packet() instanceof ServerboundClientTickEndPacket)) {
                    dropped++;
                    continue;
                }
                sendLive(connection, h); // notes the move for the box, skips Charge's hook
                sent++;
            }
            connection.flushChannel();
        } else {
            dropped = out.size();
        }
        if (sent > 0 && BlinkCharge.isActive()) {
            // The kept bank is no longer covered by GrimAC's lag allowance; backed again on still ticks (BlinkCharge.unbacked).
            BlinkCharge.answersWentEarly("a hold was released while charging");
        }
        releasedHolds++;
        releasedPackets += sent;
        lastHoldTicks = ticks;
        lastHoldPackets = sent;
        longestHoldTicks = Math.max(longestHoldTicks, ticks);
        ticksSinceRelease = 0;
        // What the burst carried, by packet type.
        java.util.TreeMap<String, Integer> kinds = new java.util.TreeMap<>();
        for (Held h : out) {
            kinds.merge(h.packet().getClass().getSimpleName().replace("Serverbound", "").replace("Packet", ""), 1,
                    Integer::sum);
        }
        Minecraft mc = Minecraft.getInstance();
        Vec3 now = mc.player == null ? null : mc.player.position();
        double moved = now == null || holdStartClientPos == null ? 0 : now.distanceTo(holdStartClientPos);
        BlinkLog.event("released (%s) after %d ms, owner %s: %d tick(s), %d move(s), %d packet(s) sent, %d dropped, %d "
                        + "menu click(s) went live during it; client moved %.2f blocks during the hold, %s -> %s; server now has "
                        + "him at %s; burst %s; release #%d", why, System.currentTimeMillis() - holdStartMs, holdOwner, ticks,
                heldMoves, sent, dropped, clicksLive - clicksAtStart, moved, BlinkLog.fmt(holdStartClientPos),
                BlinkLog.fmt(now), BlinkLog.fmt(serverPos), kinds, releasedHolds);
        if (BlinkConfig.getInstance().isChatMessages()) {
            String extra = dropped > 0 ? ", " + dropped + " stale dropped" : "";
            ModChat.send("Blink", ModChat.text("released " + ticks + " tick(s), " + sent + " packet(s) (" + why + extra + ")"));
        }
    }

    /** Sends one held packet now, past the hold and Charge's hook (both check {@link #releasingThread}). */
    private static void sendLive(Connection connection, Held h) {
        releasingThread = Thread.currentThread();
        try {
            connection.send(h.packet(), h.listener(), false);
        } finally {
            releasingThread = null;
        }
    }

    /**
     * Starts a hold on behalf of another feature (an AP3 or Auto Routes node), with the key's limit and release rules.
     * No-op in a legit build, with Blink switched off, or without a connection.
     */
    public static void begin(String owner) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED || !BlinkConfig.getInstance().isEnabled()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.getConnection() == null || client.player == null) {
            return;
        }
        wanted = true;
        wantedBy = owner == null ? "feature" : owner;
        start(client.getConnection().getConnection(), wantedBy);
    }

    /** Ends what {@link #begin} started (the release itself is immediate). */
    public static void end(String why) {
        wanted = false;
        release(why);
    }

    /**
     * {@code mixin/BlinkPacketListenerMixin}: a server position packet, render thread, before vanilla applies it (so the
     * accept and the move vanilla answers with go out after everything held).
     */
    /**
     * Ticks a Hold key still down across a world change waits before its new hold: until the new world's spawn teleport
     * is confirmed (then 2 more), at most 40; a hold on the first tick would hold that confirm and draw GrimAC Simulation.
     */
    private static int spawnWaitTicks;
    private static boolean spawnSettle;
    private static int spawnSettleTicks;

    /** The wait for the spawn teleport and the settle onto the ground after a world change, one tick of each. */
    private static void tickSpawnWait(Minecraft client) {
        if (spawnWaitTicks > 0) {
            spawnWaitTicks--;
        }
        if (spawnSettle) {
            // After the spawn teleport he drops the 0.1 above the ground; held, that draws GrimAC Simulation. The new hold
            // waits until he stands on the ground (at most 60 ticks).
            spawnSettleTicks++;
            if ((spawnWaitTicks == 0 && client.player.onGround() && client.player.getY() == client.player.yo)
                    || spawnSettleTicks > 60) {
                spawnSettle = false;
            }
        }
    }

    public static void onServerPosition(Vec3 from, Vec3 to) {
        if (spawnWaitTicks > 2) {
            spawnWaitTicks = 2;
        }
        boolean wasHolding = holding;
        double dist = from == null || to == null ? 0 : from.distanceTo(to);
        // A teleport back to where a blink started is the server refusing it: honored, never fought.
        Vec3 start = holdStartServerPos;
        boolean backToStart = start != null && to != null && dist > RUBBERBAND_BLOCKS && to.distanceTo(start) < 0.5;
        BlinkCharge.noteServerTeleport(from, to, dist);
        if (wasHolding && !backToStart) {
            // An etherwarp landing, a leap, a lag-back somewhere new: keep holding, from the landing. GrimAC takes the
            // confirm only behind the answer to the ping sent before the teleport (SetbackTeleportUtil), the newest one
            // held now, so what was held goes out in order, then the confirm and landing move go live (passTeleport).
            int sent;
            int ticks;
            synchronized (LOCK) {
                ticks = heldTicks;
                sent = queue.size();
                Connection connection = holdConnection;
                if (connection != null && connection.isConnected()) {
                    for (Held h : queue) {
                        sendLive(connection, h);
                    }
                    connection.flushChannel();
                }
                queue.clear();
                heldTicks = 0;
                heldMoves = 0;
                holdStartMs = System.currentTimeMillis();
                holdStartServerPos = to;
                passTeleport = 1;
            }
            holdStartClientPos = to;
            teleportsHeld++;
            BlinkLog.event("server teleport while holding: %.2f blocks, client at %s, server put him at %s (%d tick(s) "
                    + "into the hold) - %d held packet(s) sent in order, the confirm and landing go live, holding again from "
                    + "the landing; teleport #%d held through", dist, BlinkLog.fmt(from), BlinkLog.fmt(to), ticks, sent,
                    teleportsHeld);
            if (to != null) {
                serverPos = to;
            }
            return;
        }
        if (wasHolding) {
            // A refusal releases everything held in order, before the setback's accept; dropping the moves would leave
            // held commands behind a ping answer with no flying between (GrimAC Post).
            synchronized (LOCK) {
                releaseLocked(backToStart ? "server set him back to the blink's start - blink refused" : "server teleport",
                        false);
            }
        }
        if (backToStart) {
            refused++;
            BlinkLog.event("REFUSED: the server put him back at the hold's start %s (%.2f blocks) while the client was at %s "
                    + "- everything held was sent in order ahead of the setback's accept; refusal #%d", BlinkLog.fmt(to), dist,
                    BlinkLog.fmt(from), refused);
            ServerCorrections.report("Blink", "the server refused a blink and put you back where it started - dropped, "
                    + "carrying on", dist);
        } else if (wasHolding) {
            ServerCorrections.report("Blink", "while holding - released, carrying on", dist);
        } else if (ticksSinceRelease <= RUBBERBAND_WATCH_TICKS && dist > RUBBERBAND_BLOCKS) {
            // A teleport soon after a release, not back to the start (etherwarp, leap): logged only.
            BlinkLog.event("server teleport %d tick(s) after a release: %.2f blocks, client at %s, server put him at %s - "
                    + "not back to the hold's start, not a refusal", ticksSinceRelease, dist, BlinkLog.fmt(from),
                    BlinkLog.fmt(to));
        }
        if (to != null) {
            serverPos = to;
        }
    }

    public static long teleportsHeld() {
        return teleportsHeld;
    }

    public static long refused() {
        return refused;
    }

    public static long hudFrames() {
        return hudFrames;
    }

    public static long landingFrames() {
        return landingFrames;
    }

    public static long boxFrames() {
        return boxFrames;
    }

    public static String boxSkip() {
        return boxSkip;
    }

    /** A login or respawn packet: a new world. What is held is released, all of it, in order; the blink ends. */
    public static void onWorldChange() {
        if (holding || BlinkCharge.isActive()) {
            BlinkLog.event("world change (login or respawn packet): holding %s (%d packet(s)), charging %s (bank %d)", holding,
                    heldPackets(), BlinkCharge.isActive(), BlinkCharge.banked());
        }
        BlinkCharge.onWorldChange();
        serverPos = null;
        synchronized (LOCK) {
            // Everything, in order, before the new world's packets (dropping moves would draw GrimAC Post).
            releaseLocked("world change", false);
        }
        // The new world's first position packet is the move into it, not a rubberband after the release.
        ticksSinceRelease = Integer.MAX_VALUE;
        wanted = false;
        spawnWaitTicks = 40;
        spawnSettle = true;
        spawnSettleTicks = 0;
        // A Hold key still down starts a new hold in the new world (after the spawn wait). Not after a disconnect: that
        // cleared keyWasDown, and its latch holds until the key comes up.
        if (keyWasDown) {
            holdLatched = false;
            BlinkLog.event("Hold key still down across the world change - a new hold goes on in the new world");
        }
    }

    /** The server starts a configuration phase: everything held is a play packet for it, so all of it goes now. */
    public static void onConfigurationStart() {
        BlinkCharge.onConfiguration();
        synchronized (LOCK) {
            releaseLocked("configuration", false);
        }
        wanted = false;
    }

    /** Netty thread (Fabric's DISCONNECT): the queue has nowhere to go. */
    private static void onDisconnect() {
        BlinkCharge.reset("disconnect");
        synchronized (LOCK) {
            if (holding) {
                BlinkLog.event("disconnected while holding: %d packet(s) (%d tick(s)) discarded - nothing to send them on",
                        queue.size(), heldTicks);
            }
            holding = false;
            holdConnection = null;
            queue.clear();
        }
        wanted = false;
        serverPos = null;
    }

    public static boolean isHolding() {
        return holding;
    }

    public static int heldTicks() {
        return heldTicks;
    }

    public static int heldMoves() {
        return heldMoves;
    }

    public static int heldPackets() {
        synchronized (LOCK) {
            return queue.size();
        }
    }

    public static String holdOwner() {
        return holdOwner;
    }

    public static Vec3 serverPosition() {
        return serverPos;
    }

    public static long releasedHolds() {
        return releasedHolds;
    }

    public static long releasedPackets() {
        return releasedPackets;
    }

    public static int longestHoldTicks() {
        return longestHoldTicks;
    }

    public static int lastHoldTicks() {
        return lastHoldTicks;
    }

    public static int lastHoldPackets() {
        return lastHoldPackets;
    }

    /** Ticks since the last release (capped), for {@code /blink debug}. */
    static int ticksSinceRelease() {
        return ticksSinceRelease;
    }

    static boolean holdLatched() {
        return holdLatched;
    }

    static String wantedBy() {
        return wanted ? wantedBy : "-";
    }

    static long clicksLiveTotal() {
        return clicksLive;
    }

    /** The HUD line: the charge bank when Charge is on, the hold while one runs. Null when there is nothing to show. */
    static Component statusLine() {
        BlinkConfig cfg = BlinkConfig.getInstance();
        StringBuilder sb = new StringBuilder();
        if (BlinkCharge.isActive()) {
            sb.append("§cCharge §f").append(BlinkCharge.banked()).append("§7/").append(BlinkCharge.cap());
            if (BlinkCharge.isArmed()) {
                sb.append(" §e(move to fire)");
            }
        }
        if (holding) {
            if (sb.length() > 0) {
                sb.append("  ");
            }
            sb.append("§cHold §f").append(heldTicks).append("§7/").append(holdLimit(cfg));
        }
        return sb.length() == 0 ? null : Component.literal(sb.toString());
    }
}
