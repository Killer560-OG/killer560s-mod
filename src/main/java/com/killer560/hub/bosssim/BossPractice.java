package com.killer560.hub.bosssim;

import com.google.gson.JsonObject;
import com.killer560.hub.shared.RecordCatalog;
import com.killer560.hub.shared.SharedRecords;
import com.killer560.hub.shared.SharedWriter;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.AABB;

import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Device practice for the F7 boss sim (simdevpractice-1118): Simon Says or the fourth device (Target) alone in P3, with a
 * Restart button beside the standing spot. The devices are {@link BossDevices}' own (same timings, same lamps and targets);
 * this class only times an attempt, counts misses and says the result. Time runs on the device clock (server ticks): from
 * the Simon Says start press, or the first lit target, to the device's completion. Nothing here runs outside a practice.
 */
public final class BossPractice {
    private static final Logger LOGGER = ModLog.get("killer560smod-bosssim");

    public static final int SS = 1, I4 = 4;
    private static final String[] KEY = {"", "ss", "", "", "i4"};
    private static final String[] NAME = {"", "Simon Says", "", "", "Fourth Device"};

    /**
     * Simon Says: one Restart button on the +z (right, seen from the standing spot facing the device) face of each of the two
     * stacked emerald blocks at x 111, z 96 (y 121 and 122), so the wall block at z 97 is replaced by the button.
     * Fourth device: a button on the side of a block, facing the plate (facing north, the block behind it at z 36).
     */
    private static final BlockPos[] SS_BUTTONS = {new BlockPos(111, 121, 97), new BlockPos(111, 122, 97)};
    private static final BlockPos[] I4_BUTTONS = {new BlockPos(65, 128, 35)};

    private static int device;
    private static BlockPos[] buttons = new BlockPos[0];
    private static ArmorStand label;
    private static boolean[] wasPressed = new boolean[0];
    private static boolean finished;
    /** Device clock at the attempt's first action (-1: not started) and at the last finished Simon Says round. */
    private static int startTick = -1, lastMark;
    private static int clicks, wrong, ignored, shots, hitArrows, hitTargets;
    private static final List<String> rounds = new ArrayList<>();
    private static volatile int lastMs, lastMisses;
    private static final int[] sessionBest = new int[5];
    private static volatile JsonObject data;

    private BossPractice() {
    }

    public static void register() {
        ServerEntityEvents.ENTITY_LOAD.register((e, w) -> {
            if (device == I4 && startTick >= 0 && !finished && e instanceof AbstractArrow) {
                shots++;
            }
        });
    }

    static boolean active() {
        return device != 0;
    }

    /** Sets the device up: the Restart button and its label beside the standing spot, a clean attempt. */
    static void begin(ServerLevel level, int dev) {
        stop();
        device = dev;
        buttons = dev == SS ? SS_BUTTONS : I4_BUTTONS;
        if (dev == I4) {
            BossBlocks.set(level, buttons[0].south(), BossBlocks.of("minecraft:stone_bricks"));
        }
        String state = dev == SS ? "minecraft:stone_button[face=wall,facing=south,powered=false]"
                : "minecraft:stone_button[face=wall,facing=north,powered=false]";
        for (BlockPos b : buttons) {
            BossBlocks.set(level, b, BossBlocks.of(state));
        }
        label = dev == SS ? BossFight.label(111.5, 120.9, 97.6, "§a§lRestart")
                : BossFight.label(buttons[0].getX() + 0.5, buttons[0].getY() + 0.05, buttons[0].getZ() + 0.5, "§a§lRestart");
        wasPressed = new boolean[buttons.length];
        resetAttempt();
        java.util.Arrays.fill(sessionBest, 0);
        if (data == null) {
            SharedWriter.submit(() -> data = SharedRecords.load(SharedRecords.file(RecordCatalog.SIM_DEVICE_PRACTICE)));
        }
        LOGGER.info("[BossSim] {} practice begins, Restart button(s) at {}", NAME[dev], buttons[0].toShortString());
    }

