package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.puzzlesolvers.IcePathSolverConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Ice Path (silverfish) Solver settings - see {@link com.killer560.hub.puzzlesolvers.IcePathSolverFeature}. */
public class IcePathSolverTab extends BaseTab {

    public IcePathSolverTab() {
        super("Ice Path Solver");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        IcePathSolverConfig cfg = IcePathSolverConfig.getInstance();

        if (masterClosed(widgets, "Ice Path Solver", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        SolverEspRows.append(widgets, com.killer560.hub.puzzlesolvers.SolverEspConfig.Solver.ICE_PATH, contentX, contentWidth, y, true);
        SolverEspRows.after(widgets, py -> onOffButton("Outline Next Stop", cfg::isShowNextBox, cfg::setShowNextBox, cfg::save,
                null, contentX, py, contentWidth, 18));
        SolverEspRows.after(widgets, py -> onOffButton("Show Silverfish Hitbox", cfg::isShowHitbox, cfg::setShowHitbox, cfg::save,
                null, contentX, py, contentWidth, 18));
        SolverEspRows.after(widgets, py -> SettingsButtonWidget.cycling(styleText(cfg), (btn, dir) -> {
            cfg.setHitboxStyle(SettingsButtonWidget.step(cfg.getHitboxStyle(), dir));
            cfg.save();
            btn.setMessage(styleText(cfg));
        }).bounds(contentX, py, contentWidth, 18).build());
        SolverEspRows.after(widgets, py -> onOffButton("Hide Silverfish", cfg::isHideSilverfish, cfg::setHideSilverfish, cfg::save,
                null, contentX, py, contentWidth, 18));

        dependents(widgets, requestRebuild, "Solver Highlight", "Solver *");
        dependents(widgets, requestRebuild, "Show Silverfish Hitbox", "Silverfish Hitbox Style");
        dependents(widgets, requestRebuild, "Outline Next Stop", "Solver Next Box Color");
        dependents(widgets, requestRebuild, "Show Silverfish Hitbox", "Solver Hitbox Color");
        return widgets;
    }

    private static Component styleText(IcePathSolverConfig cfg) {
        return Component.literal("Silverfish Hitbox Style: §6" + cfg.getHitboxStyle().label);
    }
}
