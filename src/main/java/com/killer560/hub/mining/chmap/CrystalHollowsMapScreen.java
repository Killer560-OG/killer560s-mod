package com.killer560.hub.mining.chmap;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.miningqol.MiningState;
import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.Locale;

/**
 * Crystal Hollows Map + Interactive Map, built on {@link IslandDetector} like the dungeon's {@code livemap.InteractiveMapScreen}.
 * The Nucleus is drawn at its fixed coordinate (512, 106, 512) and everything is plotted relative to it. Clicking sets a
 * travel TARGET marker with live distance and bearing; it never teleports or moves you, so nothing here is cheat-gated.
 */
public class CrystalHollowsMapScreen extends Screen {

    /**
     * The Crystal Nucleus's real, fixed world coordinate: the centre of the cave (bounds x/z 202..823, midpoint 512.5).
     * Only the map's centring reference ({@code ChMapRenderer.sx} plots {@code worldX - NUCLEUS_X}); waypoints are stored
     * in absolute world coordinates, so changing it moves the view, not the data.
     */
    public static final double NUCLEUS_X = 512.0;
    public static final double NUCLEUS_Y = 106.0;
    public static final double NUCLEUS_Z = 512.0;

    private static final int LIGHT_ORANGE = 0xFFFFA040;
    private static final int TEXT = 0xFFF0E6DC;
    private static final int DIM = 0xFF9A8C80;

    /** How many blocks across the panel shows at zoom = 1 / mapScale = 1. */
    private static final double BASE_VIEW_BLOCKS = 260.0;
    private static final int WAYPOINT_CLICK_RADIUS_PX = 7;

    /** Active travel target: session-only, not a persisted setting, shared across re-opens of the screen. */
    private static Double targetX = null;
    private static Double targetZ = null;
    private static String targetLabel = null;

    /** Paints the map; shared with the HUD element so the two never drift. */
    private final ChMapRenderer renderer = new ChMapRenderer(true);
    private float zoom = 1f;
    private float panX = 0f;
    private float panY = 0f;
    private int pressButton = -1;
    private double pressX;
    private double pressY;
    private boolean dragMoved = false;

