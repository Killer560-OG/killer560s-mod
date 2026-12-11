package com.killer560.hub.mainmenu;

import com.killer560.hub.fonts.CustomFonts;
import com.killer560.hub.fonts.FontChoices;
import com.killer560.hub.fonts.FontConfig;
import com.killer560.hub.fonts.FontSettings;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.UiHooks;
import com.killer560.hub.menuthemes.ThemeBackgroundPlayer;
import com.killer560.hub.menuthemes.ThemeExtrasConfig;
import com.killer560.hub.menuthemes.ThemeExtrasSettings;
import com.killer560.hub.menuthemes.ThemeMusic;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;
import com.killer560.hub.util.aimbank.TurnBank;
import java.nio.file.Path;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;

/**
 * The themed main menu, the menu themes (music, fonts, backgrounds) and the fonts as one module. ModBoot loads it at its old
 * place in the boot ({@code Modules.loadHere("mainmenu")}); everything the menu and other features ask of it goes through
 * {@link UiHooks}.
 */
public final class MainMenuModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ctx.menuFile();
        UiHooks.fontVersion = FontConfig::version;
        UiHooks.titleColours = TitleScreenLooks::menuColours;
        UiHooks.sceneChip = new UiHooks.SceneChip() {
            @Override
            public String[] labels() {
                return Styles.labels();
            }

            @Override
            public String label() {
                return MainMenuThemeConfig.getInstance().getSceneMode().label;
            }

            @Override
            public void step(int dir) {
                MainMenuThemeConfig c = MainMenuThemeConfig.getInstance();
                c.setSceneMode(SettingsButtonWidget.step(c.getSceneMode(), dir));
                c.save();
            }
        };
        UiHooks.mainMenu = new Menu();
        Store store = new Store();
        UiHooks.assets = store;
        TurnBank.assets = store;
        UiHooks.themeSections.add(FontSettings::build);
        UiHooks.themeSections.add(MainMenuSettings::build);
        UiHooks.themeSections.add((widgets, x, y, w, rebuild) -> {
            ThemeExtrasSettings.build(widgets, x, y, w, rebuild);
            return y;
        });

        ctx.config(FontConfig::load);
        ctx.config(ThemeExtrasConfig::load);
        ctx.config(MainMenuThemeConfig::load);
        ctx.derived(ThemeBackgroundPlayer::release);
        ctx.derived(FontChoices::rescan);
        ctx.derived(CustomFonts::markDirty);

        MainMenuTitleLayout.register();
        SceneShaders.register();
        MainMenuScenes.preloadPictures();
        CustomFonts.register();
        ThemeMusic.register();
        ThemeBackgroundPlayer.register();
    }

    private static final class Styles {
        static String[] labels() {
            MainMenuThemeConfig.SceneMode[] modes = MainMenuThemeConfig.SceneMode.values();
            String[] out = new String[modes.length];
            for (int i = 0; i < modes.length; i++) {
                out[i] = modes[i].label;
            }
            return out;
        }
    }

    private static final class Menu implements UiHooks.MainMenu {
        @Override
        public boolean installed() {
            return true;
        }

        @Override
        public boolean active() {
            return MainMenuTheme.active();
        }

        @Override
        public void drawBackground(GuiGraphicsExtractor g, int w, int h) {
            MainMenuTheme.drawBackground(g, w, h);
        }

        @Override
        public void fail(String where, Throwable t) {
            MainMenuTheme.fail(where, t);
        }

        @Override
        public Button swapAccountsButton(Button.OnPress press) {
            return MainMenuTitleLayout.createSwapAccountsButton(press);
        }

        @Override
        public AbstractWidget themedSwitch(int x, int y, int w) {
            return MainMenuSettings.themedSwitch(x, y, w, () -> { });
        }

        @Override
        public void requestLook() {
            ThemeAssets.requestLook(MainMenuLook.current());
        }

        @Override
        public boolean hidePauseIcons() {
            return MainMenuThemeConfig.getInstance().isHidePauseIcons();
        }

        @Override
        public void setHidePauseIcons(boolean on) {
            MainMenuThemeConfig c = MainMenuThemeConfig.getInstance();
            c.setHidePauseIcons(on);
            c.save();
        }

        @Override
        public String[] styles() {
            return Styles.labels();
        }

        @Override
        public int style() {
            MainMenuThemeConfig c = MainMenuThemeConfig.getInstance();
            return c.isEnabled() ? c.getSceneMode().ordinal() : -1;
        }

        @Override
        public void pickStyle(int i) {
            MainMenuThemeConfig c = MainMenuThemeConfig.getInstance();
            c.setSceneMode(MainMenuThemeConfig.SceneMode.values()[i]);
            if (!c.isEnabled()) {
                c.setThemed(true);
            }
            c.save();
            requestLook();
        }

        @Override
        public void pickVanilla() {
            MainMenuThemeConfig c = MainMenuThemeConfig.getInstance();
            c.setThemed(false);
            c.save();
        }
    }

    /** The on-demand download store, for the recorded turns and the Profile Viewer's panorama too. */
    private static final class Store implements UiHooks.Assets, TurnBank.Assets {
        @Override
        public void request(String name) {
            ThemeAssets.request(name);
        }

        @Override
        public Path ready(String name) {
            return ThemeAssets.ready(name);
        }

        @Override
        public Path cachedNow(String name) {
            return ThemeAssets.cachedNow(name);
        }

        @Override
        public void runInBackground(Runnable task) {
            ThemeAssets.runInBackground(task);
        }
    }
}