    /** Server thread: the button is read the way the Simon Says buttons are (a press raises POWERED; it pops up 3 ticks later). */
    static void tick(ServerLevel level) {
        for (int i = 0; i < buttons.length; i++) {
            boolean now = BossDevices.powered(level.getBlockState(buttons[i]));
            if (now && !wasPressed[i]) {
                BossDevices.popUp(level, buttons[i], 3);
                restart(level);
            }
            wasPressed[i] = now;
        }
    }

    /** The Restart button: the device back to its start at once (also mid-attempt) and a new attempt timed from zero. */
    static void restart(ServerLevel level) {
        if (device == SS) {
            BossDevices.practiceResetSs(level);
        } else {
            BossDevices.practiceResetTarget(level);
            AABB area = new AABB(55, 115, 30, 80, 140, 55);
            level.getEntitiesOfClass(AbstractArrow.class, area).forEach(AbstractArrow::discard);
        }
        resetAttempt();
        // The client's solvers drop their progress too (client thread): Simon Says' round memory, the i4 hits and Auto i4's targets.
        boolean ss = device == SS;
        net.minecraft.client.Minecraft.getInstance().execute(() -> {
            if (ss) {
                com.killer560.hub.simonsays.SimonSaysFeature.resetForSimRestart();
            } else {
                com.killer560.hub.i4sensors.I4SolverFeature.resetAttempt();
                com.killer560.hub.i4sensors.AutoI4Feature.resetAttempt();
            }
        });
        LOGGER.info("[BossSim] {} practice restarted", NAME[device]);
    }

    private static void resetAttempt() {
        startTick = -1;
        clicks = wrong = ignored = shots = hitArrows = hitTargets = 0;
        finished = false;
        rounds.clear();
    }

    /** The fight ends or practice is left: the label goes (its blocks belong to the arena, rebuilt for the next fight). */
    static void stop() {
        if (label != null && !label.isRemoved()) {
            label.discard();
        }
        forget();
    }

    /** The world is gone: drop the state without touching its entities. */
    static void forget() {
        label = null;
        buttons = new BlockPos[0];
        device = 0;
    }

    // ---- Simon Says hooks (BossDevices) ------------------------------------------------------------------------------

    static void ssStarted() {
        if (device == SS && startTick < 0) {
            startTick = lastMark = BossDevices.now();
        }
    }

    static void ssClick(boolean right) {
        if (device == SS) {
            clicks++;
            wrong += right ? 0 : 1;
        }
    }

    /** A press the device did not take (a button of an old show, a press while it shows or is done). */
    static void ssIgnored() {
        if (device == SS && !finished) {
            ignored++;
        }
    }

    static void ssRound(int round) {
        if (device == SS) {
            int now = BossDevices.now();
            rounds.add(round + " " + secs((now - lastMark) * 50));
            lastMark = now;
        }
    }

    // ---- Target (i4) hooks -------------------------------------------------------------------------------------------

    /** A new attempt on the plate. */
    static void i4Reset() {
        if (device == I4) {
            startTick = -1;
            shots = hitArrows = hitTargets = 0;
        }
    }

    static void i4Shown() {
        if (device == I4 && startTick < 0) {
            startTick = BossDevices.now();
        }
    }

    static void i4Hit(int arrows) {
        if (device == I4) {
            hitArrows += arrows;
            hitTargets++;
        }
    }

    // ---- the result --------------------------------------------------------------------------------------------------

