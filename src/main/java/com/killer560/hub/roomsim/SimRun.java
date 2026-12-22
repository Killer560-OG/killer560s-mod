package com.killer560.hub.roomsim;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import java.util.Locale;

/**
 * A full run: locked in the entrance until a countdown finishes, then timed. It starts by itself when a whole floor has
 * been built ({@link #autoStart}). The clock starts when the door OPENS, so the countdown is not run time.
 */
public final class SimRun {

    /** Countdown length in seconds. */
    private static final int COUNTDOWN_SECONDS = 3;
    private static final int TICKS_PER_SECOND = 20;

    private static boolean armed;
    private static int ticksLeft;
    private static int lastSecondAnnounced = -1;
    private static long startedAtMs;
    private static boolean running;
    /** Whether the countdown has ever reached GO on this floor: a latch, unlike {@link #running}, which {@link #begin} resets. */
    private static boolean everStarted;
    /** Live mobs went down at a GO on this floor: a later begin (/simbuild run, a test) restarts the clock, not the floor. */
    private static boolean mobsPlaced;
    private static BlockPos entranceDoor;

    private SimRun() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(
                FeatureGuard.start("SimRun.tick", SimRun::tick));
    }

    /** Starts the run once a whole floor has finished building; client thread, after the floor is published. A single room never starts a run. */
    public static void autoStart(Minecraft client) {
        if (!SimState.canAct(client) || !SimState.isGeneratedFloor()) return;
        // A floor with mobs: its wither doors and key rooms, before the countdown (SimMobFloor).
        SimMobFloor.onFloorReady(client);
        begin(client, SimBuilder.entranceDoor());
    }

    /**
     * Starts the countdown, with the entrance door shut.
     *
     * @param door the entrance door to hold closed, or null if the map has none yet
     */
    public static void begin(Minecraft client, BlockPos door) {
        if (!SimState.canAct(client)) {
            ModChat.send("Sim", ModChat.text("Not in the sim."));
            return;
        }
        // Checked here as well as in requires(): begin() is also reached from the menu.
        if (!SimState.isGeneratedFloor()) {
            ModChat.send("Sim", ModChat.text("A run needs a whole floor - this is a single room."));
            return;
        }
        entranceDoor = door;
        armed = true;
        running = false;
        ticksLeft = COUNTDOWN_SECONDS * TICKS_PER_SECOND;
        lastSecondAnnounced = -1;
        // The Sim Teammates start the run in the start room with him (placed again round him on the next server tick).
        SimTeammates.reset();
        com.killer560.hub.doorkeys.DungeonKeys.newRun();
        ModChat.send("Sim", ModChat.text("Run starting in "), ModChat.value(String.valueOf(COUNTDOWN_SECONDS)),
                ModChat.text("..."));
    }

    /** Stops a run and forgets the clock, for leaving the sim or restarting. */
    public static void reset() {
        armed = false;
        running = false;
        everStarted = false;
        mobsPlaced = false;
        ticksLeft = 0;
        lastSecondAnnounced = -1;
        entranceDoor = null;
    }

    public static boolean isRunning() { return running; }

    /** Whether a run has started on this floor - true from GO until the next map is built. */
    public static boolean hasStarted() { return everStarted; }

    /** Ticks left on the countdown, 0 once the door has opened. Also what the HUD reads. */
    public static int countdownTicks() { return ticksLeft; }

    /** True between {@link #begin} and the end of the run - the countdown is only ticked while armed. */
    public static boolean isArmed() { return armed; }

    /** Milliseconds since the door opened, or 0 when no run is under way. */
    public static long elapsedMs() { return running ? System.currentTimeMillis() - startedAtMs : 0L; }

    private static void tick(Minecraft client) {
        if (!armed || !SimState.canAct(client)) return;
        if (ticksLeft > 0) {
            ticksLeft--;
            int second = (ticksLeft + TICKS_PER_SECOND - 1) / TICKS_PER_SECOND;
            // Announced on the change, not every tick: a countdown that says "3" twenty times is noise.
            if (second != lastSecondAnnounced && second > 0) {
                lastSecondAnnounced = second;
                ModChat.send("Sim", ModChat.value(String.valueOf(second)));
                if (second == 1) {
                    SimMobFloor.onOneSecond(client);
                }
            }
            return;
        }
        if (!running) {
            running = true;
            everStarted = true;
            startedAtMs = System.currentTimeMillis();
            // The whole gate, not just the one registered door.
            SimDoors.openEntranceGate(client, entranceDoor);
            ModChat.send("Sim", ModChat.text("GO"));
            if (!mobsPlaced) {
                mobsPlaced = SimLiveMobs.isOn();
                SimMobFloor.onGo(client);
                SimLiveMobs.onRunStart(client);
            }
        }
    }

    /** A readable run time, for whatever ends up showing it. */
    public static String elapsedText() {
        long ms = elapsedMs();
        return String.format(Locale.US, "%d:%05.2f", ms / 60000, (ms % 60000) / 1000.0);
    }
}
