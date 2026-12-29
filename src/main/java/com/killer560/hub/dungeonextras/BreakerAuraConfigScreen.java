package com.killer560.hub.dungeonextras;

import com.killer560.hub.gui.ConfigFilesScreen;
import net.minecraft.client.gui.screens.Screen;

import java.nio.file.Path;
import java.util.List;

/**
 * "Choose Breaker Aura Config": the same panel as {@link com.killer560.hub.ap3.Ap3ConfigScreen}, one row per config file in
 * {@link BreakerAuraStore#directory()} with the active one marked, a Delete button per row (refused on the active and the last
 * config), a name box + New Config, Done. Changes go through {@link BreakerAuraStore#select} / {@link BreakerAuraStore#createConfig}
 * / {@link BreakerAuraStore#delete}; a refused name shows its reason on the panel.
 */
public class BreakerAuraConfigScreen extends ConfigFilesScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "breakeraura";

    public BreakerAuraConfigScreen(Screen parent) {
        super("Choose Breaker Aura Config", parent, THEME_ID, "Breaker Aura config");
    }

    @Override
    protected List<String> names() {
        return BreakerAuraStore.listConfigNames();
    }

    @Override
    protected String active() {
        return DungeonExtrasConfig.getInstance().getBreakerAuraConfigFile();
    }

    @Override
    protected void use(String name) {
        BreakerAuraStore.select(name);
    }

    @Override
    protected String create(String name) {
        return BreakerAuraStore.createConfig(name);
    }

    @Override
    protected int maxName() {
        return BreakerAuraStore.MAX_CONFIG_NAME;
    }

    @Override
    protected Path directory() {
        return BreakerAuraStore.directory();
    }

    @Override
    protected boolean canDelete() {
        return true;
    }

    @Override
    protected String delete(String name) {
        return BreakerAuraStore.delete(name);
    }
}
