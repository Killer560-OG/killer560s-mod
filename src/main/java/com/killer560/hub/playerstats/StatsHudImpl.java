package com.killer560.hub.playerstats;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.StatsHud;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Health and Mana Bars' answers to the HUD editor and renderer. */
public final class StatsHudImpl implements StatsHud {

    private static final int TRAY_FILL = 0x66000000;
    private Panel panel;

    public static void install() {
        HOLDER[0] = new StatsHudImpl();
    }

    private static int zone(int alpha) {
        return MenuStyle.alpha(MenuStyle.OR, alpha);
    }

    @Override
    public boolean isStatElementId(String id) {
        return StatElements.isStatElementId(id);
    }

    @Override
    public boolean manages(HudElement e) {
        return StatLayout.manages(e);
    }

    @Override
    public boolean enabled() {
        return PlayerStatsConfig.getInstance().isEnabled();
    }

    @Override
    public void beginFrame() {
        StatElements.beginFrame();
    }

    @Override
    public void newFrame() {
        StatLayout.newFrame();
    }

    @Override
    public boolean isHidden(HudElement e) {
        if (!StatLayout.manages(e)) {
            return false;
        }
        var r = StatLayout.readout(e.id());
        return r != null && PlayerStatsConfig.getInstance().getArea(r) == StatLayout.Area.HIDDEN;
    }

    @Override
    public void clearPreview() {
        StatLayout.clearPreview();
    }

    @Override
    public boolean scaleBy(float delta, float min) {
        PlayerStatsConfig ps = PlayerStatsConfig.getInstance();
        ps.setPredefinedScale(Math.max(min, ps.getPredefinedScale() + delta));
        ps.save();
        return true;
    }

    @Override
    public Panel panel() {
        if (panel == null) {
            panel = new BarsSettingsPanel();
        }
        return panel;
    }

    @Override
    public Drag startDrag(HudElement e, double mx, double my) {
        if (!StatLayout.manages(e)) {
            return null;
        }
        String id = e.id();
        StatLayoutDrag d = new StatLayoutDrag(StatLayout.zonesWithout(StatLayout.readout(id)));
        d.update(id, mx, my);
        return d;
    }

    @Override
    public void drawAreas(GuiGraphicsExtractor g, Font font, Drag drag, int[] pos) {
        StatLayout.Layout now = StatLayout.current();
        StatLayout.Zone tray = now == null ? null : now.zone(StatLayout.Area.HIDDEN);
        if (drag instanceof StatLayoutDrag d) {
            for (StatLayout.Zone z : d.zones.zones) {
                boolean target = d.target != null && d.target.area() == z.area();
                g.fill(z.x0(), z.y0(), z.x1(), z.y1(), zone(target ? 0x55 : 0x33));
                g.outline(z.x0(), z.y0(), z.x1() - z.x0(), z.y1() - z.y0(), zone(target ? 0xFF : 0xCC));
                if (z.area() == StatLayout.Area.HIDDEN) {
                    tray = null;
                    g.text(font, "§6Hidden", z.x0() + 3, z.y0() + 2, 0xFFFFFFFF);
                }
            }
            String where = d.target == null ? "§7Not on an area: it goes back" : "§6" + d.target.area().label;
            if (pos != null) {
                g.text(font, where, pos[0], Math.max(0, pos[1] - 22), 0xFFFFFFFF);
            }
        }
        if (tray != null) {
            g.fill(tray.x0(), tray.y0(), tray.x1(), tray.y1(), TRAY_FILL);
            g.outline(tray.x0(), tray.y0(), tray.x1() - tray.x0(), tray.y1() - tray.y0(), zone(0xCC));
            g.text(font, "§6Hidden", tray.x0() + 3, tray.y0() + 2, 0xFFFFFFFF);
        }
    }

    private static final class StatLayoutDrag implements Drag {
        final StatLayout.Layout zones;
        StatLayout.Target target;

        StatLayoutDrag(StatLayout.Layout zones) {
            this.zones = zones;
        }

        @Override
        public void update(String id, double mx, double my) {
            target = StatLayout.targetAt(zones, mx, my);
            StatLayout.setPreview(StatLayout.readout(id), target == null ? null : target.area(), target == null ? 0 : target.index());
        }

        @Override
        public void commit(String id) {
            var readout = StatLayout.readout(id);
            if (target != null && readout != null) {
                PlayerStatsConfig cfg = PlayerStatsConfig.getInstance();
                cfg.moveTo(readout, target.area(), StatLayout.beforeOf(zones, target));
                cfg.save();
            }
        }
    }
}
