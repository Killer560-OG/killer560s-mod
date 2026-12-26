package com.killer560.hub.roomsim;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.HttpUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Co-op sim: the owner's room (docs/SIM-COOP.md). Create opens the sim world to LAN, starts the gateway
 * ({@link SimProxy}), asks the router to forward its port ({@link SimUpnp}) and lists the room on the relay
 * ({@link SimRooms}). Guests come in through the relay's proxy; Share My IP also allows a direct connection; the gateway
 * opens a session only for a relay ticket. In a locked or listed room a guest without one (named by {@code sim_hello_ack})
 * may ask for nothing and is kicked about 12 s after joining; Max players holds on the server too. Client thread for the room, server thread for admission; shared fields are volatile
 * or concurrent.
 */
public final class SimHost {

    /** One guest as the Session page lists it. */
    public record Guest(UUID uuid, String name, boolean admitted) {
    }

    private record Ticket(String nonce, long expiresMs) {
    }

    /** Server ticks a guest of a locked or listed room has to show its ticket. */
    static final int ADMIT_TICKS = 240;
    /** Client ticks between two relay refreshes (the contract: every 30 s, the room goes after 90 s without one). */
    private static final int REFRESH_TICKS = 600;
    private static final int OPEN_WAIT_TICKS = 20 * 90;
    /** The least client ticks between two refreshes the gateway asks for, and how long it waits (the guest gives up at 8 s). */
    private static final int GATE_REFRESH_TICKS = 40, GATE_WAIT_MS = 6_000;

    private static volatile boolean active, pendingOpen, refreshNow, inFlight, reachable, toldUnreachable;
    /** The gateway holds a connection whose ticket this host has not been handed yet. */
    private static volatile boolean gateWanted;
    private static volatile String name = "", password = "", roomId, secret;
    /** The LAN port, the gateway's own port, and the port the router maps to it (the gateway port when UPnP failed). */
    private static volatile int max = 5, port = -1, gatewayPort = -1, mappedPort = -1;
    /** Refreshes since the last probe while unreachable (a probe goes every 4th refresh, 2 min). */
    private static int sinceProbe;
    private static volatile long roomKey;
    /** What Create shows: the port, the router's answer, the list's answer. */
    private static volatile String status = "", upnpLine = "", listLine = "";
    private static int refreshTicks, openTicks;
    private static volatile List<Guest> guests = List.of();

    /** Relay tickets by normalized uuid, and the ticket each guest's ack named. */
    private static final Map<String, Ticket> TICKETS = new ConcurrentHashMap<>();
    private static final Map<UUID, String> CLAIMED = new ConcurrentHashMap<>();
    /** Ticket nonces the gateway has not used yet, with their expiry. */
    private static final Map<String, Long> GATE = new ConcurrentHashMap<>();
    /** Server thread only: when each guest was first seen, and who is in. */
    private static final Map<UUID, Integer> SEEN = new HashMap<>();
    private static final Set<UUID> ADMITTED = ConcurrentHashMap.newKeySet();
    /** Guests turned away as over Max, until they are gone (a disconnect takes a tick or two). */
    private static final Set<UUID> FULL = ConcurrentHashMap.newKeySet();
    /** Joiners waiting to be landed at the end of the server tick they joined in. */
    private static final Set<UUID> LANDING = ConcurrentHashMap.newKeySet();
    private static volatile int kicks, fullRefusals;

