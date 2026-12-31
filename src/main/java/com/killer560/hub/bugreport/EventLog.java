package com.killer560.hub.bugreport;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.EventRing;
import com.killer560.hub.util.ModLog;
import net.minecraft.ChatFormatting;
import net.minecraft.world.entity.Entity;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import org.slf4j.Logger;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * The Minecraft side of the bug report's event recorder ({@link EventRing} holds the events): one client-tick sampler, the
 * outgoing and incoming packet taps ({@code bugreport/mixin}), the settings-changed diff and the text a report gets.
 * Runs whenever {@link BugReportConfig#isRecordEvents()} is on (default ON, local memory only; nothing leaves the PC until
 * the player sends a report). Per tick it reads a few fields and compares them with the last values; it allocates nothing
 * (the room lookup runs only when the player enters another 32-block slot).
 */
public final class EventLog {

    private static final Logger LOGGER = ModLog.get("killer560smod-bugreport");
    private static final GarbageCollectorMXBean[] GC = ManagementFactory.getGarbageCollectorMXBeans().toArray(new GarbageCollectorMXBean[0]);
    /** Packet class -> EventRing out sub-kind (0 = not recorded: the movement packets are most of them). */
    private static final ClassValue<Integer> OUT = new ClassValue<>() {
        @Override
        protected Integer computeValue(Class<?> type) {
            String n = type.getSimpleName();
            if (n.contains("UseItemOn")) return 1;
            if (n.equals("ServerboundUseItemPacket")) return 2;
            if (n.contains("PlayerAction")) return 3;
            if (n.contains("ContainerClick")) return 4;
            if (n.contains("ContainerClose")) return 5;
            if (n.contains("SetCarriedItem")) return 6;
            if (n.contains("Attack") || n.contains("Interact") && !n.contains("Entity") || n.equals("ServerboundInteractPacket")) return 7;
            if (n.contains("Swing") || n.contains("Punch")) return 8;
            if (n.contains("AcceptTeleport")) return 9;
            if (n.contains("ChatCommand")) return 10;
            return 0;
        }
    };
    /** The last blocks we clicked or dug (x/y/z packed, time), so the server's answer is recorded; no other block update is. */
    private static final long[] OWN_POS = new long[16];
    private static final long[] OWN_MS = new long[16];
    private static int ownNext;
    /** The attack or interact last handed to {@code send}, until the connection takes it; its entity id. */
    private static Packet<?> unsent;
    private static int unsentId;
    private static String unsentWhat;
    /** The last class that read {@link #unsent} on its way out. */
    private static String reader;
    /** A click on a terminal's stand no packet has been made for yet: what it held, or null. */
    private static String clicked;
    private static int clickedId;
    private static final Map<String, Map<String, Integer>> CONFIG_BASE = new HashMap<>();

    private static long lastNanos;
    private static int lastLevel;
    private static float lx = Float.NaN, ly, lz, lyaw, lpitch;
    private static int lbits = -1;
    private static int lastSlotKey = Integer.MIN_VALUE;
    private static String lastFloor;
    private static boolean lastBoss;
    private static int lastPing = -1000;
    private static long gcMs;
    private static long lastSetTimeMs;

    private EventLog() {
    }

    /** Applies the switch (settings load, the screen's toggle): allocates or releases the ring. */
    public static void apply(boolean on) {
        EventRing.enable(on);
        if (on) {
            LOGGER.info("[EventLog] event recorder on: {} events, {} MB", EventRing.CAP, EventRing.bytesInUse() >> 20);
        }
    }