    /** The device's own completion (BossDevices.done); another section's device is not this practice's. */
    static void finished(ServerLevel level, int section) {
        if (finished || section != device || startTick < 0) {
            return;
        }
        finished = true;
        int ms = (BossDevices.now() - startTick) * 50;
        boolean ss = device == SS;
        int misses = ss ? wrong : Math.max(0, Math.max(shots, hitArrows) - hitArrows);
        lastMs = ms;
        lastMisses = misses;
        int pb = pbMs(device);
        boolean newPb = pb <= 0 || ms < pb;
        sessionBest[device] = sessionBest[device] <= 0 ? ms : Math.min(sessionBest[device], ms);
        save(KEY[device], newPb ? ms : pb);
        ModChat.send("Practice", ModChat.text(NAME[device] + ": "), ModChat.value(secs(ms)),
                ModChat.text("   Misses: "), misses == 0 ? ModChat.good("0") : ModChat.bad(String.valueOf(misses)),
                ModChat.text(ss ? "   Clicks: " : "   Arrows: "), ModChat.value(String.valueOf(ss ? clicks : Math.max(shots, hitArrows))),
                ss && ignored > 0 ? ModChat.dim(" (ignored " + ignored + ")") : ModChat.text(""));
        if (ss) {
            ModChat.send("Practice", ModChat.text("Rounds: "), ModChat.value(String.join("   ", rounds)));
        } else {
            int arrows = Math.max(shots, hitArrows);
            ModChat.send("Practice", ModChat.text("Targets: "), ModChat.value(hitTargets + "/9"), ModChat.text("   Accuracy: "),
                    ModChat.value((arrows == 0 ? 100 : hitArrows * 100 / arrows) + "%"));
        }
        ModChat.send("Practice", ModChat.text("Session best: "), ModChat.value(secs(sessionBest[device])),
                ModChat.text("   Personal best: "), ModChat.value(secs(newPb ? ms : pb)),
                newPb ? ModChat.good(pb <= 0 ? "  First time!" : "  New personal best!") : ModChat.text(""));
        LOGGER.info("[BossSim] {} practice done in {} ms, {} miss(es), {} click(s)/arrow(s)", NAME[device], ms, misses,
                ss ? clicks : Math.max(shots, hitArrows));
    }

    private static String secs(int ms) {
        return String.format(Locale.ROOT, "%.2fs", ms / 1000.0);
    }

    /** The saved personal best for {@code dev} in ms, or 0. */
    public static int pbMs(int dev) {
        JsonObject d = data;
        return d != null && d.has(KEY[dev]) && d.get(KEY[dev]).isJsonObject() && d.getAsJsonObject(KEY[dev]).has("bestMs")
                ? d.getAsJsonObject(KEY[dev]).get("bestMs").getAsInt() : 0;
    }

    /** Records an attempt: the best time (smaller wins) and one more run, merged into the shared store off this thread. */
    private static void save(String key, int bestMs) {
        JsonObject d = data == null ? new JsonObject() : data.deepCopy();
        JsonObject e = d.has(key) && d.get(key).isJsonObject() ? d.getAsJsonObject(key) : new JsonObject();
        e.addProperty("bestMs", bestMs);
        e.addProperty("runs", (e.has("runs") ? e.get("runs").getAsInt() : 0) + 1);
        d.add(key, e);
        data = d;
        SharedWriter.submit(() -> data = SharedRecords.save(SharedRecords.file(RecordCatalog.SIM_DEVICE_PRACTICE), d));
    }

    /** Testkit: forgets the in-memory record and reads the file again (what a restart does). */
    public static void reloadForTest() {
        SharedWriter.drain(5000);
        data = SharedRecords.load(SharedRecords.file(RecordCatalog.SIM_DEVICE_PRACTICE));
    }

    /** Testkit: the attempt as it stands. */
    public static String stats() {
        return "dev=" + device + " started=" + (startTick >= 0) + " clicks=" + clicks + " wrong=" + wrong + " ignored=" + ignored
                + " shots=" + shots + " arrowHits=" + hitArrows + " targets=" + hitTargets + " finished=" + finished
                + " lastMs=" + lastMs + " lastMisses=" + lastMisses + " rounds=" + rounds.size();
    }

    /** Testkit: the Restart button blocks as x,y,z triples (empty when no practice runs). */
    public static int[][] buttonsAt() {
        int[][] out = new int[buttons.length][];
        for (int i = 0; i < out.length; i++) {
            out[i] = new int[]{buttons[i].getX(), buttons[i].getY(), buttons[i].getZ()};
        }
        return out;
    }

    /** Testkit: the first Restart button's block, or null. */
    public static int[] buttonAt() {
        return buttons.length == 0 ? null : new int[]{buttons[0].getX(), buttons[0].getY(), buttons[0].getZ()};
    }
}