    public CrystalHollowsMapScreen() {
        super(Component.literal("Crystal Hollows Map"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // Keep the world visible behind the map, same as the dungeon Interactive Map.
    }

    private int[] panel() {
        int size = (int) Math.min(Math.min(height - 60, width - 40), 420);
        size = Math.max(140, size);
        int x0 = (width - size) / 2;
        int y0 = (height - size) / 2;
        return new int[]{x0, y0, x0 + size, y0 + size};
    }

    private double ppu() {
        int[] p = panel();
        return (p[2] - p[0]) / BASE_VIEW_BLOCKS * 1.5f * zoom;
    }

    private double originX() {
        int[] p = panel();
        return (p[0] + p[2]) / 2.0 + panX;
    }

    private double originY() {
        int[] p = panel();
        return (p[1] + p[3]) / 2.0 + panY;
    }

    /** Points the shared renderer at this frame's panel, pan and zoom. */
    private void syncView() {
        int[] p = panel();
        renderer.setView(p[0], p[1], p[2], p[3], originX(), originY(), ppu());
    }

    private double worldXAt(double mouseX) {
        return NUCLEUS_X + (mouseX - originX()) / ppu();
    }

    private double worldZAt(double mouseY) {
        return NUCLEUS_Z + (mouseY - originY()) / ppu();
    }

    private static boolean inside(int[] p, double x, double y) {
        return x >= p[0] && x <= p[2] && y >= p[1] && y <= p[3];
    }

    // ---- rendering

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        Minecraft client = Minecraft.getInstance();
        int[] p = panel();
        boolean inCrystalHollows = MiningState.crystalHollows();
        syncView();
        renderer.setTarget(targetX, targetZ, targetLabel);
        renderer.draw(graphics, font, inCrystalHollows ? client.player : null);

        String zone = IslandDetector.scoreboardArea();
        String header = "Crystal Hollows Map" + (zone.isEmpty() ? "" : " - " + zone);
        graphics.text(font, header, p[0], p[1] - 12, ThemeAccent.onDark(ThemeAccent.light(LIGHT_ORANGE)), true);
        if (!inCrystalHollows) {
            graphics.text(font, "Not currently in Crystal Hollows - showing last known layout", p[0], p[3] + 4, DIM, false);
        }
        var player = client.player;
        if (player != null && inCrystalHollows && targetX != null && targetZ != null) {
            double dx = targetX - player.getX();
            double dz = targetZ - player.getZ();
            graphics.text(font, String.format(Locale.US, "Target: %.0f blocks, %s", Math.sqrt(dx * dx + dz * dz),
                    compassBearing(dx, dz)), p[0], p[3] + 14, TEXT, false);
        }
        graphics.text(font, "Left-click: set target  |  Right-click: clear target  |  Scroll: zoom  |  Drag: pan",
                p[0], p[3] + (targetX != null ? 26 : 14), DIM, false);
    }

    /** The travel target, for the HUD map (null when none is set). */
    public static Double targetX() {
        return targetX;
    }

    public static Double targetZ() {
        return targetZ;
    }

    public static String targetLabel() {
        return targetLabel;
    }

    /** 8-way compass bearing for a (dx, dz) offset - Minecraft's +Z is south, +X is east. */
    private static String compassBearing(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dx, dz));
        if (angle < 0) {
            angle += 360;
        }
        String[] names = {"S", "SW", "W", "NW", "N", "NE", "E", "SE", "S"};
        int index = (int) Math.round(angle / 45.0);
        return names[index];
    }

    // ---- input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        pressButton = com.killer560.hub.compat.McInput.button(event);
        pressX = event.x();
        pressY = event.y();
        dragMoved = false;
        return true;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (pressButton == 0) {
            if (!dragMoved && Math.hypot(event.x() - pressX, event.y() - pressY) > 3) {
                dragMoved = true;
            }
            if (dragMoved) {
                panX += (float) dragX;
                panY += (float) dragY;
            }
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (com.killer560.hub.compat.McInput.button(event) == pressButton) {
            if (!dragMoved) {
                onClick(com.killer560.hub.compat.McInput.button(event), event.x(), event.y());
            }
            pressButton = -1;
            dragMoved = false;
            return true;
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY == 0) {
            return false;
        }
        double oldPpu = ppu();
        double worldXBefore = worldXAt(mouseX);
        double worldZBefore = worldZAt(mouseY);
        zoom = Math.max(0.5f, Math.min(4f, zoom * (float) (scrollY > 0 ? 1.15 : 1 / 1.15)));
        double newPpu = ppu();
        panX += (float) (mouseX - (originX() + (worldXBefore - NUCLEUS_X) * newPpu));
        panY += (float) (mouseY - (originY() + (worldZBefore - NUCLEUS_Z) * newPpu));
        return true;
    }

    private void onClick(int button, double mouseX, double mouseY) {
        if (button == 2) {
            zoom = 1f;
            panX = 0f;
            panY = 0f;
            return;
        }
        int[] p = panel();
        if (!inside(p, mouseX, mouseY)) {
            return;
        }
        if (button == 1) {
            targetX = null;
            targetZ = null;
            targetLabel = null;
            ModChat.send("Crystal Hollows Map", ModChat.dim("Target cleared"));
            return;
        }
        if (button != 0) {
            return;
        }
        double worldX = worldXAt(mouseX);
        double worldZ = worldZAt(mouseY);

        syncView();
        CrystalHollowsWaypoint nearest = null;
        double nearestDistSq = Double.MAX_VALUE;
        for (CrystalHollowsWaypoint w : CrystalHollowsMapConfig.getInstance().getWaypoints()) {
            double dx = renderer.sx(w.x) - mouseX;
            double dz = renderer.sy(w.z) - mouseY;
            double distSq = dx * dx + dz * dz;
            if (distSq < nearestDistSq) {
                nearestDistSq = distSq;
                nearest = w;
            }
        }
        if (nearest != null && nearestDistSq <= (double) WAYPOINT_CLICK_RADIUS_PX * WAYPOINT_CLICK_RADIUS_PX) {
            targetX = nearest.x;
            targetZ = nearest.z;
            targetLabel = nearest.name;
            ModChat.send("Crystal Hollows Map", ModChat.text("Target set: "), ModChat.value(nearest.name));
            return;
        }
        targetX = worldX;
        targetZ = worldZ;
        targetLabel = "Target";
        ModChat.send("Crystal Hollows Map", ModChat.text("Target set at "),
                ModChat.value(String.format(Locale.US, "%.0f, %.0f", worldX, worldZ)));
    }
}
