package com.killer560.hub.terminals;

import com.killer560.hub.modules.Activities;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.PlaceRotationGuard;
import com.killer560.hub.util.ViewFreeze;
import com.killer560.hub.util.aimbank.CountLook;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Camera Drift (cheat, Auto Terminals): after each auto click the camera eases a little way inside a cone around the
 * direction from the click before to this one. Whole mouse counts through vanilla's own mouse turn, never further than
 * {@link #MAX_DEG} from where the terminal opened, and never while something else owns the look.
 */
final class CameraDrift {

    static final double MAX_DEG = 4.0;
    static final double CONE_DEG = 18.0;
    private static final double DEG_PER_CELL = 0.35;
    private static final double MAX_STEP_DEG = 1.6;
    /** Spring rate (1/s): a step is about 90% done after 0.45 s. */
    private static final double OMEGA = 9.0;
    private static final double MAX_FRAME_S = 0.1;

    private static final CountLook LOOK = new CountLook();
    private static double targetYaw;
    private static double targetPitch;
    private static double yaw;
    private static double pitch;
    private static double yawSpeed;
    private static double pitchSpeed;
    private static long lastFrameNanos;

    private CameraDrift() {
    }

    /** A new terminal: the drift is measured from the look it opened with. */
    static void begin() {
        targetYaw = targetPitch = yaw = pitch = yawSpeed = pitchSpeed = 0;
        lastFrameNanos = 0;
        double f = Minecraft.getInstance().options.sensitivity().get() * 0.6 + 0.2;
        LOOK.begin(0, 0, f * f * f * 8.0 * 0.15);
    }

    /** Auto Terminals clicked {@code slot} after {@code prev} (-1: its first click, no direction yet). */
    static void clicked(int prev, int slot) {
        if (prev < 0 || prev == slot || !TerminalSolverConfig.getInstance().isCameraDrift()) return;
        int cols = slot % TerminalSolverFeature.GRID_COLUMNS - prev % TerminalSolverFeature.GRID_COLUMNS;
        int rows = slot / TerminalSolverFeature.GRID_COLUMNS - prev / TerminalSolverFeature.GRID_COLUMNS;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double heading = Math.atan2(rows, cols) + Math.toRadians(r.nextDouble(-CONE_DEG, CONE_DEG));
        double dx = Math.cos(heading);
        double dy = Math.sin(heading);
        double step = Math.min(MAX_STEP_DEG, Math.hypot(cols, rows) * DEG_PER_CELL * r.nextDouble(0.75, 1.25));
        // Shortened along its own heading at the edge of the circle, so a cut step still points inside the cone.
        double along = targetYaw * dx + targetPitch * dy;
        double inside = MAX_DEG * MAX_DEG - targetYaw * targetYaw - targetPitch * targetPitch;
        step = Math.min(step, Math.max(0, Math.sqrt(Math.max(0, along * along + inside)) - along));
        targetYaw += dx * step;
        targetPitch += dy * step;
    }

    /** Every frame of a terminal Auto Terminals is clicking. */
    static void frame() {
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 0 : Math.min(MAX_FRAME_S, (now - lastFrameNanos) / 1.0e9);
        lastFrameNanos = now;
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client.player;
        if (player == null || lookTaken(client, player)) {
            yawSpeed = pitchSpeed = 0;
            return;
        }
        double decay = Math.exp(-OMEGA * dt);
        double gap = yaw - targetYaw;
        double push = (yawSpeed + OMEGA * gap) * dt;
        yaw = targetYaw + (gap + push) * decay;
        yawSpeed = (yawSpeed - OMEGA * push) * decay;
        gap = pitch - targetPitch;
        push = (pitchSpeed + OMEGA * gap) * dt;
        pitch = targetPitch + (gap + push) * decay;
        pitchSpeed = (pitchSpeed - OMEGA * push) * decay;
        LOOK.to(yaw, pitch);
        if (LOOK.stepX() != 0 || LOOK.stepY() != 0) {
            // Entity.turn is the mouse's own path: it takes counts / 0.15 and keeps pitch within -90..90.
            player.turn(LOOK.stepX() * LOOK.dpc() / 0.15, LOOK.stepY() * LOOK.dpc() / 0.15);
        }
    }

    /** Something else owns the look, or a turn now would bend his walk or a use that is going out. */
    private static boolean lookTaken(Minecraft client, LocalPlayer player) {
        Input keys = player.input.keyPresses;
        return keys.forward() || keys.backward() || keys.left() || keys.right() || player.isPassenger()
                || ViewFreeze.isHeld() || ActionGate.hisUseGoesThisTick(client)
                || PlaceRotationGuard.useSinceMove() || PlaceRotationGuard.acceptSinceMove() || Activities.anyDriving();
    }
}