    private SimHost() {
    }

    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("SimHost.clientTick", SimHost::clientTick));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            if (!(server instanceof IntegratedServer)) return;
            if (active && server.getPlayerList().getPlayers().size() > max) refuseFull(handler.player);
            else LANDING.add(handler.player.getUUID());   // also a sim opened with vanilla's Open to LAN
        });
        // JOIN fires before the chunk map tracks the player and a teleport there throws: land at the end of the tick.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (LANDING.isEmpty()) return;
            for (UUID id : List.copyOf(LANDING)) {
                LANDING.remove(id);
                ServerPlayer sp = server.getPlayerList().getPlayer(id);
                if (sp != null) landJoiner(server, sp);
            }
        });
        // Sent as the owner's connection drops: by SERVER_STOPPING the guests' connections are already closed.
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            if (active && SimCoop.isHost(handler.player)) byeAll(server, "the owner left");
        });
    }

    /** A joiner starts on the host's spot, not the world spawn (a bedrock roof); during a build, at the holding area. Server thread. */
    private static void landJoiner(MinecraftServer server, ServerPlayer sp) {
        if (SimCoop.isHost(sp) || !SimState.isActive() || SimWorld.isBuilding()
                || com.killer560.hub.bosssim.BossSim.isBuilding()) return;
        for (ServerPlayer h : server.getPlayerList().getPlayers()) {
            if (SimCoop.isHost(h) && h.level() instanceof net.minecraft.server.level.ServerLevel level) {
                SimArrival.place(sp, level, h.getX(), h.getY(), h.getZ(), h.getYRot(), 0f);
                SimCoop.LOGGER.info("[SimCoop] {} joined: landed beside the host at {} {} {}", sp.getGameProfile().name(),
                        Math.round(sp.getX()), Math.round(sp.getY()), Math.round(sp.getZ()));
                return;
            }
        }
    }

    /** Moves everyone to the saved start name (CLEAR or a boss section); host only. Client thread. */
    public static void moveTo(Minecraft mc, String at) {
        SimCoopConfig.get().setStartName(at);
        if (mc.getSingleplayerServer() == null || !SimState.isActive()) return;
        moveTo(mc);
    }

    /** Starts the saved start: a fresh F7 clear, or the boss section. In a running sim the world is not reopened. */
    private static void startSaved(Minecraft mc) {
        if (!SimCoopConfig.CLEAR.equals(SimCoopConfig.get().startName())) {
            com.killer560.hub.bosssim.BossSim.start(mc, SimCoopConfig.get().startAt(), false);
            return;
        }
        var floor = SimFloorGen.Floor.F7;
        var rnd = java.util.concurrent.ThreadLocalRandom.current();
        int blood = SimFloorGen.MIN_ROOMS_TO_BLOOD + rnd.nextInt(floor.maxRoomsToBlood() - SimFloorGen.MIN_ROOMS_TO_BLOOD + 1);
        int puzzles = SimFloorGen.MIN_PUZZLES + rnd.nextInt(floor.maxPuzzles(blood) - SimFloorGen.MIN_PUZZLES + 1);
        com.killer560.hub.bosssim.BossFight.stopForClear();
        SimState.setFloorLabel(floor.code);
        SimFloorGen.generate(mc, floor, puzzles, blood);
    }

    private static void moveTo(Minecraft mc) {
        if (SimCoopConfig.CLEAR.equals(SimCoopConfig.get().startName())) {
            startSaved(mc);
            return;
        }
        var at = SimCoopConfig.get().startAt();
        var fight = com.killer560.hub.bosssim.BossFight.running();
        boolean master = at == com.killer560.hub.bosssim.BossFight.Start.P5
                || fight && com.killer560.hub.bosssim.BossFight.master();
        com.killer560.hub.bosssim.BossSim.start(mc, at, master);
    }

    public static boolean hosting() { return active; }

    /** Waiting for the sim world to open before publishing. */
    public static boolean opening() { return pendingOpen; }

    /** The hello's nonce: the listed room's key, 0 for a plain LAN room. */
    static long roomKey() { return roomKey; }

    public static String status() { return status; }

    public static String upnpLine() { return upnpLine; }

    public static String listLine() { return listLine; }

    public static String roomName() { return name; }

    public static int max() { return max; }

    public static int port() { return port; }

    public static boolean locked() { return !password.isEmpty(); }

    /** Every guest on the server (not the owner), refreshed every 10 server ticks. */
    public static List<Guest> guests() { return guests; }

    /** Whether the relay's probe reached this room's gateway from outside (the room is listed only then). */
    public static boolean reachable() { return reachable; }

    /** The port friends outside the network come in on (the mapped gateway port), -1 before it is known. */
    public static int coopPort() { return mappedPort; }

    /** {kicked without a ticket or by the owner, refused as full}, for tests. */
    public static int[] countsForTest() { return new int[]{kicks, fullRefusals}; }

    public static String roomIdForTest() { return roomId; }
    /** The listed room and its owner secret (null while unlisted), for invites. */
    static String roomId() { return roomId; }

    static String secret() { return secret; }

    /** Create. Null when it started, else why not; outside the sim it opens the F7 boss first and publishes once the world is up. */
    public static String create(Minecraft mc, String roomName, String pw, int maxPlayers) {
        String n = roomName == null ? "" : roomName.trim();
        if (n.isEmpty() || n.length() > 32) return "The room name must be 1 to 32 characters.";
        if (pw != null && pw.length() > 64) return "The password can be at most 64 characters.";
        if (active || pendingOpen) return "You are already hosting a room.";
        name = n;
        password = pw == null ? "" : pw;
        max = Math.max(2, Math.min(5, maxPlayers));
        SimCoopConfig.get().setRoom(n, max);
        if (SimState.canAct(mc) && mc.getSingleplayerServer() != null) return publish(mc);
        if (!SimState.canOpen(mc)) return "The sim cannot open here.";
        pendingOpen = true;
        openTicks = 0;
        status = "Opening the sim world...";
        startSaved(mc);
        return null;
    }

    private static String publish(Minecraft mc) {
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) return "The sim world is not open.";
        int p = server.isPublished() ? server.getPort() : HttpUtil.getAvailablePort();
        if (!server.isPublished() && !server.publishServer(MinecraftServer.MultiplayerScope.LAN, p)) {
            status = "Could not open the world on port " + p + ".";
            return status;
        }
        port = p;
        active = true;
        roomId = null;
        secret = null;
        roomKey = 0;
        reachable = false;
        toldUnreachable = false;
        mappedPort = -1;
        try {
            gatewayPort = SimProxy.hostStart(p);
        } catch (java.io.IOException e) {
            status = "Could not open the co-op gateway (" + e.getMessage() + ").";
            return status;
        }
        TICKETS.clear();
        CLAIMED.clear();
        GATE.clear();
        ADMITTED.clear();
        refreshTicks = 0;
        status = "Open on port " + p + ".";
        upnpLine = "Asking your router to open the port...";
        listLine = "";
        SimCoop.LOGGER.info("[SimCoop] hosting \"{}\" on port {} ({} max{})", name, p, max, locked() ? ", locked" : "");
        int gw = gatewayPort;
        SimUpnp.map(gw).thenAccept(r -> {
            if (!active || port != p) return;
            // Never show the external address (streaming). A failed mapping still lists the gateway port for a manual forward.
            upnpLine = r.ok() ? "Your router opened co-op port " + r.externalPort() + "." : r.message();
            mappedPort = r.ok() ? r.externalPort() : gw;
            list();
        });
        return null;
    }

    /** Lists (or re-lists) the room on the relay. Any thread. */
    private static void list() {
        if (!active || inFlight) return;
        inFlight = true;
        listLine = "Listing the room...";
        SimRooms.create(name, password, max, mode(), mappedPort, SimProxy.probeKey(), shareIp()).whenComplete((rep, err) -> {
            inFlight = false;
            if (!active) return;
            if (rep != null && rep.status() == 200 && rep.body() != null && rep.body().has("roomId")) {
                String id = rep.body().get("roomId").getAsString();
                secret = rep.body().get("hostSecret").getAsString();
                roomKey = key(id);
                roomId = id;
                sinceProbe = 0;
                probed(rep.body());
            } else {
                String why = rep == null ? String.valueOf(err) : rep.error() == null ? "status " + rep.status() : rep.error();
                listLine = rep != null && rep.status() == 426 ? SimProxy.text(SimProxy.Fail.UPDATE, "")
                        : "Not in the room list (" + why + "): friends on your network can still join from the LAN list.";
                SimCoop.LOGGER.warn("[SimCoop] room not listed: {}", why);
            }
        });
    }

    /** The relay's probe answer ({@code proxy}) on create or refresh: listed and reachable, or the unreachable text. */
    private static void probed(JsonObject body) {
        if (body == null || !body.has("proxy")) return;
        boolean ok = body.get("proxy").getAsBoolean();
        if (ok != reachable || listLine.isEmpty() || listLine.startsWith("Listing")) {
            listLine = ok ? "Listed: friends join through the private relay; nobody sees anyone's IP address."
                    : unreachableText();
            SimCoop.LOGGER.info("[SimCoop] room {}", ok ? "listed: the relay reached the gateway" : "not reachable from outside");
        }
        reachable = ok;
        if (!ok && !toldUnreachable) {
            toldUnreachable = true;
            com.killer560.hub.util.ModChat.send("Sim", com.killer560.hub.util.ModChat.text(unreachableText()));
        }
    }

    static String unreachableText() {
        return "Friends outside your network cannot reach you: turn on UPnP in your router or forward TCP port " + mappedPort
                + ", or let a friend host. Friends on your network can still join from the LAN list.";
    }

    private static boolean shareIp() { return SimCoopConfig.get().shareIp(); }

    static long key(String roomId) {
        try {
            return Long.parseUnsignedLong(roomId.substring(0, 16), 16);
        } catch (RuntimeException e) {
            return 0L;
        }
    }

    private static String mode() {
        String m = SimCoop.modeLabel().replaceAll("[^A-Za-z0-9_ -]", "").trim();
        return m.isEmpty() ? "sim" : m.length() > 24 ? m.substring(0, 24) : m;
    }

    private static void clientTick(Minecraft mc) {
        if (pendingOpen) {
            if (SimState.canAct(mc) && mc.getSingleplayerServer() != null && !SimWorld.isBuilding()
                    && !com.killer560.hub.bosssim.BossSim.isBuilding()) {
                pendingOpen = false;
                String why = publish(mc);
                if (why != null) status = why;
            } else if (++openTicks > OPEN_WAIT_TICKS) {
                pendingOpen = false;
                status = "The sim world did not open.";
            }
            return;
        }
        if (!active) return;
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null || !server.isPublished()) {
            end("the world closed");
            return;
        }
        if (++refreshTicks < REFRESH_TICKS && !refreshNow
                && !(gateWanted && roomId != null && refreshTicks >= GATE_REFRESH_TICKS)) return;
        refreshTicks = 0;
        refreshNow = false;
        String id = roomId;
        if (id == null) {
            list();
            return;
        }
        if (inFlight) return;
        inFlight = true;
        gateWanted = false;
        int players = Math.max(1, Math.min(max, server.getPlayerCount()));
        // An unreachable room asks for a new probe every 4th refresh (UPnP turned on or a port forwarded meanwhile).
        boolean probe = !reachable && ++sinceProbe % 4 == 0;
        SimRooms.refresh(id, secret, players, mode(), probe ? mappedPort : 0, SimProxy.probeKey(), shareIp()).whenComplete((rep, err) -> {
            inFlight = false;
            if (rep == null || !active) return;
            if (rep.status() == 404) {
                roomId = null;
                refreshNow = true;
                return;
            }
            if (rep.status() != 200 || rep.body() == null || !rep.body().has("tickets")) return;
            probed(rep.body());
            GATE.values().removeIf(expires -> expires < System.currentTimeMillis());
            for (JsonElement e : rep.body().getAsJsonArray("tickets")) {
                JsonObject t = e.getAsJsonObject();
                String nonce = t.get("nonce").getAsString();
                long expires = t.get("expires").getAsLong();
                TICKETS.put(norm(t.get("uuid").getAsString()), new Ticket(nonce, expires));
                GATE.put(nonce, expires);
            }
        });
    }

    /** Close Room on the Session page: guests are told, then the world goes back to single player. Client thread. */
    public static void close(Minecraft mc) {
        IntegratedServer server = mc.getSingleplayerServer();
        if (active && server != null) {
            server.execute(() -> {
                byeAll(server, "the owner closed the room");
                server.unpublishServer();
            });
        }
        end("closed by the owner");
    }

    private static void end(String why) {
        boolean was = active;
        active = false;
        pendingOpen = false;
        String id = roomId, s = secret;
        roomId = null;
        roomKey = 0;
        guests = List.of();
        TICKETS.clear();
        CLAIMED.clear();
        GATE.clear();
        if (id != null) SimRooms.delete(id, s);
        SimProxy.hostStop();
        SimUpnp.unmap();
        if (was) {
            status = "Room closed (" + why + ").";
            SimCoop.LOGGER.info("[SimCoop] room closed: {}", why);
        }
    }

    /** Kick on the Session page. Client thread. */
    public static void kick(Minecraft mc, UUID uuid) {
        IntegratedServer server = mc.getSingleplayerServer();
        if (server == null) return;
        server.execute(() -> {
            ServerPlayer sp = server.getPlayerList().getPlayer(uuid);
            if (sp != null && !SimCoop.isHost(sp)) kick(sp, "the owner kicked you");
        });
    }

    private static void kick(ServerPlayer sp, String bye) {
        kicks++;
        SimCoop.LOGGER.info("[SimCoop] kicked {}: {}", sp.getGameProfile().name(), SimCoop.byeText(bye));
        SimCoop.bye(sp, bye);
    }

    private static void byeAll(MinecraftServer server, String reason) {
        for (ServerPlayer sp : List.copyOf(server.getPlayerList().getPlayers())) {
            if (!SimCoop.isHost(sp)) {
                SimCoop.LOGGER.info("[SimCoop] dropped {}: {}", sp.getGameProfile().name(), SimCoop.byeText(reason));
                SimCoop.bye(sp, reason);
            }
        }
    }

    /**
     * Gateway accept thread: uses up the relay ticket {@code nonce} for one new guest session. A ticket issued since the last
     * refresh is not here yet, so one is asked for and waited on. Only a listed room has tickets.
     */
    static boolean redeem(String nonce) {
        long until = System.currentTimeMillis() + GATE_WAIT_MS;
        while (active && roomId != null) {
            Long expires = GATE.remove(nonce);
            if (expires != null) return System.currentTimeMillis() <= expires;
            if (System.currentTimeMillis() >= until) break;
            gateWanted = true;
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return false;
    }

    private static boolean gated() { return locked() || roomId != null; }

    /**
     * Server thread: whether this guest may act on the host (requests, party chat, clicks, class). In a locked or listed
     * room only once its ticket admitted it; an unlocked, unlisted one (or vanilla's Open to LAN) has no tickets.
     */
    static boolean mayAct(ServerPlayer sp) { return !active || !gated() || admit(sp); }

    /** Server thread: admits the guest whose ack named the live ticket the relay issued for its account. */
    private static boolean admit(ServerPlayer sp) {
        UUID id = sp.getUUID();
        if (ADMITTED.contains(id)) return true;
        String claim = CLAIMED.get(id);
        Ticket t = TICKETS.get(norm(id.toString()));
        if (claim == null || t == null || !t.nonce().equalsIgnoreCase(claim) || System.currentTimeMillis() > t.expiresMs()) {
            return false;
        }
        ADMITTED.add(id);
        TICKETS.remove(norm(id.toString()));
        SimCoop.LOGGER.info("[SimCoop] {} admitted with a ticket", sp.getGameProfile().name());
        return true;
    }

    /** Server thread: the guest's ack named {@code ticket} (blank for none). An unknown one asks the relay now. */
    static void acked(ServerPlayer sp, String ticket) {
        if (!active || ticket == null || ticket.isEmpty()) return;
        CLAIMED.put(sp.getUUID(), ticket);
        if (!TICKETS.containsKey(norm(sp.getUUID().toString()))) refreshNow = true;
    }

    /** Server thread, every 10 ticks from {@link SimCoop}: admits ticket holders, kicks the rest of a gated room. */
    static void serverTick(List<ServerPlayer> players, int tick) {
        if (!active) {
            if (!SEEN.isEmpty()) SEEN.clear();
            return;
        }
        boolean gated = gated();
        List<Guest> list = new ArrayList<>(players.size());
        Set<UUID> present = new java.util.HashSet<>();
        int seats = 1;
        for (ServerPlayer sp : List.copyOf(players)) {
            if (SimCoop.isHost(sp)) continue;
            UUID id = sp.getUUID();
            present.add(id);
            // Max holds here too, for a join path that skipped Fabric's JOIN event.
            if (FULL.contains(id) || ++seats > max) {
                if (!FULL.contains(id)) refuseFull(sp);
                continue;
            }
            int since = SEEN.computeIfAbsent(id, k -> tick);
            if (!admit(sp) && gated && tick - since >= ADMIT_TICKS) {
                kick(sp, "join through the Multiplayer menu");
                continue;
            }
            list.add(new Guest(id, sp.getGameProfile().name(), ADMITTED.contains(id)));
        }
        SEEN.keySet().retainAll(present);
        ADMITTED.retainAll(present);
        CLAIMED.keySet().retainAll(present);
        FULL.retainAll(present);
        // Refresh the listing now so the player count frees the seat.
        if (list.size() != guests.size()) refreshNow = true;
        guests = List.copyOf(list);
    }

    private static void refuseFull(ServerPlayer sp) {
        FULL.add(sp.getUUID());
        fullRefusals++;
        SimCoop.LOGGER.info("[SimCoop] {} refused: the room is full ({})", sp.getGameProfile().name(), max);
        sp.connection.disconnect(Component.literal("This room is full."));
    }

    static String norm(String uuid) { return uuid.replace("-", "").toLowerCase(Locale.ROOT); }
}
