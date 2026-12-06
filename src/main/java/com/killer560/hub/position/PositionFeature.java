package com.killer560.hub.position;

import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import com.killer560.hub.util.ViewFreeze;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Advanced Position HUD: one movable element showing exact X/Y/Z at 0-8 decimals plus optional facing, block position
 * and velocity lines. Yaw is the raw uncapped {@code getYRot()} with the wrapped value in brackets; display only. Formatters
 * are cached per decimal count and lines rebuilt only when a tracked input changes (render thread only).
 */
public final class PositionFeature {
    /** AP3 lives in the legacy module; a jar without it has no AP3 camera to show. */
    private static final boolean AP3 = com.killer560.hub.modules.Modules.installed("legacy");

    public static final String HUD_ID = "advanced_position";

    private static final DecimalFormat[] FORMATTERS = new DecimalFormat[PositionConfig.MAX_DECIMAL_PLACES + 1];
    private static final StringBuilder LINE_BUILDER = new StringBuilder(48);

    private static boolean cacheValid = false;
    private static double lastX = Double.NaN;
    private static double lastY = Double.NaN;
    private static double lastZ = Double.NaN;
    private static float lastYaw;
    /** The real body yaw and whether the camera was held, shown only during a freeze; part of the cache key. */
    private static float lastBodyYaw;
    private static boolean lastFrozen;
    private static float lastPitch;
    private static double lastVelX;
    private static double lastVelY;
    private static double lastVelZ;
    private static int lastBlockX;
    private static int lastBlockY;
    private static int lastBlockZ;
    private static int lastDecimalPlaces = -1;
    private static boolean lastShowFacing;
    private static boolean lastShowBlock;
    private static boolean lastShowVelocity;
    private static String[] lastLines = new String[0];
    private static String xLine;
    private static String yLine;
    private static String zLine;
    private static String yawLine;
    private static String pitchLine;
    private static String blockLine;
    private static String velocityLine;

    private PositionFeature() {
    }

    /** Fixed-decimal formatter per {@code decimalPlaces}, built once; {@link Locale#ROOT} keeps a plain '.'. */
    private static DecimalFormat formatter(int decimalPlaces) {
        int idx = Math.max(PositionConfig.MIN_DECIMAL_PLACES, Math.min(PositionConfig.MAX_DECIMAL_PLACES, decimalPlaces));
        DecimalFormat fmt = FORMATTERS[idx];
        if (fmt == null) {
            StringBuilder pattern = new StringBuilder("0");
            if (idx > 0) {
                pattern.append('.');
                for (int i = 0; i < idx; i++) {
                    pattern.append('0');
                }
            }
            fmt = new DecimalFormat(pattern.toString(), DecimalFormatSymbols.getInstance(Locale.ROOT));
            fmt.setGroupingUsed(false);
            FORMATTERS[idx] = fmt;
        }
        return fmt;
    }

    private static String format(double value, int decimalPlaces) { return formatter(decimalPlaces).format(value); }

