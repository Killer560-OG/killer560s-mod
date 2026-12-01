package com.killer560.hub.mainmenu;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.event.Event;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentContents;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * Themed title screen button layout (2026-09-15, killer560): no Realms button, no language / accessibility /
 * friends / Mod Menu icon buttons, and "Swap Accounts" moved from the top-left corner into the main button column:
 * <pre>
 *   Singleplayer
 *   Multiplayer
 *   Dungeon Sim
 *   [other mods' full-width column buttons, dev "Create Test World"]
 *   ------------
 *   Mods, Mod Settings, What's New
 *   Swap Accounts
 *   ------------
 *   Options... | Quit Game
 *        Playing as &lt;name&gt;   (dim line, or button tooltip when there's no vertical room)
 * </pre>
 * Runs from a Fabric {@code ScreenEvents.AFTER_INIT} listener, which fires after {@code TitleScreen.init()}
 * and every mixin TAIL on it, on first open AND on every resize / GUI-scale change / return from a child
 * screen (Fabric wraps both {@code Screen.init(II)} and {@code Screen.resize(II)}). The listener is
 * registered in a phase ordered AFTER Fabric's default phase, so ModMenu's own AFTER_INIT listener (default
 * phase; finds the Realms button by its "menu.online" key to insert/replace/shrink next to it) has always
 * run first - removing Realms before ModMenu saw it would make ModMenu silently skip its Mods button.
 * <p>
 * Nothing is keyed on pixel positions from other mods: Realms / language / accessibility / Options / Quit are
 * found by their translation keys (javap 26.1.2: TitleScreen uses "menu.online", "menu.options", "menu.quit";
 * CommonButtons.language/accessibility use "options.language" / "options.accessibility"), ModMenu's widgets
 * by class name (no hard runtime dependency), 26.2's Friends icon through {@code McCompat.isFriendsButton}
 * (a FriendsButton; 26.1.2 has none), and our button by its marker class.
 * <p>
 * 26.2 (javap): TitleScreen.init puts a row of icons (friends, language, accessibility) between the column and
 * Options/Quit, and Mod Menu 20's "icon" style adds a {@code SmallModMenuButtonWidget} to that row (Mod Menu 18
 * on 26.1.2 used {@code UpdateCheckerTexturedButtonWidget} beside Quit instead). The row stayed at its old y on
 * top of the rebuilt column (killer560, 2026-10-13: "it has the friends and mod menu thing on my main screen on
 * 26.2 and that should be hidden"), so every icon in it is removed, on both versions. Mod Menu's list stays
 * reachable from the pause menu's Mods button and its "Open Mod Menu" key (Controls, Miscellaneous, unbound by
 * default). Its full-width "classic" Mods row goes too (killer560, 2026-10-13: the mod menu thing "should be
 * hidden"), so both versions show the same column whatever Mod Menu's style. The column is rebuilt from
 * scratch each init, so whatever ModMenu's button style shifted, it ends up in the same place.
 * <p>
 * Removing the Realms button is safe: TitleScreen keeps no field for it (fields: splash,
 * realmsNotificationsScreen, fading, fadeInStart, logoRenderer). The only thing tied to its position is
 * {@code RealmsNotificationsScreen}, which draws its news/invite/trial icons at the hard-coded Realms slot -
 * {@code mixin.MainMenuRealmsNotificationsMixin} cancels that draw while {@link #isAppliedTo} the current
 * screen. ModMenu's update badge is drawn by ModMenuButtonWidget relative to its own x/y/width, so it moves
 * with the button.
 * <p>
 * Only while {@link MainMenuTheme#active()}; otherwise nothing is touched and (see accounts TitleScreenMixin)
 * the old top-left SettingsButtonWidget is used, i.e. the title screen is fully vanilla again.
 */
public final class MainMenuTitleLayout {

    private static final Identifier PHASE = Identifier.fromNamespaceAndPath("killer560smod", "title_layout");

    private static final int COLUMN_WIDTH = 200;
    private static final int ROW_HEIGHT = 20;
    private static final int ROW_STEP = 24;
    private static final int HALF_WIDTH = 98;
    /** Vanilla gap from the last column row's y to the Options/Quit row's y. */
    private static final int OPTIONS_ROW_GAP = 36;
    /** Vanilla column has 3 rows; each extra row moves the column start up by half a step (same as ModMenu). */
    private static final int VANILLA_ROWS = 3;
    /** Keep the "Playing as" chip clear of the accent line on the bottom edge. */
    private static final int FOOTER_CLEARANCE = 6;
    /** Room kept under the Options/Quit row. Vanilla's copyright line (a 10-tall PlainTextButton at height - 10) is
     *  removed by this layout since 2026-10-15, so only a small margin is left. */
    private static final int COPYRIGHT_HEIGHT = 4;
    /** Bottom of the logo's "Java Edition" strip: LogoRenderer DEFAULT_HEIGHT_OFFSET 30 + LOGO_HEIGHT 44 - overlap 7
     *  + EDITION_HEIGHT 14 (javap, both versions), plus a 2-unit gap. The column never starts above it. */
    private static final int LOGO_BOTTOM = 87;
    /** The logo's drawn bottom at full size (LogoRenderer offset 30 + 44 - 7 + 14), and the room kept under it for the
     *  panel's top padding (4) and a 2-unit gap: {@link #LOGO_BOTTOM} is their sum. */
    private static final int LOGO_DRAWN = 81;
    private static final int LOGO_CLEAR = LOGO_BOTTOM - LOGO_DRAWN;
    /** The highest the column starts on a very short window, the logo shrunk to fit above it. */
    private static final int MIN_START = 30;
    /** On a short window the logo may shrink to 3/4 (start 67) before the gaps give way; never past these. */
    private static final int NICE_START = 67;
    private static final int MIN_BREAK = 30;
    private static final int SHORT_STEP = 22;
    /** The logo's size on the laid-out title screen (1 = vanilla); below 1 only when the column needs its room. */
    private static volatile float logoScale = 1f;
    /** Where the rule between the play rows and Mod Settings goes (0 when there is none). */
    private static volatile int sectionRuleY;

    private static final String KEY_REALMS = "menu.online";
    private static final String KEY_OPTIONS = "menu.options";
    private static final String KEY_QUIT = "menu.quit";
    private static final String KEY_MULTIPLAYER = "menu.multiplayer";

    /**
     * The Dungeon Sim row, kept by reference so a re-layout moves it instead of adding a second one.
     *
     * <p>killer560 (2026-09-28): "Put the join sim right below the multiplayer button there." It used to sit in
     * the corner of the Multiplayer SERVER LIST, which was a misreading of his earlier "its own option to join
     * under multiplayer on the main menu" - he meant the main menu's own column, under the Multiplayer button.
     *
     * <p>It goes in HERE rather than in its own {@code AFTER_INIT} listener because this class already owns the
     * title screen's column: it collects the full-width buttons, sorts them and lays them out at an even step,
     * shifting the Options/Quit row to suit. A button added from outside would either be swept up as an
     * anonymous column member and land wherever its y happened to sort, or be positioned by hand and then be
     * moved by this code on the next resize.
     */
    private static WeakReference<AbstractWidget> simButton = new WeakReference<>(null);

    private static final String KEY_LANGUAGE = "options.language";
    private static final String KEY_ACCESSIBILITY = "options.accessibility";
    private static final String MODMENU_PACKAGE = "com.terraformersmc.modmenu.";

    private static volatile WeakReference<Screen> appliedTo = new WeakReference<>(null);
    private static boolean registered;

    private MainMenuTitleLayout() {
    }

    /** Call once from the client entrypoint. */
    public static synchronized void register() {
        if (registered) return;
        registered = true;
        // Amber's Aurora shader pipeline must be in RenderPipelines' static list before the first resource reload.
        AmberAuroraScene.register();
        OceanFallsScene.register();
        ScreenEvents.AFTER_INIT.addPhaseOrdering(Event.DEFAULT_PHASE, PHASE);
        ScreenEvents.AFTER_INIT.register(PHASE, (client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof TitleScreen) {
                TitleScreenLooks.install(screen);
                apply(screen);
            }
        });
    }

    /** True while the themed layout (Realms removed) is in effect on {@code screen}. Deliberately not gated on
     *  {@link MainMenuTheme#active()}: if a later error flips the theme off while this screen is open, the Realms
     *  button is still physically gone until the next init (which resets {@link #appliedTo}), so its
     *  notification icons must stay hidden too instead of reappearing next to Swap Accounts. */
    public static boolean isAppliedTo(Screen screen) { return screen != null && appliedTo.get() == screen; }


    /** Marker subclass so the layout can find our button without matching on its label. A plain vanilla
     *  Button, so MainMenuButtonMixin themes it exactly like Singleplayer/Multiplayer. */
    public static final class SwapAccountsButton extends Button.Plain {
        private SwapAccountsButton(int x, int y, int width, int height, Component message, OnPress onPress) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        }
    }

    /** The Dungeon Sim row: a plain vanilla Button like the rest of the column, so it is drawn in the main menu's
     *  theme by MainMenuButtonMixin exactly like Singleplayer (it was a SettingsButtonWidget in the mod menu's style). */
    public static final class DungeonSimButton extends Button.Plain {
        private DungeonSimButton(int x, int y, int width, int height, Component message, OnPress onPress) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        }
    }

    /** "Mod Settings": opens the mod menu from the title screen. A plain vanilla Button like the rest of the column. */
    public static final class ModSettingsButton extends Button.Plain {
        private ModSettingsButton(int x, int y, int width, int height, Component message, OnPress onPress) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        }
    }

    /** "Mods": the built-in mod list ({@code modlist.ModsScreen}), above Mod Settings while its switch is ON. */
    public static final class ModsButton extends Button.Plain {
        private ModsButton(int x, int y, int width, int height, Component message, OnPress onPress) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        }
    }

    /** "What's New": the update list screen ({@code whatsnew.WhatsNewScreen}), under Mods. */
    public static final class WhatsNewButton extends Button.Plain {
        private WhatsNewButton(int x, int y, int width, int height, Component message, OnPress onPress) {
            super(x, y, width, height, message, onPress, DEFAULT_NARRATION);
        }
    }

    /** Where the rule between the column and the Options/Quit row goes on {@code screen} (0 when not laid out). */
    private static volatile int ruleY;

    static int ruleY(Screen screen) { return isAppliedTo(screen) ? ruleY : 0; }

    /** From the first column row's top to the Options row's bottom. */
    private static int span(int rows, int breaks, int step, int gap) {
        return step * (rows - 1) + (gap - step) * breaks + gap + ROW_HEIGHT;
    }

    static int sectionRuleY(Screen screen) { return isAppliedTo(screen) ? sectionRuleY : 0; }

    /** The logo's scale on {@code screen}, from its top center (1 unless the themed layout needed the room). */
    public static float logoScale(Screen screen) { return isAppliedTo(screen) ? logoScale : 1f; }

    /** The logo's drawn bottom on {@code screen}. */
    public static int logoBottom(Screen screen) { return (int) Math.ceil(LOGO_DRAWN * logoScale(screen)); }

    /** Themed-mode Swap Accounts button. Starts at the old top-left bounds with the old long label, so if the
     *  layout never runs (listener missing, or it failed) the button is still where users know it. */
    public static Button createSwapAccountsButton(Button.OnPress onPress) {
        String label = fallbackLabel();
        int width = Math.max(260, Minecraft.getInstance().font.width(label) + 24);
        return new SwapAccountsButton(4, 4, width, ROW_HEIGHT, Component.literal(label), onPress);
    }

    private static String playerName() {
        try {
            User user = Minecraft.getInstance().getUser();
            return user != null ? user.getName() : "unknown";
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private static String fallbackLabel() { return "Swap Accounts - Playing as " + playerName(); }


    private static void apply(Screen screen) {
        appliedTo = new WeakReference<>(null);
        MainMenuChrome.clearCard();
        playingAsY = -1;
        if (!MainMenuTheme.active()) {
            applyVanilla(screen);
            return;
        }
        SwapAccountsButton swap = null;
        try {
            List<AbstractWidget> widgets = Screens.getWidgets(screen);

            AbstractWidget realms = null;
            AbstractWidget language = null;
            AbstractWidget accessibility = null;
            AbstractWidget options = null;
            AbstractWidget quit = null;
            List<AbstractWidget> mods = new ArrayList<>();
            List<AbstractWidget> friends = new ArrayList<>();
            AbstractWidget multiplayer = null;
            AbstractWidget sim = simButton.get();
            if (sim != null && !widgets.contains(sim)) {
                // A fresh screen: the old button belongs to a screen that is gone.
                sim = null;
            }
            for (AbstractWidget w : widgets) {
                if (w instanceof SwapAccountsButton s) {
                    swap = s;
                    continue;
                }
                if (w == sim || w instanceof ModSettingsButton || w instanceof ModsButton || w instanceof WhatsNewButton) continue;
                String key = translationKey(w);
                if (KEY_REALMS.equals(key)) {
                    realms = w;
                } else if (KEY_LANGUAGE.equals(key)) {
                    language = w;
                } else if (KEY_ACCESSIBILITY.equals(key)) {
                    accessibility = w;
                } else if (McCompat.isFriendsButton(w)) {
                    friends.add(w);
                } else if (KEY_OPTIONS.equals(key) && options == null) {
                    options = w;
                } else if (KEY_QUIT.equals(key) && quit == null) {
                    quit = w;
                } else if ((KEY_MULTIPLAYER.equals(key) || w instanceof TitleScreenLooks.LooksButton) && multiplayer == null) {
                    multiplayer = w;
                } else if (isModMenuButton(w)) {
                    mods.add(w);
                } else if (w instanceof net.minecraft.client.gui.components.PlainTextButton) {
                    // Vanilla's "Copyright Mojang AB" credits link (killer560, 2026-10-15: remove "the copyright message
                    // in the bottom right"). Removed like the Mod Menu buttons, so it neither draws nor takes clicks.
                    mods.add(w);
                }
            }
            if (options == null || quit == null) {
                // Unrecognized title screen (another mod rebuilt it): don't guess, leave it alone.
                return;
            }

            int cx = screen.width / 2;
            int oldRowY = options.getY();

            // Column: every visible full-width centered widget above the Options row; Realms, icons, every Mod Menu
            // button and our own button excluded. Stable-sorted by current y.
            List<AbstractWidget> column = new ArrayList<>();
            for (AbstractWidget w : widgets) {
                if (w == swap || w == realms || w == language || w == accessibility || w == options || w == quit
                        || w == sim || w instanceof ModSettingsButton || w instanceof ModsButton || w instanceof WhatsNewButton
                        || friends.contains(w)) {
                    continue;
                }
                if (!mods.contains(w) && w.visible && w.getWidth() == COLUMN_WIDTH && w.getX() == cx - COLUMN_WIDTH / 2
                        && w.getY() < oldRowY) {
                    column.add(w);
                }
            }
            if (column.isEmpty()) return;
            column.sort(Comparator.comparingInt(AbstractWidget::getY));

            // Directly under Multiplayer. Placed by INDEX in the sorted column rather than by a y value, so the
            // even-step layout below puts it in the next row whatever the rows happen to be - and so it stays
            // under Multiplayer even when another mod has added buttons of its own.
            int afterMultiplayer = multiplayer == null ? -1 : column.indexOf(multiplayer);
            if (afterMultiplayer >= 0) {
                if (sim == null) {
                    sim = new DungeonSimButton(cx - COLUMN_WIDTH / 2, oldRowY, COLUMN_WIDTH, ROW_HEIGHT,
                            Component.literal("Dungeon Sim"), btn -> McCompat.setScreen(Minecraft.getInstance(),
                                    com.killer560.hub.roomsim.SimMenuScreen.open(screen)));
                    // killer560 (2026-09-28, and again on 2026-09-30): "the button for the sim still doesnt
                    // load in like the other buttons do." It fades with them now, and nothing here does it.
                    //
                    // The first attempt hid the row for a second and then popped it in at full opacity, on the
                    // theory that a widget added after init could not join vanilla's fade. That theory was
                    // wrong: TitleScreen fades by walking its children every frame and calling setAlpha on each
                    // AbstractWidget, and this button IS one of its children - it was being handed the right
                    // alpha all along. SettingsButtonWidget drew with hardcoded 0xFF colors and ignored it.
                    // Fixed there, so the button simply fades like the rest and this needs no timer at all.
                    // Into the screen's widget list at the matching spot, so tab order follows what you see.
                    int idx = widgets.indexOf(multiplayer);
                    if (idx >= 0) {
                        widgets.add(idx + 1, sim);
                    } else {
                        widgets.add(sim);
                    }
                    simButton = new WeakReference<>(sim);
                }
                sim.visible = true;
                column.add(afterMultiplayer + 1, sim);
            } else if (sim != null) {
                // No Multiplayer button to sit under (another mod removed it) - do not leave ours floating.
                removeWidget(screen, widgets, sim);
                simButton = new WeakReference<>(null);
            }

            // The mod's own settings, straight from the title screen (killer560, 2026-10-15: "add a button on the main menu
            // to open my mod's settings and edit them from the main menu"). Above Swap Accounts; closing the menu returns
            // here (ModScreen.onClose goes back to its parent).
            AbstractWidget modSettings = null;
            for (AbstractWidget w : widgets) {
                if (w instanceof ModSettingsButton) {
                    modSettings = w;
                }
            }
            if (modSettings == null) {
                modSettings = new ModSettingsButton(cx - COLUMN_WIDTH / 2, oldRowY, COLUMN_WIDTH, ROW_HEIGHT,
                        Component.literal("Mod Settings"), btn -> McCompat.setScreen(Minecraft.getInstance(),
                                new com.killer560.hub.gui.ModScreen(screen)));
                int idx = swap != null ? widgets.indexOf(swap) : -1;
                if (idx >= 0) {
                    widgets.add(idx, modSettings);
                } else {
                    widgets.add(modSettings);
                }
            }
            modSettings.visible = true;

            // The built-in mod list (killer560, 2026-11-04: "add another button for mods that opens a browser to see all
            // of their mods"), the top of the Mod Settings section; its own switch in the Mods Screen card.
            AbstractWidget modsList = null;
            for (AbstractWidget w : widgets) {
                if (w instanceof ModsButton) {
                    modsList = w;
                }
            }
            // Mod Menu, when installed, owns the Mods button (killer560, 2026-11-05); ours only stands in without it.
            if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("modmenu")
                    && com.killer560.hub.modlist.ModListConfig.getInstance().isEnabled()) {
                if (modsList == null) {
                    modsList = new ModsButton(cx - COLUMN_WIDTH / 2, oldRowY, COLUMN_WIDTH, ROW_HEIGHT,
                            Component.literal("Mods"), btn -> McCompat.setScreen(Minecraft.getInstance(),
                                    new com.killer560.hub.modlist.ModsScreen(screen)));
                    widgets.add(widgets.indexOf(modSettings) + 1, modsList);
                }
                modsList.visible = true;
                column.add(modsList);
            } else if (modsList != null) {
                removeWidget(screen, widgets, modsList);
            }
            // Mods takes the top slot and Mod Settings sits under it (killer560, 2026-12-01: flip them); no Mods, no gap.
            column.add(modSettings);

            AbstractWidget whatsNew = null;
            for (AbstractWidget w : widgets) {
                if (w instanceof WhatsNewButton) {
                    whatsNew = w;
                }
            }
            if (whatsNew == null) {
                whatsNew = new WhatsNewButton(cx - COLUMN_WIDTH / 2, oldRowY, COLUMN_WIDTH, ROW_HEIGHT,
                        Component.literal("What's New"), btn -> McCompat.setScreen(Minecraft.getInstance(),
                                new com.killer560.hub.whatsnew.WhatsNewScreen(screen)));
                widgets.add(widgets.indexOf(modSettings) + 1, whatsNew);
            }
            whatsNew.visible = true;
            column.add(whatsNew);

            if (swap != null) {
                column.add(swap);
            }

            int rows = column.size();
            // Three sections (killer560, 2026-11-13): play rows up to Dungeon Sim, then Mod Settings to Swap Accounts,
            // then Options | Quit, each break the same divider gap and rule.
            int split = Math.max(0, column.indexOf(modSettings) - (column.contains(modsList) ? 1 : 0));
            int breaks = split > 0 ? 1 : 0;
            int base = screen.height / 4 + 48;
            int start = Math.max(LOGO_BOTTOM, base - (ROW_STEP / 2) * Math.max(0, rows - VANILLA_ROWS));
            int step = ROW_STEP;
            int gap = OPTIONS_ROW_GAP;
            // A short window (854x480 at GUI scale 2 is 240 tall): the rules stay visible, so first the breaks close to
            // MIN_BREAK and the rows to SHORT_STEP while the logo would drop under 3/4 size, and then the column rises,
            // the logo shrinking above it so it still clears the panel.
            int limit = screen.height - COPYRIGHT_HEIGHT - 1;
            while (limit - span(rows, breaks, step, gap) < Math.min(start, NICE_START)) {
                if (gap > MIN_BREAK) {
                    gap--;
                } else if (step > SHORT_STEP) {
                    step--;
                } else {
                    break;
                }
            }
            start = Math.max(MIN_START, Math.min(start, limit - span(rows, breaks, step, gap)));
            logoScale = Math.min(1f, (start - LOGO_CLEAR) / (float) LOGO_DRAWN);
            for (int i = 0; i < rows; i++) {
                AbstractWidget w = column.get(i);
                w.setX(cx - COLUMN_WIDTH / 2);
                w.setY(start + step * i + (breaks > 0 && i >= split ? gap - step : 0));
                w.setWidth(COLUMN_WIDTH);
            }
            int rowY = column.get(rows - 1).getY() + gap;
            sectionRuleY = breaks > 0 ? (column.get(split - 1).getY() + ROW_HEIGHT + column.get(split).getY()) / 2 : 0;

            // Other mods' widgets that sat on the old Options row move with it.
            int dy = rowY - oldRowY;
            if (dy != 0) {
                for (AbstractWidget w : widgets) {
                    if (w != options && w != quit && w != language && w != accessibility && w != swap
                            && !mods.contains(w) && !friends.contains(w) && !column.contains(w) && w.getY() == oldRowY) {
                        w.setY(w.getY() + dy);
                    }
                }
            }
            options.setX(cx - COLUMN_WIDTH / 2);
            options.setY(rowY);
            options.setWidth(HALF_WIDTH);
            quit.setX(cx + COLUMN_WIDTH / 2 - HALF_WIDTH);
            quit.setY(rowY);
            quit.setWidth(HALF_WIDTH);

            // Removal goes through Fabric's ButtonList, which removes from renderables, children and
            // narratables together.
            removeWidget(screen, widgets, realms);
            removeWidget(screen, widgets, language);
            removeWidget(screen, widgets, accessibility);
            for (AbstractWidget f : friends) {
                removeWidget(screen, widgets, f);
            }
            for (AbstractWidget m : mods) {
                removeWidget(screen, widgets, m);
            }

            // The frosted panel behind the column and the Options/Quit row (2026-10-15), with a rule between them.
            int lastBottom = column.get(rows - 1).getY() + ROW_HEIGHT;
            ruleY = (lastBottom + rowY) / 2;
            int padTop = Math.max(4, Math.min(10, start - LOGO_BOTTOM + 4));
            int padBottom = Math.max(3, Math.min(10, screen.height - COPYRIGHT_HEIGHT - 2 - (rowY + ROW_HEIGHT)));
            int cardTop = start - padTop;
            int cardBottom = rowY + ROW_HEIGHT + padBottom;
            MainMenuChrome.setCard(screen, cx - COLUMN_WIDTH / 2 - 10, cardTop, COLUMN_WIDTH + 20, cardBottom - cardTop,
                    column.get(0));

            if (swap != null) {
                String name = playerName();
                swap.setMessage(Component.literal("Swap Accounts"));
                // Tab order: right after the last column button instead of at the end of the list.
                AbstractWidget before = rows >= 2 ? column.get(rows - 2) : null;
                int idx = before != null ? widgets.indexOf(before) : -1;
                if (idx >= 0 && widgets.indexOf(swap) != idx + 1) {
                    // Fabric's ButtonList.add(int, w) removes an already-present w first and corrects the
                    // index itself, so no manual remove (which would make idx off by one).
                    widgets.add(idx + 1, swap);
                }
                installPlayingAs(screen, swap, name, cx, cardBottom + 5);
            }
            appliedTo = new WeakReference<>(screen);
        } catch (Throwable t) {
            MainMenuTheme.fail("title layout", t);
            appliedTo = new WeakReference<>(null);
            if (swap != null) {
                try {
                    swap.setMessage(Component.literal(fallbackLabel()));
                    swap.setTooltip(null);
                    swap.setX(4);
                    swap.setY(4);
                    swap.setWidth(260);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Themed menu OFF (killer560, 2026-11-16: "move the swap account buttons and the dungeon sim button and other stuff
     *  that is needed onto the normal lines and make it fit the default minecraft theme"): plain vanilla Buttons in the
     *  vanilla column, under whatever vanilla (and other mods) put above Options. Rows: Dungeon Sim | Mods,
     *  What's New | Mod Settings (Dungeon Sim | Mod Settings and What's New alone when Mod Menu owns Mods), Swap Accounts with the account name. The lower
     *  vanilla rows move down by the rows added; a short window first lifts the column, then tightens the row step. */
    private static void applyVanilla(Screen screen) {
        try {
            List<AbstractWidget> widgets = Screens.getWidgets(screen);
            AbstractWidget options = null;
            for (AbstractWidget w : widgets) {
                if (KEY_OPTIONS.equals(translationKey(w))) {
                    options = w;
                    break;
                }
            }
            if (options == null) return;
            Minecraft mc = Minecraft.getInstance();
            int cx = screen.width / 2;
            int left = cx - COLUMN_WIDTH / 2;
            int rowY = options.getY();
            List<AbstractWidget> above = new ArrayList<>();
            List<AbstractWidget> tail = new ArrayList<>();
            int lastBottom = Integer.MIN_VALUE;
            int firstY = rowY;
            for (AbstractWidget w : widgets) {
                if (w instanceof net.minecraft.client.gui.components.PlainTextButton || !w.visible) continue;
                if (w.getY() < rowY) {
                    above.add(w);
                    lastBottom = Math.max(lastBottom, w.getY() + w.getHeight());
                    firstY = Math.min(firstY, w.getY());
                } else {
                    tail.add(w);
                }
            }
            if (above.isEmpty()) return;
            int gap = rowY - lastBottom;
            boolean modMenu = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("modmenu");
            Screen parent = screen;
            Button sim = vanillaButton("Dungeon Sim", btn -> McCompat.setScreen(mc, com.killer560.hub.roomsim.SimMenuScreen.open(parent)));
            Button settings = vanillaButton("Mod Settings", btn -> McCompat.setScreen(mc, new com.killer560.hub.gui.ModScreen(parent)));
            Button news = vanillaButton("What's New", btn -> McCompat.setScreen(mc, new com.killer560.hub.whatsnew.WhatsNewScreen(parent)));
            Button mods = modMenu || !com.killer560.hub.modlist.ModListConfig.getInstance().isEnabled() ? null : vanillaButton("Mods", btn -> McCompat.setScreen(mc, new com.killer560.hub.modlist.ModsScreen(parent)));
            Button swap = vanillaButton(swapLabel(mc.font), btn -> McCompat.setScreen(mc,
                    new com.killer560.hub.accounts.gui.AccountSwitcherScreen(parent)));
            if (swap.getMessage().getString().equals("Swap Accounts")) {
                swap.setTooltip(Tooltip.create(Component.literal("Playing as " + playerName())));
            }
            Button[][] rows = mods == null ? new Button[][] {{sim, settings}, {news}, {swap}} : new Button[][] {{sim, mods}, {news, settings}, {swap}};
            int n = rows.length;
            int step = ROW_STEP;
            int limit = screen.height - 14;
            int tailBottom = rowY + ROW_HEIGHT;
            for (AbstractWidget w : tail) tailBottom = Math.max(tailBottom, w.getY() + w.getHeight());
            // dy: how far the lower vanilla rows move; up: how far everything lifts (never above a logo-clear first row)
            int minFirst = 78;
            int dy = n * step;
            int up = Math.max(0, Math.min(tailBottom + dy - limit, firstY - minFirst));
            if (tailBottom + dy - up > limit) {
                step = Math.max(SHORT_STEP, step - (int) Math.ceil((tailBottom + dy - up - limit) / (double) n));
                dy = n * step;
                up = Math.max(0, Math.min(tailBottom + dy - limit, firstY - minFirst));
            }
            if (tailBottom + dy - up > limit && sideRows(screen, widgets, options, above, left, sim, settings, news, mods, swap)) {
                return; // no room under the column: the buttons sit beside its first rows instead
            }
            int y = lastBottom + (step - ROW_HEIGHT) - up;
            int at = widgets.indexOf(options);
            for (Button[] row : rows) {
                int count = 0;
                for (Button b : row) if (b != null) count++;
                int i = 0;
                for (Button b : row) {
                    if (b == null) continue;
                    int w = count == 1 ? COLUMN_WIDTH : HALF_WIDTH;
                    b.setX(i == 0 ? left : left + COLUMN_WIDTH - w);
                    b.setY(y);
                    b.setWidth(w);
                    widgets.add(at++, b);
                    i++;
                }
                y += step;
            }
            for (AbstractWidget w : above) w.setY(w.getY() - up);
            for (AbstractWidget w : tail) w.setY(w.getY() + dy - up);
        } catch (Throwable t) {
            MainMenuTheme.fail("vanilla title buttons", t);
        }
    }

    /** A window too short for extra rows under the column: Dungeon Sim and Mods (Mod Settings when Mods is hidden) go right of Singleplayer and
     *  Multiplayer, What's New, Mod Settings and Swap Accounts (name in its tooltip) left of the first three rows. False when the
     *  column has fewer than three rows or the sides are too narrow. */
    private static boolean sideRows(Screen screen, List<AbstractWidget> widgets, AbstractWidget options,
            List<AbstractWidget> above, int left, Button sim, Button settings, Button news, Button mods, Button swap) {
        List<AbstractWidget> col = new ArrayList<>();
        for (AbstractWidget w : above) {
            if (w.getWidth() == COLUMN_WIDTH && w.getX() == left) col.add(w);
        }
        col.sort(Comparator.comparingInt(AbstractWidget::getY));
        int xl = left - 4 - HALF_WIDTH;
        int xr = left + COLUMN_WIDTH + 4;
        if (col.size() < 3 || xl < 2 || xr + HALF_WIDTH > screen.width - 2) return false;
        swap.setMessage(Component.literal("Swap Accounts"));
        swap.setTooltip(Tooltip.create(Component.literal("Playing as " + playerName())));
        Button[] right = {sim, mods != null ? mods : settings};
        Button[] lefts = {news, mods != null ? settings : null, swap};
        int at = widgets.indexOf(options);
        for (int i = 0, j = 0; i < lefts.length; i++) {
            if (lefts[i] == null) continue;
            lefts[i].setX(xl);
            lefts[i].setY(col.get(j++).getY());
            lefts[i].setWidth(HALF_WIDTH);
            widgets.add(at++, lefts[i]);
        }
        for (int i = 0; i < right.length; i++) {
            right[i].setX(xr);
            right[i].setY(col.get(i).getY());
            right[i].setWidth(HALF_WIDTH);
            widgets.add(at++, right[i]);
        }
        return true;
    }

    private static Button vanillaButton(String label, Button.OnPress press) {
        return Button.builder(Component.literal(label), press).bounds(0, 0, COLUMN_WIDTH, ROW_HEIGHT).build();
    }

    /** "Swap Accounts: name" when the name fits the 200-wide row; else just "Swap Accounts" and the whole name in the button's
     *  tooltip (a name is never cut). The real account's name, never Name Changer's. */
    private static String swapLabel(net.minecraft.client.gui.Font font) {
        String label = "Swap Accounts: " + playerName();
        int room = COLUMN_WIDTH - 12;
        return font.width(label) <= room ? label : "Swap Accounts";
    }

    private static void removeWidget(Screen screen, List<AbstractWidget> widgets, AbstractWidget w) {
        if (w == null) return;
        GuiEventListener focused = screen.getFocused();
        widgets.remove(w);
        if (focused == w) {
            screen.setFocused(null);
        }
    }

    /** Height of the "Playing as" chip. */
    private static final int CHIP_HEIGHT = 15;

    /** "Playing as <name>" as a chip centered under the panel when it fits above the footer band; otherwise (very
     *  small windows / huge GUI scale) as the button's tooltip instead. The name is always the account's real one,
     *  never Name Changer's (killer560, 2026-10-15: "Do not have the custom ign color work on this page"). */
    private static void installPlayingAs(Screen screen, SwapAccountsButton swap, String name, int cx, int chipY) {
        if (chipY + CHIP_HEIGHT > screen.height - FOOTER_CLEARANCE) {
            swap.setTooltip(Tooltip.create(Component.literal("Playing as " + name)));
            return;
        }
        playingAsY = chipY;
        ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, partialTick) -> {
            if (!MainMenuTheme.active() || !swap.visible) return;
            try {
                float alpha = swap.getAlpha();
                if (alpha <= 0.02f) return;
                MainMenuChrome.drawPlayingAs(graphics, cx, chipY, name, alpha);
            } catch (Throwable t) {
                MainMenuTheme.fail("playing-as line", t);
            }
        });
    }

    /** Where the chip was put (testkit). */
    private static volatile int playingAsY = -1;

    public static int playingAsY() { return playingAsY; }


    private static String translationKey(AbstractWidget w) {
        Component message = w.getMessage();
        if (message == null) return null;
        ComponentContents contents = message.getContents();
        return contents instanceof TranslatableContents tc ? tc.getKey() : null;
    }

    /** ModMenu's Mods button (ModMenuButtonWidget) or its icon variant (UpdateCheckerTexturedButtonWidget in Mod
     *  Menu 18 / 26.1.2, SmallModMenuButtonWidget in Mod Menu 20 / 26.2; javap of both jars), matched by class
     *  name so ModMenu stays optional at runtime. */
    private static boolean isModMenuButton(AbstractWidget w) {
        String name = w.getClass().getName();
        return name.startsWith(MODMENU_PACKAGE)
                && (name.endsWith(".ModMenuButtonWidget") || name.endsWith(".UpdateCheckerTexturedButtonWidget")
                        || name.endsWith(".SmallModMenuButtonWidget"));
    }
}
