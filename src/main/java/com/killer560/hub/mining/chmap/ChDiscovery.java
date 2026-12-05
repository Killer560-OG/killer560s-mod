package com.killer560.hub.mining.chmap;

import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/**
 * What has been found in the Crystal Hollows lobby we are in now. The legit map records only structures you stand in;
 * the cheat map also scans in range ({@link ChFind.Source} records which). Per lobby: anything learned under a different
 * lobby id is dropped, since Hollows layouts differ per server. Nothing here draws or touches the network.
 */
public final class ChDiscovery {

    private static final Logger LOGGER = ModLog.get("killer560smod-chmap");

    /** Finds for the lobby named by {@link #lobbyId}. */
    private static final Map<ChStructure, ChFind> FINDS = new EnumMap<>(ChStructure.class);

    /** Which lobby {@link #FINDS} belongs to. Null until we know where we are. */
    private static String lobbyId;

    /** The area the sidebar last named, so entering one is noticed once rather than every tick. */
    private static String lastArea = "";

    /** Bumped whenever what {@link #all} would return changes, so the map redraws its finds only then. */
    private static volatile int version;

    private ChDiscovery() {
    }

    /** Starts watching where he is; guarded and caught like the other mining trackers so a failure never takes a tick handler down. */
    public static void register() {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(
                com.killer560.hub.util.FeatureGuard.end("ChDiscovery", client -> {
                    try {
                        tick(client);
                    } catch (Exception e) {
                        LOGGER.error("Crystal Hollows discovery tick failed", e);
                    }
                }));
    }

    /**
     * Notices where he is standing every tick and records it against the structure he is in: the whole of the LEGIT
     * map's discovery (the sidebar area name plus his position, no scanning).
     */
    public static void tick(Minecraft client) {
        // The same check the CH profit tracker and the map screen already use, rather than a new one.
        if (client == null || client.player == null
                || !"CRYSTAL_HOLLOWS".equals(IslandDetector.graphIsland())) {
            return;
        }
        String area = IslandDetector.scoreboardArea();
        ChStructure structure = ChStructure.fromAreaName(area);
        if (structure == null) {
            lastArea = area == null ? "" : area;
            return;
        }
        if (!Objects.equals(lastArea, area)) {
            lastArea = area;
            LOGGER.info("[CHMap] entered {}", structure.displayName);
        }
        record(structure, ChFind.Source.VISITED,
                client.player.getX(), client.player.getY(), client.player.getZ());
    }

    /** Records a position as belonging to a structure, widening what is known. A SCANNED find becomes VISITED when he walks into it, never the reverse. */
    public static synchronized void record(ChStructure structure, ChFind.Source source,
                                           double x, double y, double z) {
        if (structure == null) {
            return;
        }
        ensureCurrentLobby();
        ChFind existing = FINDS.get(structure);
        if (existing == null) {
            FINDS.put(structure, new ChFind(structure, source, x, y, z));
            version++;
            return;
        }
        boolean changed = existing.include(x, y, z);
        if (source == ChFind.Source.VISITED && existing.source != ChFind.Source.VISITED) {
            existing.source = ChFind.Source.VISITED;
            changed = true;
        }
        if (changed) {
            version++;
        }
    }

    /** Folds in a shared find, only for THIS lobby (the caller checks) and never as an upgrade over one he found himself. */
    public static synchronized void addShared(ChFind incoming) {
        if (incoming == null || incoming.structure == null) {
            return;
        }
        ensureCurrentLobby();
        ChFind existing = FINDS.get(incoming.structure);
        if (existing == null) {
            incoming.source = ChFind.Source.SHARED;
            FINDS.put(incoming.structure, incoming);
        } else {
            existing.include(incoming);
        }
        version++;
    }

    /** Changes whenever the finds do (see {@link #version}). */
    public static int version() {
        return version;
    }

    /** Everything known about this lobby. */
    public static synchronized Collection<ChFind> all() {
        ensureCurrentLobby();
        return java.util.List.copyOf(FINDS.values());
    }

    public static synchronized ChFind find(ChStructure structure) {
        ensureCurrentLobby();
        return FINDS.get(structure);
    }

    public static synchronized boolean hasAll(Collection<ChStructure> wanted) {
        ensureCurrentLobby();
        for (ChStructure s : wanted) {
            if (!FINDS.containsKey(s)) {
                return false;
            }
        }
        return true;
    }

    /** Forgets everything. For a lobby change, and for the Lobby Swapper starting a fresh look. */
    public static synchronized void clear() {
        FINDS.clear();
        version++;
        lastArea = "";
    }

    /** Drops everything if we have moved to a different lobby. Called from every entry point because the sidebar id arrives some time after the join. */
    private static void ensureCurrentLobby() {
        String now = com.killer560.hub.relay.HypixelLocation.lobbyKey();
        if (now == null) {
            return;   // do not know yet - keep what we have rather than throwing away a real find
        }
        if (!now.equals(lobbyId)) {
            if (lobbyId != null && !FINDS.isEmpty()) {
                LOGGER.info("[CHMap] new lobby - forgetting {} structure(s) from the last one", FINDS.size());
            }
            lobbyId = now;
            FINDS.clear();
            version++;
            lastArea = "";
        }
    }

    /** Which lobby the current finds belong to, for the sharing layer to key its room on. */
    public static synchronized String lobbyId() {
        ensureCurrentLobby();
        return lobbyId;
    }
}