    /** Builds (or reuses) the current set of HUD lines. Package-visible for the settings tab preview. */
    static String[] lines(PositionConfig cfg, LocalPlayer player) {
        int decimalPlaces = cfg.getDecimalPlaces();
        boolean showFacing = cfg.isShowFacing();
        boolean showBlock = cfg.isShowBlock();
        boolean showVelocity = cfg.isShowVelocity();

        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        // While the camera is held the yaw shown is where he is LOOKING; the body yaw (what the server gets) follows it.
        float bodyYaw = player.getYRot();
        float bodyPitch = player.getXRot();
        float heldYaw = ViewFreeze.viewYaw();
        float heldPitch = ViewFreeze.viewPitch();
        if (AP3 && com.killer560.hub.ap3.Ap3FreezeState.isFrozen()) {
            // Freeze State keeps its own free camera (Ap3FreezeState.turnView); its view is what /ap3 add records.
            heldYaw = com.killer560.hub.ap3.Ap3FreezeState.viewYaw();
            heldPitch = com.killer560.hub.ap3.Ap3FreezeState.viewPitch();
        } else if (AP3 && Float.isNaN(heldYaw)) {
            // AP3's own free camera while a walk or align turns the real body (Ap3Executor.frozenViewYaw/Pitch).
            float apYaw = com.killer560.hub.ap3.Ap3Executor.frozenViewYaw();
            float apPitch = com.killer560.hub.ap3.Ap3Executor.frozenViewPitch();
            if (!Float.isNaN(apYaw) && !Float.isNaN(apPitch)) {
                heldYaw = apYaw;
                heldPitch = apPitch;
            }
        }
        boolean frozen = !Float.isNaN(heldYaw) && !Float.isNaN(heldPitch);
        float yaw = frozen ? heldYaw : bodyYaw;
        float pitch = frozen ? heldPitch : bodyPitch;
        Vec3 velocity = showVelocity ? shownVelocity(player) : Vec3.ZERO;
        BlockPos block = showBlock ? player.blockPosition() : BlockPos.ZERO;

        if (cacheValid && lastX == x && lastY == y && lastZ == z && lastYaw == yaw && lastPitch == pitch
                && lastFrozen == frozen && (!frozen || lastBodyYaw == bodyYaw)
                && lastDecimalPlaces == decimalPlaces && lastShowFacing == showFacing
                && lastShowBlock == showBlock && lastShowVelocity == showVelocity
                && (!showVelocity || (lastVelX == velocity.x && lastVelY == velocity.y && lastVelZ == velocity.z))
                && (!showBlock || (lastBlockX == block.getX() && lastBlockY == block.getY() && lastBlockZ == block.getZ()))) {
            return lastLines;
        }

        // Only lines whose own inputs changed are re-formatted, so turning rebuilds the Yaw line alone.
        boolean settingsSame = cacheValid && lastDecimalPlaces == decimalPlaces;
        if (!settingsSame || lastX != x || xLine == null) {
            xLine = coordLine("X", x, decimalPlaces);
        }
        if (!settingsSame || lastY != y || yLine == null) {
            yLine = coordLine("Y", y, decimalPlaces);
        }
        if (!settingsSame || lastZ != z || zLine == null) {
            zLine = coordLine("Z", z, decimalPlaces);
        }
        int count = 3 + (showFacing ? 2 : 0) + (showBlock ? 1 : 0) + (showVelocity ? 1 : 0);
        String[] out = new String[count];
        int i = 0;
        out[i++] = xLine;
        out[i++] = yLine;
        out[i++] = zLine;
        if (showFacing) {
            if (!settingsSame || !lastShowFacing || yawLine == null || lastYaw != yaw || lastFrozen != frozen
                    || (frozen && lastBodyYaw != bodyYaw)) {
                float wrappedYaw = Mth.wrapDegrees(yaw);
                LINE_BUILDER.setLength(0);
                LINE_BUILDER.append("§6Yaw §f").append(format(yaw, decimalPlaces))
                        .append(" (").append(format(wrappedYaw, decimalPlaces)).append(')');
                if (frozen) {
                    LINE_BUILDER.append(" §8body ").append(format(bodyYaw, decimalPlaces));
                }
                yawLine = LINE_BUILDER.toString();
            }
            out[i++] = yawLine;

            if (!settingsSame || !lastShowFacing || pitchLine == null || lastPitch != pitch) {
                LINE_BUILDER.setLength(0);
                LINE_BUILDER.append("§6Pitch §f").append(format(pitch, decimalPlaces));
                pitchLine = LINE_BUILDER.toString();
            }
            out[i++] = pitchLine;
        }
        if (showBlock) {
            if (!cacheValid || !lastShowBlock || blockLine == null || lastBlockX != block.getX()
                    || lastBlockY != block.getY() || lastBlockZ != block.getZ()) {
                LINE_BUILDER.setLength(0);
                LINE_BUILDER.append("§6Block: §f").append(block.getX()).append(", ")
                        .append(block.getY()).append(", ").append(block.getZ());
                blockLine = LINE_BUILDER.toString();
            }
            out[i++] = blockLine;
        }
        if (showVelocity) {
            if (!settingsSame || !lastShowVelocity || velocityLine == null || lastVelX != velocity.x
                    || lastVelY != velocity.y || lastVelZ != velocity.z) {
                LINE_BUILDER.setLength(0);
                LINE_BUILDER.append("§6Velocity: §fX ").append(format(velocity.x, decimalPlaces))
                        .append(" Y ").append(format(velocity.y, decimalPlaces))
                        .append(" Z ").append(format(velocity.z, decimalPlaces));
                velocityLine = LINE_BUILDER.toString();
            }
            out[i++] = velocityLine;
        }

        lastX = x;
        lastY = y;
        lastZ = z;
        lastYaw = yaw;
        lastPitch = pitch;
        lastBodyYaw = bodyYaw;
        lastFrozen = frozen;
        lastVelX = velocity.x;
        lastVelY = velocity.y;
        lastVelZ = velocity.z;
        lastBlockX = block.getX();
        lastBlockY = block.getY();
        lastBlockZ = block.getZ();
        lastDecimalPlaces = decimalPlaces;
        lastShowFacing = showFacing;
        lastShowBlock = showBlock;
        lastShowVelocity = showVelocity;
        lastLines = out;
        cacheValid = true;
        return out;
    }

