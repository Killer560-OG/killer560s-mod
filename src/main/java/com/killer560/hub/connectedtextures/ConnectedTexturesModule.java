package com.killer560.hub.connectedtextures;

import com.killer560.hub.gui.tab.ConnectedTexturesTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;

public final class ConnectedTexturesModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.path("connected-textures", "interface/connectedtextures");
        ctx.menuFile();
        ctx.searchAlias("ctm", "connected textures");
        ctx.searchAlias("connected glass", "connected textures");
        ctx.card("Cosmetics", ConnectedTexturesTab::new);
        ctx.config(ConnectedTexturesConfig::load);
        // Wrapped once per bake whatever the switch, so turning it on needs only a re-mesh, never a resource reload.
        ModelLoadingPlugin.register(plugin -> {
            ConnectedTexturesConfig.getInstance(); // the saved switch, read once before the first chunk is built
            ConnectedTextures.reset();
            plugin.modifyBlockModelAfterBake().register((model, c) -> ConnectedTextures.wrap(model, c.state()));
        });
    }
}
