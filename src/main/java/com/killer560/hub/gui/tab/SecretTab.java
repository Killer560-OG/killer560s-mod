package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/**
 * One "Secret" tab holding Secret Sound, Secret Clicked and the Secrets HUD, each its own feature with its own switch, built by its
 * old tab class ({@link SecretSoundTab}, {@link SecretClickedTab}, {@link DungeonInfoTab}) under a section header. Its rows' scoped
 * tooltips are "secret/...". The card is ON while any part is ({@link #masterToggles}).
 */
public class SecretTab extends BaseTab {

    private static final int SECTION_GAP = 8;

    private final List<BaseTab> parts = parts();

    private static List<BaseTab> parts() {
        List<BaseTab> list = new ArrayList<>();
        if (com.killer560.hub.modules.Modules.installed("dungeonalerts")) {
            list.add(new SecretSoundTab());
            list.add(new SecretClickedTab());
        }
        list.add(new DungeonInfoTab());
        return list;
    }

    public SecretTab() {
        super("Secret");
    }

    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        return switchRows(built, "Secret Sound", "Secret Clicked", "Mute Chest Sounds", "Mute Lever Sounds", "Secrets HUD");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> out = new ArrayList<>();
        int y = contentY;
        for (BaseTab part : parts) {
            out.add(SectionHeaders.row(contentX, y, contentWidth, part.name, false));
            y += 16;
            List<AbstractWidget> built = part.buildWidgets(contentX, y, contentWidth, requestRebuild);
            int bottom = y;
            for (AbstractWidget w : built) {
                bottom = Math.max(bottom, w.getY() + w.getHeight());
                out.add(w);
            }
            y = bottom + SECTION_GAP;
        }
        return out;
    }
}