    /** The velocity shown: vanilla holds y at -0.0784 while standing, so a downward y reads 0 on the ground (a jump's upward y is kept). Display only. */
    public static Vec3 shownVelocity(LocalPlayer player) {
        Vec3 v = player.getDeltaMovement();
        if (player.onGround() && v.y < 0.0) return new Vec3(v.x, 0.0, v.z);
        return v;
    }

    private static String coordLine(String axis, double value, int decimalPlaces) {
        LINE_BUILDER.setLength(0);
        LINE_BUILDER.append("§6").append(axis).append(": §f").append(format(value, decimalPlaces));
        return LINE_BUILDER.toString();
    }

    public static final class PositionHudElement implements HudElement {

        public static final PositionHudElement INSTANCE = new PositionHudElement();

        private PositionHudElement() {
        }

        @Override
        public String id() { return HUD_ID; }

        @Override
        public String displayName() { return "Advanced Position"; }

        @Override
        public int defaultX() { return 10; }

        @Override
        public int defaultY() { return 60; }

        @Override
        public int width() {
            LocalPlayer player = Minecraft.getInstance().player;
            Font font = Minecraft.getInstance().font;
            if (player == null || font == null) return 90;
            String[] lines = lines(PositionConfig.getInstance(), player);
            // Measured once per new set of lines: each font.width of a formatted line builds a Style per color code.
            if (lines == widthLines && font == widthFont) return widthValue;
            int max = 20;
            for (String line : lines) {
                max = Math.max(max, font.width(line) + 1);
            }
            if (Minecraft.getInstance().isSameThread()) {
                widthLines = lines;
                widthFont = font;
                widthValue = max;
            }
            return max;
        }

        private static String[] widthLines;
        private static Font widthFont;
        private static int widthValue;

        @Override
        public int height() {
            PositionConfig cfg = PositionConfig.getInstance();
            LocalPlayer player = Minecraft.getInstance().player;
            int lines = player != null ? lines(cfg, player).length
                    : 3 + (cfg.isShowFacing() ? 2 : 0) + (cfg.isShowBlock() ? 1 : 0) + (cfg.isShowVelocity() ? 1 : 0);
            // Rows 12 apart, the last one only a text row tall.
            return com.killer560.hub.hud.HudText.height(lines, 12);
        }

        @Override
        public boolean isEnabledInSettings() { return PositionConfig.getInstance().isEnabled(); }

        /** In game placed beside the Dungeon Map (never under it); in the HUD editor its own position. */
        @Override
        public int[] layoutPosition() {
            return HudVisibility.editorOpen() ? null : com.killer560.hub.hud.HudAvoid.clearBeside(this, "live_map");
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            PositionConfig cfg = PositionConfig.getInstance();
            if (!cfg.isEnabled() || HudVisibility.hidesHud()) return;
            LocalPlayer player = Minecraft.getInstance().player;
            if (player == null) return;
            Font font = Minecraft.getInstance().font;
            int lineY = y;
            for (String line : lines(cfg, player)) {
                graphics.text(font, line, x, lineY, 0xFFFFFFFF, false);
                lineY += 12;
            }
            if (lineY != y) {
                HudSeen.markDrawn(id());
            }
        }
    }
}