    /** END_CLIENT_TICK. */
    public static void tick(Minecraft mc) {
        boolean want = BugReportConfig.getInstance().isRecordEvents();
        if (want != EventRing.on) apply(want);
        if (!want) return;
        int t = EventRing.tick + 1;
        EventRing.tick = t;
        notSent();
        long now = System.nanoTime();
        long gap = (now - lastNanos) / 1_000_000L;
        if (lastNanos != 0 && gap > 250) EventRing.rec(EventRing.K_STALL, (int) gap, 0, 0, 0, 0);
        lastNanos = now;
        LocalPlayer p = mc.player;
        int level = mc.level == null ? 0 : System.identityHashCode(mc.level);
        if (level != lastLevel) {
            lastLevel = level;
            EventRing.rec(EventRing.K_WORLD, level == 0 ? 0 : 1, level, 0, 0, 0);
            lastSlotKey = Integer.MIN_VALUE;
            ownNext = 0;
            java.util.Arrays.fill(OWN_MS, 0L);
        }
        if (p == null) return;
        if ((t & 1) == 0) {
            float x = (float) p.getX(), y = (float) p.getY(), z = (float) p.getZ(), yaw = p.getYRot(), pitch = p.getXRot();
            int bits = ((short) Math.round(pitch * 100) & 0xFFFF) | (p.getInventory().getSelectedSlot() & 15) << 16
                    | (p.onGround() ? 1 << 20 : 0) | (p.isSprinting() ? 1 << 21 : 0) | (p.isShiftKeyDown() ? 1 << 22 : 0);
            if (x != lx || y != ly || z != lz || yaw != lyaw || bits != lbits) {
                lx = x; ly = y; lz = z; lyaw = yaw; lbits = bits;
                EventRing.rec(EventRing.K_POS, Float.floatToRawIntBits(x), Float.floatToRawIntBits(y), Float.floatToRawIntBits(z),
                        Float.floatToRawIntBits(yaw), bits);
            }
        }
        if (t % 10 == 0 && com.killer560.hub.modules.Modules.installed("lib-dungeon")) {
            String floor = DungeonState.getFloor();
            if (floor == null ? lastFloor != null : !floor.equals(lastFloor)) {
                EventRing.rec(EventRing.K_FLOOR, EventRing.str(floor == null ? "none" : floor), EventRing.str(lastFloor == null ? "none" : lastFloor), 0, 0, 0);
                LOGGER.info("[EventLog] dungeon floor {} (was {})", floor, lastFloor);
                lastFloor = floor;
            }
            boolean boss = DungeonState.isBossPhaseActive();
            if (boss != lastBoss) {
                lastBoss = boss;
                EventRing.rec(EventRing.K_PHASE, boss ? 1 : 0, 0, 0, 0, 0);
            }
            if (floor != null) {
                int key = Math.floorDiv((int) lx + 200, 32) * 64 + Math.floorDiv((int) lz + 200, 32);
                if (key != lastSlotKey) {
                    lastSlotKey = key;
                    int idx = com.killer560.hub.dungeon.DungeonModel.currentRoomIndex();
                    EventRing.rec(EventRing.K_ROOM, idx, EventRing.str(com.killer560.hub.dungeon.DungeonModel.currentRoomType()), 0, 0, 0);
                }
            }
        }
        if (t % 20 == 0) {
            int ping = com.killer560.hub.util.PingTracker.hasMeasurement() ? com.killer560.hub.util.PingTracker.measuredMs() : -1;
            if (Math.abs(ping - lastPing) >= 10) {
                lastPing = ping;
                EventRing.rec(EventRing.K_PING, ping, 0, 0, 0, 0);
            }
            long total = 0;
            for (GarbageCollectorMXBean g : GC) total += Math.max(0, g.getCollectionTime());
            if (gcMs != 0 && total - gcMs >= 50) EventRing.rec(EventRing.K_GC, (int) (total - gcMs), 0, 0, 0, 0);
            gcMs = total;
        }
    }

    /** Every packet we send (client thread), from {@code bugreport/mixin/EventLogSendMixin}. */
    public static void onSend(Packet<?> packet) {
        if (!EventRing.on) return;
        int sub = OUT.get(packet.getClass());
        if (sub == 0) return;
        int who = ActionGate.claimantIdNow();
        int b = 0, c = 0, d = 0, e = 0;
        BlockPos pos = null;
        if (packet instanceof ServerboundUseItemOnPacket u) {
            var hit = com.killer560.hub.compat.McPackets.useItemOnHitResult(u);
            pos = hit.getBlockPos();
            e = hit.getDirection().ordinal();
        } else if (packet instanceof ServerboundPlayerActionPacket a) {
            pos = a.getPos();
            e = a.getAction().ordinal();
        } else if (packet instanceof ServerboundContainerClickPacket k) {
            b = k.containerId(); c = k.slotNum(); d = k.buttonNum(); e = ((Enum<?>) k.containerInput()).ordinal();
        } else if (packet instanceof ServerboundSetCarriedItemPacket s) {
            b = s.getSlot();
        } else if (sub == 7) {
            clicked = null;
            notSent();
            b = packet instanceof ServerboundAttackPacket a ? a.entityId() : ((ServerboundInteractPacket) packet).entityId();
            var level = Minecraft.getInstance().level;
            unsentWhat = describe(level == null ? null : level.getEntity(b));
            c = EventRing.text(unsentWhat);
            reader = null;
            e = packet instanceof ServerboundAttackPacket ? 1 : 0;
            unsent = packet;
            unsentId = b;
        }
        if (pos != null) {
            b = pos.getX(); c = pos.getY(); d = pos.getZ();
            OWN_POS[ownNext] = pos.asLong();
            OWN_MS[ownNext] = System.currentTimeMillis();
            ownNext = (ownNext + 1) & 15;
        }
        EventRing.rec(EventRing.K_OUT, sub | who << 8, b, c, d, e);
    }

    /** The use or attack key just acted, before anything could cancel it. */
    public static void onClick(Minecraft mc) {
        if (!EventRing.on || !(mc.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit)) return;
        String what = describe(hit.getEntity());
        if (isTerminal(what)) {
            clicked = what;
            clickedId = hit.getEntity().getId();
        }
    }

