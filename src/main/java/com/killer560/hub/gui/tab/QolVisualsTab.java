package com.killer560.hub.gui.tab;

import com.killer560.hub.qolvisuals.QolVisualsConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** QoL Visuals settings: the switch, the two range sliders, the particle hiders and the view hiders. See {@link com.killer560.hub.qolvisuals.QolVisuals}. */
public class QolVisualsTab extends BaseTab {

    public QolVisualsTab() {
        super("QoL Visuals");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        QolVisualsConfig c = QolVisualsConfig.getInstance();
        int y = contentY;
        if (masterClosed(widgets, "QoL Visuals", c::isEnabled, c::setEnabled, c::save, requestRebuild, contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;
        widgets.add(limitSlider(contentX, y, contentWidth, "Name Tag Range", QolVisualsConfig.MAX_NAME_TAG,
                c::getNameTagRange, c::setNameTagRange, c::save));
        y += 22;
        widgets.add(limitSlider(contentX, y, contentWidth, "Armor Stand Range", QolVisualsConfig.MAX_ARMOR_STAND,
                c::getArmorStandRange, c::setArmorStandRange, c::save));
        y += 22;
        y = row(widgets, "Hide Explosions", c::isHideExplosions, c::setHideExplosions, c, contentX, y, contentWidth);
        y = row(widgets, "Hide Potion Swirls", c::isHidePotionSwirls, c::setHidePotionSwirls, c, contentX, y, contentWidth);
        y = row(widgets, "Hide Fireworks", c::isHideFireworks, c::setHideFireworks, c, contentX, y, contentWidth);
        y = row(widgets, "Hide Portal And Enchant Glyphs", c::isHideGlyphs, c::setHideGlyphs, c, contentX, y, contentWidth);
        y = row(widgets, "Hide Splashes", c::isHideSplashes, c::setHideSplashes, c, contentX, y, contentWidth);
        y = row(widgets, "No Damage Tilt", c::isNoDamageTilt, c::setNoDamageTilt, c, contentX, y, contentWidth);
        y = row(widgets, "No Underwater Tint", c::isNoUnderwaterTint, c::setNoUnderwaterTint, c, contentX, y, contentWidth);
        row(widgets, "See Out Of Blocks", c::isSeeOutOfBlocks, c::setSeeOutOfBlocks, c, contentX, y, contentWidth);
        return widgets;
    }

    private static int row(List<AbstractWidget> widgets, String label, java.util.function.BooleanSupplier get,
                           java.util.function.Consumer<Boolean> set, QolVisualsConfig c, int x, int y, int w) {
        widgets.add(onOffButton(label, get, set, c::save, null, x, y, w, 18));
        return y + 22;
    }
}
