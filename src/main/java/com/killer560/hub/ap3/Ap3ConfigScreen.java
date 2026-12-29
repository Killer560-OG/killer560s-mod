package com.killer560.hub.ap3;

import com.killer560.hub.gui.ConfigFilesScreen;
import net.minecraft.client.gui.screens.Screen;

import java.nio.file.Path;
import java.util.List;

/**
 * "Choose AP3 Config": select any of the AP3 configs in the folder or create a new one. A small panel in the mod's own chrome (the same black / amber the
 * color picker and the main menu use, the title in the cheat red because AP3 only exists in the cheat jar): one
 * row per chains file in {@link Ap3Store#directory()} with the one in use marked, a name box + New Config, Done.
 * <p>
 * Every change goes through {@link Ap3Store#select} / {@link Ap3Store#createConfig} - the same code the store
 * itself uses - so picking a file here persists it ({@link Ap3Config#getChainsFile()}), stops a running chain and
 * loads the file exactly as {@code /ap3 reload} would; a name is checked by {@link Ap3Store#validateConfigName}
 * (plain file name, safe characters, never an existing file) and the reason is shown on the panel when it is not
 * accepted. Closing goes back to the mod menu, which rebuilds the AP3 tab so the button shows the new name.
 */
public class Ap3ConfigScreen extends ConfigFilesScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "ap3";

    public Ap3ConfigScreen(Screen parent) {
        super("Choose AP3 Config", parent, THEME_ID, "AP3 route config");
    }

    @Override
    protected List<String> names() {
        return Ap3Store.listConfigNames();
    }

    @Override
    protected String active() {
        return Ap3Config.getInstance().getChainsFile();
    }

    @Override
    protected void use(String name) {
        Ap3Store.select(name);
    }

    @Override
    protected String create(String name) {
        return Ap3Store.createConfig(name);
    }

    @Override
    protected int maxName() {
        return Ap3Store.MAX_CONFIG_NAME;
    }

    @Override
    protected Path directory() {
        return Ap3Store.directory();
    }
}