    /** {@code packet} was asked for its entity; nothing asks between the connection's own handling and the wire. */
    public static void onRead(Object packet) {
        if (packet == unsent && packet != null && Minecraft.getInstance().isSameThread()) reader = ClickBlame.caller();
    }

    private static boolean isTerminal(String what) {
        return what.endsWith("\"");
    }

    /** What an attack or interact was aimed at: the type, and only for a terminal's own stands their fixed text. */
    private static String describe(Entity target) {
        if (target == null) return "no such entity";
        String type = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).getPath();
        String name = target.getCustomName() == null ? "" : ChatFormatting.stripFormatting(target.getCustomName().getString());
        return "Inactive Terminal".equals(name) || "CLICK HERE".equals(name) ? type + " \"" + name + "\"" : type;
    }

    /** From {@code bugreport/mixin/EventLogWireMixin}: the connection took this packet. */
    public static void onWire(Packet<?> packet) {
        if (packet == unsent) unsent = null;
    }

    private static void notSent() {
        if (unsent != null) ClickBlame.lost(true, unsentId, unsentWhat, reader, isTerminal(unsentWhat));
        else if (clicked != null) ClickBlame.lost(false, clickedId, clicked, null, true);
        unsent = null;
        clicked = null;
    }

    /** A block update from the server (client thread): recorded only when it answers a block we clicked or dug a moment ago. */
    public static void onBlockUpdate(BlockPos pos, int stateId) {
        if (!EventRing.on) return;
        long key = pos.asLong(), now = System.currentTimeMillis();
        for (int i = 0; i < OWN_POS.length; i++) {
            if (OWN_POS[i] == key && now - OWN_MS[i] < 3000) {
                EventRing.rec(EventRing.K_BLOCK, (int) (now - OWN_MS[i]), pos.getX(), pos.getY(), pos.getZ(), stateId);
                OWN_MS[i] = 0;
                return;
            }
        }
    }

    /** A container the server opened (0) or closed (1). */
    public static void onContainer(int what, int id, String title) {
        if (EventRing.on) EventRing.rec(EventRing.K_CONT, what, id, title == null ? -1 : EventRing.text(title), 0, 0);
    }

    /** The server's once-a-second time packet: a long silence is a server tick gap. */
    public static void onServerTime() {
        long now = System.currentTimeMillis();
        long gap = now - lastSetTimeMs;
        lastSetTimeMs = now;
        if (EventRing.on && gap > 2500 && gap < 600_000) EventRing.rec(EventRing.K_SRVGAP, (int) gap, 0, 0, 0, 0);
    }

    /** Every server position packet ({@code ServerCorrections.noteServerMove}). */
    public static void onServerMove(double dx, double dy, double dz) {
        if (EventRing.on) EventRing.rec(EventRing.K_SRVPOS, (int) Math.round(dx * 100), (int) Math.round(dy * 100), (int) Math.round(dz * 100), 0, 0);
    }

    /** A setting file is about to be written ({@code ConfigJson.write}, on its writer thread): every changed value is an event; secrets and text show no value. */
    public static synchronized void configSaved(Path file, String json) {
        if (!EventRing.on) return;
        JsonObject now = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        String name = file.getFileName().toString().replaceFirst("^killer560smod-", "").replaceFirst("\\.json$", "");
        Map<String, Integer> next = new HashMap<>();
        Map<String, String> shown = new HashMap<>();
        flatten("", now, next, shown, 0);
        Map<String, Integer> old = CONFIG_BASE.get(name);
        if (old == null) {
            try { // not ConfigJson.read: that knows the new text already, and a file held right now would not be saved any more
                JsonObject disk = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(file)).getAsJsonObject();
                Map<String, Integer> before = new HashMap<>();
                flatten("", disk, before, new HashMap<>(), 0);
                old = before;
            } catch (Exception missingOrHeld) { // nothing to compare with
            }
        }
        if (old != null) {
            for (Map.Entry<String, Integer> en : next.entrySet()) {
                if (!en.getValue().equals(old.get(en.getKey()))) {
                    EventRing.rec(EventRing.K_CONFIG, EventRing.text(name + " " + en.getKey() + " = " + shown.get(en.getKey())), 0, 0, 0, 0);
                }
            }
        }
        if (CONFIG_BASE.size() < 400) CONFIG_BASE.put(name, next);
    }

    private static void flatten(String path, JsonObject o, Map<String, Integer> hashes, Map<String, String> shown, int depth) {
        for (Map.Entry<String, JsonElement> en : o.entrySet()) {
            String key = path.isEmpty() ? en.getKey() : path + "." + en.getKey();
            JsonElement v = en.getValue();
            if (v.isJsonObject() && depth < 3) {
                flatten(key, v.getAsJsonObject(), hashes, shown, depth + 1);
                continue;
            }
            hashes.put(key, v.hashCode());
            boolean plain = v.isJsonPrimitive() && (v.getAsJsonPrimitive().isBoolean() || v.getAsJsonPrimitive().isNumber());
            shown.put(key, plain ? v.toString() : "(changed)");
        }
    }
}
