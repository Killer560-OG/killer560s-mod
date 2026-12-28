package com.killer560.hub.scorecalc;

import com.killer560.hub.dungeon.DungeonModel;
import com.killer560.hub.dungeon.SecretDrops;
import com.killer560.hub.roomdatabase.RoomDatabase;
import com.killer560.hub.roomdatabase.RoomEntry;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.secrets.SecretSkulls;
import com.killer560.hub.util.ChestWindows;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundTakeItemEntityPacket;
import net.minecraft.world.entity.ambient.Bat;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.AbstractSkullBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * Secrets and crypts the server has given that Hypixel's tab list, sent once a second, does not count yet; the map's text and the Score Calculator HUD add
 * them meanwhile. Each waits for the next refresh only, which has it or refused it, so nothing is counted twice and no wrong one stays. Alerts, party
 * messages and automation read Hypixel's own figures, but the Autopilot also counts a crypt's kill ({@link #PLANNED}).
 */
public final class EarlyCounts {

    /** How long a click waits for the server's answer, and an early figure for a refresh that does not come. */
    static final long WAIT_MS = 3000L;
    /** What happens this close to a refresh, before or after it, may or may not be in it. */
    private static final long RACE_MS = 150L;

    static final Count SECRETS = new Count();
    static final Count CRYPTS = new Count();
    /** Crypt kills for the Autopilot's plan: kept until the tab rises by them or {@link #WAIT_MS} passes, so a refresh without them refuses nothing. */
    static final Count PLANNED = new Count();

    /** One figure's early events, oldest first. */
    static final class Count {
        private final ArrayDeque<Long> events = new ArrayDeque<>();
        /** What the last refresh had beyond them: a teammate's, or his own whose packet is still to come. */
        private int spare;
        private long spareAt;

        int waiting() { return events.size(); }

        void happened(long now) {
            if (spare > 0 && now - spareAt <= RACE_MS) {
                spare--;
            } else {
                events.add(now);
            }
        }

        void settle(int rise, long now) {
            spare = Math.max(0, rise);
            spareAt = now;
            while (!events.isEmpty() && (spare > 0 || now - events.peek() > RACE_MS)) {
                events.remove();
                spare = Math.max(0, spare - 1);
            }
        }

        /** Takes off what a rise counted, oldest first. */
        void counted(int rise) {
            while (rise-- > 0 && !events.isEmpty()) {
                events.remove();
            }
        }

        void clear() {
            events.clear();
            spare = 0;
        }

        private void expire(long now) {
            while (!events.isEmpty() && now - events.peek() > WAIT_MS) {
                events.remove();
            }
        }
    }

    private record Click(boolean trapped, long at) {
    }

    /** His clicks on closed chests and Wither Essence the server has not answered yet. */
    private static final Map<BlockPos, Click> CLICKS = new HashMap<>();
    /** The run's secrets already counted, by block or entity id, and how many each room gave. */
    private static final Set<Object> GOT = new HashSet<>();
    private static final Map<String, Integer> BY_ROOM = new HashMap<>();

    private EarlyCounts() {
    }

    static void reset() {
        SECRETS.clear();
        CRYPTS.clear();
        PLANNED.clear();
        CLICKS.clear();
        GOT.clear();
        BY_ROOM.clear();
    }

    private static boolean watching(Minecraft client) {
        return client.level != null && client.player != null && DungeonState.isInDungeon() && !DungeonModel.isInBoss()
                && ScoreCalculatorFeature.estimateWanted();
    }

    /** A block click of his as it leaves the client. */
    public static void onBlockClick(BlockPos pos) {
        Minecraft client = Minecraft.getInstance();
        if (!watching(client)) {
            return;
        }
        BlockState state = client.level.getBlockState(pos);
        boolean trapped = state.is(Blocks.TRAPPED_CHEST);
        if (trapped || state.is(Blocks.CHEST) && !ChestWindows.lidOpen(client.level, pos)
                || state.getBlock() instanceof AbstractSkullBlock && !SecretSkulls.isRedstoneKey(client.level, pos)) {
            CLICKS.put(pos.immutable(), new Click(trapped, System.currentTimeMillis()));
        }
    }

    /** Once a tick. The server's yes to a click on a chest is its lid, on the Mimic's its block going; a locked one gets neither. */
    static void tick(Minecraft client) {
        long now = System.currentTimeMillis();
        SECRETS.expire(now);
        CRYPTS.expire(now);
        PLANNED.expire(now);
        if (CLICKS.isEmpty()) {
            return;
        }
        for (Iterator<Map.Entry<BlockPos, Click>> it = CLICKS.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<BlockPos, Click> e = it.next();
            BlockPos pos = e.getKey();
            if (e.getValue().trapped() ? client.level.getBlockState(pos).isAir() : ChestWindows.lidOpen(client.level, pos)) {
                it.remove();
                secret(pos, pos.getX(), pos.getZ());
            } else if (now - e.getValue().at() > WAIT_MS) {
                it.remove();
            }
        }
    }

    /** Wither Essence is answered with a harp note at its block (the skull itself goes a second later); a secret bat's death is heard where it died. */
    static void onSound(ClientboundSoundPacket packet) {
        if (!DungeonState.isInDungeon()) {
            return;
        }
        String sound = packet.getSound().value().location().getPath();
        if (sound.equals("block.note_block.harp")) {
            BlockPos pos = BlockPos.containing(packet.getX(), packet.getY(), packet.getZ());
            if (CLICKS.remove(pos) != null) {
                secret(pos, pos.getX(), pos.getZ());
            }
        } else if (sound.equals("entity.bat.death") && watching(Minecraft.getInstance())) {
            Vec3 at = new Vec3(packet.getX(), packet.getY(), packet.getZ());
            Bat died = null;
            for (Bat bat : Minecraft.getInstance().level.getEntitiesOfClass(Bat.class, AABB.ofSize(at, 6, 6, 6),
                    b -> SecretDrops.isSecretBat(b) && !GOT.contains(b.getId()))) {
                if (died == null || bat.distanceToSqr(at) < died.distanceToSqr(at)) {
                    died = bat;
                }
            }
            if (died != null) {
                secret(died.getId(), at.x, at.z);
            }
        }
    }

    /** Before the packet takes the entity out of the world. */
    public static void onTakeItem(ClientboundTakeItemEntityPacket packet, ClientLevel level) {
        Minecraft client = Minecraft.getInstance();
        if (watching(client) && packet.getPlayerId() == client.player.getId()
                && level.getEntity(packet.getItemId()) instanceof ItemEntity item && SecretDrops.notASecretItem(item) == null) {
            secret(item.getId(), item.getX(), item.getZ());
        }
    }

    /** A crypt's undead or prince was heard to die. */
    public static void cryptDied() {
        if (watching(Minecraft.getInstance())) {
            CRYPTS.happened(System.currentTimeMillis());
            PLANNED.happened(System.currentTimeMillis());
        }
    }

    /** No more than its room has: a puzzle room's reward chest is no secret. */
    private static void secret(Object key, double x, double z) {
        RoomEntry room = RoomDatabase.lookupByName(DungeonModel.roomNameAt(x, z));
        if (room != null && GOT.add(key) && BY_ROOM.merge(room.name, 1, Integer::sum) <= room.secrets) {
            SECRETS.happened(System.currentTimeMillis());
        }
    }

    /** The tab list was read. {@code whole}: all of a new refresh was in it, so what waited is counted or refused; else only a rise is news. */
    static void settle(int secrets, int crypts, boolean whole) {
        long now = System.currentTimeMillis();
        if (whole || secrets != 0) {
            SECRETS.settle(secrets, now);
        }
        if (whole || crypts != 0) {
            CRYPTS.settle(crypts, now);
        }
        PLANNED.counted(crypts);
    }
}
