package com.killer560.hub.gui.tab;

import com.killer560.hub.secretwaypoints.SecretWaypointsConfig;
import net.minecraft.client.gui.components.AbstractWidget;

import java.util.ArrayList;
import java.util.List;

/** Secret Routes: the downloaded community routes plus the player's own {@code /route} waypoints, see {@link com.killer560.hub.secretwaypoints.SecretWaypointsFeature}. */
public class SecretRoutesTab extends BaseTab {

    public SecretRoutesTab() {
        super("Secret Routes");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        SecretWaypointsConfig cfg = SecretWaypointsConfig.getInstance();
        masterClosed(widgets, "Secret Routes", cfg::isCommunityRoutes, cfg::setCommunityRoutes, cfg::save, requestRebuild,
                contentX, contentY, 220);
        return widgets;
    }
}
