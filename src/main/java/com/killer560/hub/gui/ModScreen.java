package com.killer560.hub.gui;

import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.gui.tab.CategoryTab;
import com.killer560.hub.gui.tab.FolderTab;
import com.killer560.hub.gui.tab.HomeTab;
import com.killer560.hub.gui.tab.KeyCaptureTab;
import com.killer560.hub.gui.tab.MenuCategories;
import com.killer560.hub.hud.GuiRects;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ComponentPath;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.FocusNavigationEvent;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.AfterStartup;

/**
 * The mod menu ("Option A"): a header bar (name, version, variant, search box, Discord / GitHub / features buttons), a category sidebar with
 * on/total counts, a grid of FEATURE CARDS (name, one line, the feature's own switch) and, on a click, a settings DRAWER holding that feature's tab.
 */
public class ModScreen extends Screen {

    // ---- persistent state (static: survives closing and reopening the menu) ----------------------------------------
    private static List<BaseTab> tabs;
    private static int selectedTab = 0;
    /** True when the sidebar's Favorites entry is selected (it is not a category of {@link #tabs}). */
    private static boolean favouritesSelected = false;
    /** The feature whose drawer is open, or null. */
    private static BaseTab openFeature;
    /** The drawer's (or a page's) scroll, in GUI units. */
    private static int scrollOffset = 0;
    /** The card grid's scroll. */
    private static int gridScroll = 0;
    private static String searchQuery = "";
    /** A tab to select by NAME on the next init. */
    private static String pendingTabName;
    /** The scrolling content pane's top edge, for a widget that keeps itself in view (the Custom Crosshair preview). */
    private static int paneTop = 0;

    private final Screen parent;

    // ---- layout (recomputed by layout()) ---------------------------------------------------------------------------
    private int panelX, panelY, panelW, panelH;
    private int headerX, headerY, headerW, headerH;
    private int sideX, sideY, sideW, sideH;
    /** A sidebar row's height: less in a low window, so the last row stays in the panel. */
    private int sideRowH;
    private int gridX, gridY, gridW, gridH;
    private int drawerX, drawerY, drawerW, drawerH;
    private boolean drawerOverlay;
    private int contentX, contentY, contentW;
    private int searchX, searchY, searchW, searchH;

    private EditBox searchField;
    private boolean paletteOpen;
    private int maxScroll = 0;
    private int visibleContentHeight = 0;
    private ScrollingContentPane contentPane;
    /** The open drawer's own master row (its switch in the header presses it), or null. */
    private MasterSwitch drawerMaster;
    /** The drawer's Basic / Advanced strip: the "▶ Advanced" header row it opens and closes, or null. */
    private SettingsButtonWidget advancedHeader;

    private enum ItemKind { CARD, HEADER, BLOCK }

    /** One thing in the center grid, positioned in grid-content coordinates (before {@link #gridScroll}). */
    private static final class Item {
        final ItemKind kind;
        final BaseTab tab;
        final String text;
        final boolean red;
        final Block block;
        int x, y, w, h;

        Item(ItemKind kind, BaseTab tab, String text, boolean red, Block block) {
            this.kind = kind;
            this.tab = tab;
            this.text = text;
            this.red = red;
            this.block = block;
        }
    }

    /** A full-width piece of the Home page. */
    private interface Block {
        int height(int width);

        void render(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY);

        boolean click(int x, int y, int w, double mx, double my);

        /** A press of mouse {@code button}; a block that has no right-click meaning ignores every button but the left. */
        default boolean click(int x, int y, int w, double mx, double my, int button) {
            return button == 0 && click(x, y, w, mx, my);
        }
    }

    private final List<Item> items = new ArrayList<>();
    private int gridContentH;
    private int gridMax;
    private static final int CARD_H = FeatureCards.CARD_H;
    private static final int CARD_MIN_W = FeatureCards.CARD_MIN_W;
    private static final int GAP = 6;
    private static final int GRID_PAD = 6;

    private record SideEntry(String label, String icon, int tab, boolean favourites, int x, int y, int w, int h,
                             Item jump) {
        SideEntry(String label, String icon, int tab, boolean favourites, int x, int y, int w, int h) {
            this(label, icon, tab, favourites, x, y, w, h, null);
        }

        /** A section row under the selected category (Legit, Cheat, a group): a click scrolls the grid to it. */
        boolean sub() {
            return jump != null;
        }
    }

    /** A section row's height and indent under its category. */
    private static final int SUB_ROW_H = 13;
    private static final int SUB_INDENT = 10;

    private final List<SideEntry> side = new ArrayList<>();
    private final List<Integer> sideSeparators = new ArrayList<>();

    /** One search hit: a feature (its name matched) or a setting inside one. */
    public record Result(BaseTab tab, String label, boolean feature, String where) {
    }

    private final List<Result> results = new ArrayList<>();
    private int paletteSel = 0;
    private int paletteScroll = 0;
    /** How many of {@link #results} are features (they come first); the rest are settings (searchsplit-1202). */
    private int palFeatures = 0;
    /** The text changed since {@link #results} was listed. */
    private boolean searchDue;
    /** Tabs are still being read for the typed text ({@link MenuSearch#step}): {@link #results} can grow. */
    private boolean searchReading;
    private long searchListedAt;
    /** The longest a frame reads tabs for the search, and how often the hits are listed again meanwhile. */
    private static final long SEARCH_STEP_NANOS = 4_000_000L, SEARCH_LIST_NANOS = 100_000_000L;
    private int palX, palY, palW, palRowsY, palRows;
    private static final int PAL_ROW = 16;
    private static final int PAL_HEAD_FEATURES = -1, PAL_HEAD_SETTINGS = -2, PAL_GAP = -3;

    // ---- links (the ones the mod already publishes) -----------------------------------------------------------------
    public static final String DISCORD_URL = "https://discord.gg/hkQMF5fE84";
    /** The mod's YouTube channel. */
    public static final String YOUTUBE_URL = "https://www.youtube.com/@Killer560_iscool";
    static final String WEBSITE_URL = "https://killer560smod.pages.dev";
    static final String GITHUB_URL = "https://github.com/" + com.killer560.hub.autoupdate.BuildInfo.REPO;
    static final String FEATURES_URL = WEBSITE_URL + "/features";

    /** A setting the drawer should scroll to and flash after the next build (a search hit). */
    private static String pendingFocusLabel;
    /** Set while a search hit's closed section was opened to look for it again (once). */
    private boolean focusRetried;
    private AbstractWidget flashWidget;
    private long flashUntil;

    // ---- animation (gui/MenuAnim) ---------------------------
    /** Per-card animation state, by feature (the grid's items are rebuilt on every change; this is not). */
    private static final class CardAnim {
        final MenuAnim.Tween hover = new MenuAnim.Tween(MenuAnim.HOVER_MS, false);
        final MenuAnim.Tween lift = new MenuAnim.Tween(MenuAnim.HOVER_MS, true);
        final MenuAnim.Tween knob = new MenuAnim.Tween(MenuAnim.TOGGLE_MS, true);
        final MenuAnim.Tween on = new MenuAnim.Tween(MenuAnim.TOGGLE_MS, false);
        final MenuAnim.Tween sel = new MenuAnim.Tween(MenuAnim.HOVER_MS, false);
        final MenuAnim.Tween press = new MenuAnim.Tween(MenuAnim.PRESS_MS, false);
        final MenuAnim.Tween x = new MenuAnim.Tween(MenuAnim.LAYOUT_MS, true);
        final MenuAnim.Tween y = new MenuAnim.Tween(MenuAnim.LAYOUT_MS, true);
        final MenuAnim.Tween w = new MenuAnim.Tween(MenuAnim.LAYOUT_MS, true);
    }

    private final Map<BaseTab, CardAnim> cardAnims = new IdentityHashMap<>();
    /** When this menu was first drawn, and when it was closed (its fade out is drawn over what comes next). */
    private long openedAt = Long.MIN_VALUE;
    private long closedAt = Long.MIN_VALUE;
    /** Which page the grid shows (category index, -2 Favorites); a change slides the new page in. */
    private int gridContext = Integer.MIN_VALUE;
    private long gridContextAt = Long.MIN_VALUE;
    private final MenuAnim.Tween gridScrollShown = new MenuAnim.Tween(MenuAnim.SCROLL_MS, true);
    /** The drawer's (or page's) scroll as drawn; widgets are laid out at {@link #scrollOffset}. */
    private final MenuAnim.Tween scrollShown = new MenuAnim.Tween(MenuAnim.SCROLL_MS, true);
    private Object scrollContext;
    /** The drawer: when it opened (slides in), when it switched feature (its content fades in), its title switch. */
    private long drawerOpenedAt = Long.MIN_VALUE;
    private long drawerSwitchedAt = Long.MIN_VALUE;
    private BaseTab drawerShownTab;
    private final MenuAnim.Tween drawerKnob = new MenuAnim.Tween(MenuAnim.TOGGLE_MS, true);
    private final MenuAnim.Tween drawerOn = new MenuAnim.Tween(MenuAnim.TOGGLE_MS, false);
    /** The drawer that was just closed, still sliding out (its widgets drawn, never clicked). */
    private ScrollingContentPane closingPane;
    private BaseTab closingTab;
    private MasterSwitch closingMaster;
    private SettingsButtonWidget closingAdvanced;
    private int closingX, closingY, closingW, closingH, closingContentY, closingVisible, closingScroll, closingMax;
    private long closingAt = Long.MIN_VALUE;
    /** The sidebar: the selection box's y, and each row's hover and selected shade. */
    private final MenuAnim.Tween sideSelY = new MenuAnim.Tween(MenuAnim.CATEGORY_MS, true);
    private MenuAnim.Tween[] sideHover = new MenuAnim.Tween[0];
    private MenuAnim.Tween[] sideSel = new MenuAnim.Tween[0];
    private long paletteShownAt = Long.MIN_VALUE;
    private long tooltipShownAt = Long.MIN_VALUE;
    /** True while a closed menu draws its fade out over the next screen (rows keep the menu's look). */
    static boolean drawingClosed;

    private CardAnim cardAnim(BaseTab tab) {
        return cardAnims.computeIfAbsent(tab, t -> new CardAnim());
    }

    public ModScreen(Screen parent) {
        this(parent, -1);
    }

    /** Top edge (GUI units) of the menu's scrolling content pane as last laid out. */
    public static int contentPaneTop() {
        return paneTop;
    }

    /** Opens the menu on the category, or the feature (its drawer open), called {@code name}. */
    public static ModScreen atTab(Screen parent, String name) {
        pendingTabName = name;
        return new ModScreen(parent, -1);
    }

    /** Throw the tab list away and rebuild it - and the open menu, if this is it (the testing build's marks). */
    public static void reloadTabs() {
        String open = openFeature == null ? null : openFeature.getClass().getName();
        tabs = null;
        openFeature = null;
        FeatureCards.clear();
        hasAdvanced.clear();
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (com.killer560.hub.compat.McCompat.screen(mc) instanceof ModScreen screen) {
            ensureTabs();
            if (open != null) {
                for (BaseTab leaf : allLeaves()) {
                    if (leaf.getClass().getName().equals(open)) {
                        screen.navigateTo(leaf);
                    }
                }
            }
            screen.init(screen.width, screen.height);
        }
    }

    /** @param initialTab tab index to jump to, or -1 to keep whichever tab was last selected. */
    public ModScreen(Screen parent, int initialTab) {
        super(Component.literal("Killer560's Mod"));
        this.parent = parent;
        if (initialTab >= 0) {
            selectedTab = initialTab;
            favouritesSelected = false;
        }
    }

    private static boolean openKeyWasDown;
    private static boolean openKeyTypingLastTick;

    /** The Open Menu key (backslash by default), polled each tick: opens the menu in game with no screen open and not
     *  while typing (the same typing rule as the Edit HUD key). */
    public static void checkOpenKey(Minecraft client) {
        int code = com.killer560.hub.hud.HudConfig.getInstance().getOpenMenuKeyCode();
        if (code == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            openKeyWasDown = false;
            return;
        }
        boolean down = com.killer560.hub.util.KeyUtil.isKeyDown(client.getWindow(), code);
        boolean typing = com.killer560.hub.util.TypingDetector.isTyping(client);
        boolean typedLastTick = openKeyTypingLastTick;
        openKeyTypingLastTick = typing;
        if (down && !openKeyWasDown && McCompat.screen(client) == null && !typing && !typedLastTick && client.level != null) {
            client.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                    net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
            McCompat.setScreen(client, new ModScreen(null));
        }
        openKeyWasDown = down;
    }

    /** Builds the menu's cards if they are not there yet. */
    public static void ensureTabs() {
        if (tabs == null) {
            FeatureCards.clear();
            tabs = MenuCategories.build();
            if (com.killer560.hub.BuildVariant.TESTING) {
                tabs = com.killer560.hub.testing.TestingMenu.arrange(tabs);
            }
            MenuCategories.relink(tabs);
            CardReset.scan(tabs);
        }
    }

    /** How many cards {@link #warmUp} has read. */
    private static int warmed;

    /**
     * Makes the cards, reads each one (a few ms a tick) and draws the menu once into nothing. All of that loads and
     * links code the first time: 20 to 40 ms in the frame that opened the menu, up to 130 ms in the first look at a page.
     */
    public static void warmUp() {
        ensureTabs();
        long until = System.nanoTime() + 4_000_000L;
        List<BaseTab> leaves = allLeaves();
        while (warmed < leaves.size()) {
            if (System.nanoTime() > until) {
                AfterStartup.run(ModScreen::warmUp);
                return;
            }
            FeatureCards.description(leaves.get(warmed++));
        }
        Minecraft client = Minecraft.getInstance();
        if (!(McCompat.screen(client) instanceof ModScreen)) {
            ModScreen menu = new ModScreen(null);
            menu.width = client.getWindow().getGuiScaledWidth();
            menu.height = client.getWindow().getGuiScaledHeight();
            menu.init();
            menu.extractRenderState(new GuiGraphicsExtractor(client, new GuiRenderState(), -1, -1), -1, -1, 0f);
        }
    }

    @Override
    protected void init() {
        FeatureCards.clearText();
        FeatureCards.invalidate();
        ensureTabs();
        if (pendingTabName != null) {
            String want = pendingTabName;
            pendingTabName = null;
            boolean found = false;
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).name.equals(want)) {
                    selectCategory(i);
                    found = true;
                    break;
                }
            }
            if (!found) {
                for (BaseTab leaf : allLeaves()) {
                    if (leaf.name.equals(want)) {
                        navigateTo(leaf);
                        break;
                    }
                }
            }
        }
        if (selectedTab >= tabs.size() || selectedTab < 0) {
            selectedTab = 0;
        }
        if (openFeature != null && !allLeaves().contains(openFeature)) {
            openFeature = null;
        }

        // Panel: most of the canvas, as the mockup (the canvas is ~853x480 at every Auto Scaled window).
        // Nearly the full width: the drawer needs ~340 units of content (the narrowest the tabs were ever laid out at,
        // the old menu's smallest panel) beside a three-column grid.
        panelW = Math.min(this.width - 12, 1000);
        panelH = Math.max(Math.min(this.height - 12, 300), Math.min((int) (this.height * 0.90), 600));
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;

        headerX = panelX + 4; headerY = panelY + 4; headerW = panelW - 8; headerH = 26;
        int iconsW = 4 * 16 + 4;
        // The search box leaves the version its room.
        int brandW = 24 + Math.round(font.width("Killer560's Mod") * BRAND_SCALE) + font.width(headerVersion());
        searchW = Math.max(110, Math.min(Math.min(200, headerW / 3), headerW - 8 - iconsW - 6 - brandW));
        searchH = 16;
        searchX = headerX + headerW - 8 - iconsW - 6 - searchW;
        searchY = headerY + (headerH - searchH) / 2;
        searchField = new EditBox(this.font, searchX + 14, searchY + 4, searchW - 14 - 34, 10, Component.literal("Search"));
        searchField.setBordered(false);
        searchField.setMaxLength(64);
        searchField.setTextColor(MenuStyle.TXT);
        searchField.setTextShadow(MenuStyle.TEXT_SHADOW);
        // The hint is painted by drawHeader: EditBox draws its hint with a text shadow, which smears dark text on the
        // Light theme (the Profiles name box had the same bug, 786297ce).
        // The search is not kept across a reopen: its results list would cover the page you came back to.
        searchQuery = "";
        MenuSearch.invalidate();
        searchField.setValue(searchQuery);
        searchField.setResponder(text -> {
            if (text.isBlank()) {
                MenuSearch.invalidate();
            } else if (searchQuery.isBlank()) {
                FeatureCards.invalidate();
            }
            searchQuery = text;
            paletteOpen = !text.isBlank();
            paletteSel = 0;
            paletteScroll = 0;
            searchDue = true;
        });
        rebuild();
    }

    private void selectCategory(int index) {
        CommitEditBox.finishPending();
        selectedTab = index;
        favouritesSelected = false;
        gridScroll = 0;
        jumpedIndex = -1;
        if (openFeature != null && MenuCategories.category(openFeature) != tabs.get(index)) {
            openFeature = null;
            scrollOffset = 0;
        }
    }

    /** Opens {@code leaf}'s drawer in its own category (Favorites stays if it is starred there). */
    private void navigateTo(BaseTab leaf) {
        CommitEditBox.finishPending();
        BaseTab cat = MenuCategories.category(leaf);
        boolean keepFav = favouritesSelected && MenuConfig.getInstance().isFavourite(id(leaf));
        if (!keepFav) {
            int idx = tabs.indexOf(cat);
            if (idx >= 0) {
                selectedTab = idx;
                favouritesSelected = false;
            }
        }
        if (openFeature != leaf) {
            scrollOffset = 0;
        }
        openFeature = leaf;
        if (cat == leaf) {
            openFeature = null; // a top-level page (Profiles)
        }
    }

    /** Opens {@code leaf}'s drawer (navigating to its category) and rebuilds. For the testkit and the search. */
    public void openFeature(BaseTab leaf) {
        navigateTo(leaf);
        rebuild();
        scrollGridTo(leaf);
    }

    /** The feature whose drawer is open, or null. */
    public BaseTab openFeature() {
        return openFeature;
    }

    public void closeDrawer() {
        CommitEditBox.finishPending();
        if (openFeature != null) {
            FeatureCards.refresh(openFeature);
        }
        openFeature = null;
        scrollOffset = 0;
        rebuild();
    }

    /** Selects the sidebar entry called {@code name} ("Favorites" included) and rebuilds; false if there is none. */
    public boolean selectCategory(String name) {
        if ("Favorites".equals(name)) {
            favouritesSelected = true;
            gridScroll = 0;
            rebuild();
            return true;
        }
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).name.equals(name)) {
                selectCategory(i);
                rebuild();
                return true;
            }
        }
        return false;
    }

    public static String id(BaseTab tab) {
        return tab.getClass().getSimpleName();
    }

    /** Every feature tab of the menu (leaves of categories and groups, Home's sections, top-level pages). */
    public static List<BaseTab> allLeaves() {
        List<BaseTab> out = new ArrayList<>();
        ensureTabs();
        Set<BaseTab> seen = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (BaseTab t : tabs) {
            collectLeaves(t, out, seen);
        }
        return out;
    }

    private static void collectLeaves(BaseTab t, List<BaseTab> out, Set<BaseTab> seen) {
        if (t instanceof FolderTab f) {
            for (BaseTab s : f.subTabs()) {
                collectLeaves(s, out, seen);
            }
        } else if (seen.add(t)) {
            out.add(t);
        }
    }

    private BaseTab selected() {
        return tabs.get(selectedTab);
    }

    /** A top-level entry that is a single tab (Profiles) is shown as a page across the grid and drawer. */
    private boolean pageMode() {
        return !favouritesSelected && !(selected() instanceof FolderTab);
    }

    private void layout() {
        layoutPanels();
        if (sideHover.length != side.size()) {
            sideHover = new MenuAnim.Tween[side.size()];
            sideSel = new MenuAnim.Tween[side.size()];
            for (int i = 0; i < side.size(); i++) {
                sideHover[i] = new MenuAnim.Tween(MenuAnim.HOVER_MS, false);
                sideSel[i] = new MenuAnim.Tween(MenuAnim.CATEGORY_MS, false);
            }
        }
    }

    private void layoutPanels() {
        int bodyY = headerY + headerH + 5;
        int bodyH = panelY + panelH - 4 - bodyY;
        sideX = panelX + 4;
        sideY = bodyY;
        sideW = Math.max(110, Math.min(124, panelW * 13 / 100));
        sideH = bodyH;
        int restX = sideX + sideW + 5;
        int restW = panelX + panelW - 4 - restX;
        boolean drawer = openFeature != null && !pageMode();
        int wantDrawer = Math.max(DRAWER_MIN, Math.min(440, restW / 2));
        drawerOverlay = drawer && restW - wantDrawer - 5 < 2 * CARD_MIN_W + 2 * GRID_PAD;
        gridX = restX;
        gridY = bodyY;
        gridH = bodyH;
        if (drawer && !drawerOverlay) {
            drawerW = wantDrawer;
            gridW = restW - drawerW - 5;
            drawerX = gridX + gridW + 5;
        } else {
            gridW = restW;
            drawerW = drawerOverlay ? restW : wantDrawer;
            drawerX = drawerOverlay ? restX : restX + restW - drawerW;
        }
        drawerY = bodyY;
        drawerH = bodyH;

        side.clear();
        sideSeparators.clear();
        int y = sideY + 6;
        int rowH = Math.min(18, (sideH - 22) / (tabs.size() + 1) - 1);
        sideRowH = rowH;
        int x = sideX + 4;
        int w = sideW - 8;
        int home = indexOf(HomeTab.class);
        if (home >= 0) {
            side.add(new SideEntry(tabs.get(home).name, "⌂", home, false, x, y, w, rowH));
            y += rowH + 1;
        }
        side.add(new SideEntry("Favorites", "★", -1, true, x, y, w, rowH));
        y += rowH + 4;
        sideSeparators.add(y - 2);
        y += 4;
        int profiles = -1;
        for (int i = 0; i < tabs.size(); i++) {
            BaseTab t = tabs.get(i);
            if (i == home) {
                continue;
            }
            if (!(t instanceof FolderTab)) {
                profiles = profiles < 0 ? i : profiles;
                continue;
            }
            // Only the testing build's Untested category is a folder that is not a CategoryTab.
            String icon = t instanceof CategoryTab c ? c.icon : "⚑";
            side.add(new SideEntry(t.name, icon, i, false, x, y, w, rowH));
            y += rowH + 1;
            if (i == selectedTab && !favouritesSelected) {
                y = addSectionRows(x, y, w);
            }
        }
        y += 3;
        sideSeparators.add(y - 1);
        y += 4;
        for (int i = 0; i < tabs.size(); i++) {
            BaseTab t = tabs.get(i);
            if (i != home && !(t instanceof FolderTab)) {
                side.add(new SideEntry(t.name, "⇄", i, false, x, y, w, rowH));
                y += rowH + 1;
            }
        }
    }

    /**
     * The selected category's sections, as rows under it in the sidebar, so a click jumps the grid to that section.
     * Read from the grid's own headers, so any category gets them (a new one included): a first
     * run of cards is "Legit", then one row per header the grid draws (a group such as Secrets, the red Cheat block).
     * A category with no header has nothing to jump between and gets none, and so does Home (its one header is the
     * page's own). Rows that would run past the sidebar's bottom are left out. @return the y under the rows
     */
    private int addSectionRows(int x, int y, int w) {
        if (pageMode() || selected() instanceof HomeTab) {
            return y;
        }
        List<Item> heads = items.stream().filter(it -> it.kind == ItemKind.HEADER).toList();
        if (heads.isEmpty()) {
            return y;
        }
        List<SideEntry> rows = new ArrayList<>();
        int ry = y;
        if (!items.isEmpty() && items.get(0).kind == ItemKind.CARD) {
            rows.add(new SideEntry("Legit", "", -1, false, x + SUB_INDENT, ry, w - SUB_INDENT, SUB_ROW_H, items.get(0)));
            ry += SUB_ROW_H;
        }
        // A group inside the cheat block (the cheat Secrets) sits one step further in, under Cheat: the same name can
        // appear in both blocks.
        boolean inCheat = false;
        for (Item h : heads) {
            int in = SUB_INDENT + (inCheat ? 6 : 0);
            rows.add(new SideEntry(sectionLabel(h.text), "", -1, false, x + in, ry, w - in, SUB_ROW_H, h));
            ry += SUB_ROW_H;
            inCheat |= h.red && h.tab == null && "Cheat".equals(h.text);
        }
        // Whatever follows the categories (a separator and the page rows) still has to fit.
        int after = (sideRowH + 1) * (int) tabs.stream().filter(t -> !(t instanceof FolderTab)).count();
        if (ry + 8 + after > sideY + sideH - 4) {
            return y;
        }
        side.addAll(rows);
        return ry + 2;
    }

    /** A header's text as a sidebar row: "Cheat" stays, an all-caps or lower-case one reads in title case. */
    private static String sectionLabel(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (!text.equals(text.toUpperCase(Locale.ROOT)) && !text.equals(text.toLowerCase(Locale.ROOT))) {
            return text;
        }
        StringBuilder b = new StringBuilder();
        for (String word : text.toLowerCase(Locale.ROOT).split(" ")) {
            if (!word.isEmpty()) {
                b.append(b.length() == 0 ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
        }
        return b.toString();
    }

    /** The section row last pressed (its place among the section rows and its label) and the scroll that press left, so
     *  a press highlights what was pressed even when that section is too short to reach the top. Cleared by scrolling. */
    private int jumpedIndex = -1;
    private String jumpedLabel;
    private int jumpedScroll = -1;

    /**
     * The section row that holds the grid's current scroll: the section just pressed while the grid has not moved since; at the end of the scroll, the last section (one shorter than the view would otherwise never win); else the last section whose header is above the top third of the view (at the top of the scroll, the first).
     */
    private SideEntry currentSection() {
        List<SideEntry> subs = side.stream().filter(SideEntry::sub).toList();
        if (subs.isEmpty()) {
            return null;
        }
        if (jumpedIndex >= 0 && gridScroll == jumpedScroll && jumpedIndex < subs.size()
                && subs.get(jumpedIndex).label().equals(jumpedLabel)) {
            return subs.get(jumpedIndex);
        }
        if (gridMax > 0 && gridScroll >= gridMax) {
            return subs.get(subs.size() - 1);
        }
        int top = gridY + GRID_PAD;
        int line = gridScroll + (gridScroll <= 0 ? 1 : Math.max(1, (gridH - 2 * GRID_PAD) / 3));
        SideEntry cur = subs.get(0);
        for (SideEntry e : subs) {
            if (e.jump().y - top <= line) {
                cur = e;
            }
        }
        return cur;
    }

    /** Whether a section row is a cheat one (the red Cheat block or a group inside it). */
    private static boolean cheatSection(SideEntry e) {
        return e.jump() != null && e.jump().kind == ItemKind.HEADER && e.jump().red;
    }

    /** The section row the sidebar marks as current, or null. For the testkit. */
    public String currentSectionLabel() {
        SideEntry cur = currentSection();
        return cur == null ? null : cur.label();
    }

    /** The current section's marker bar {x, y, w, h, argb} in GUI pixels, or null. For the testkit. */
    public int[] currentSectionBar() {
        SideEntry cur = currentSection();
        if (cur == null) {
            return null;
        }
        int[] b = sectionBar(cur);
        return new int[]{b[0], b[1], b[2], b[3], cheatSection(cur) ? MenuStyle.RED_TITLE : MenuStyle.OR};
    }

    /** The marker bar beside a section row: x, y, w, h. A cheat one is a step wider so it reads apart from orange. */
    private static int[] sectionBar(SideEntry e) {
        int w = cheatSection(e) ? 3 : 2;
        return new int[]{e.x() - 2 - w, e.y() + 2, w, e.h() - 4};
    }

    /** Scrolls the grid so {@code it} is at its top (as far as the grid scrolls). */
    private void jumpTo(Item it) {
        gridScroll = Math.max(0, Math.min(gridMax, it.y - (gridY + GRID_PAD)));
    }

    /** As {@link #jumpTo}, and remembers the row pressed so it stays highlighted until the grid moves. */
    private void jumpToSection(SideEntry e) {
        jumpTo(e.jump());
        int i = 0;
        for (SideEntry o : side) {
            if (o == e) {
                jumpedIndex = i;
                jumpedLabel = e.label();
                jumpedScroll = gridScroll;
                return;
            }
            if (o.sub()) {
                i++;
            }
        }
    }

    /** The section rows under the selected category, as drawn. For the testkit. */
    public List<String> sideSections() {
        return side.stream().filter(SideEntry::sub).map(SideEntry::label).toList();
    }

    /** Presses the section row called {@code label} (as a click does); false if there is none. For the testkit. */
    public boolean pressSection(String label) {
        SideEntry hit = side.stream().filter(e -> e.sub() && e.label().equals(label)).findFirst().orElse(null);
        if (hit != null) {
            pressSectionRow(hit);
        }
        return hit != null;
    }

    /** The grid's scroll (where its clicks land), and the furthest it scrolls. For the testkit. */
    public int[] gridScrollState() {
        return new int[]{gridScroll, gridMax};
    }

    private void pressSectionRow(SideEntry e) {
        if (openFeature != null && drawerOverlay) {
            // The drawer covers the grid: close it, then find the same section in the grid laid out without it.
            String label = e.label();
            int nth = 0;
            for (SideEntry o : side) {
                if (o == e) {
                    break;
                }
                if (o.sub() && o.label().equals(label)) {
                    nth++;
                }
            }
            closeDrawer();
            for (SideEntry o : side) {
                if (o.sub() && o.label().equals(label) && nth-- == 0) {
                    jumpToSection(o);
                    return;
                }
            }
            return;
        }
        jumpToSection(e);
    }

    private int indexOf(Class<?> cls) {
        for (int i = 0; i < tabs.size(); i++) {
            if (cls.isInstance(tabs.get(i))) {
                return i;
            }
        }
        return -1;
    }

    /** How many times {@link #rebuild} ran (a press that rebuilds the tab itself is told apart by it). */
    private int rebuilds;

    private void rebuild() {
        rebuilds++;
        collectRowAnims();
        this.clearWidgets();
        SettingTooltips.clearScopes();
        // The items come first: the sidebar's section rows under the selected category are read from them.
        buildItems();
        layout();
        this.addRenderableWidget(searchField);
        drawerMaster = null;
        advancedHeader = null;
        contentPane = null;
        maxScroll = 0;
        visibleContentHeight = 0;

        layoutGrid();

        if (pageMode()) {
            contentX = gridX + 8;
            contentY = gridY + 8;
            contentW = gridW - 22;
            int bottom = gridY + gridH - 6;
            buildContent(selected(), bottom);
        } else if (openFeature != null) {
            int top = drawerY + 26;
            if (advancedLabel(openFeature)) {
                top += 16;
            }
            contentX = drawerX + 8;
            contentY = top + 4;
            contentW = drawerW - 22;
            BaseTab built = openFeature;
            boolean reserved = advancedLabel(built);
            buildContent(built, drawerY + drawerH - 6);
            for (AbstractWidget w : contentPane == null ? List.<AbstractWidget>of() : contentPane.children()) {
                if (w instanceof SettingsButtonWidget b && b.parts().look() == SettingsButtonWidget.Look.HEADER
                        && b.parts().label().equalsIgnoreCase("Advanced")) {
                    advancedHeader = b;
                }
            }
            // The strip's room is known only once the real drawer has been built (no off-screen build for it: a tab
            // can consume a one-shot flag in buildWidgets, like Translate's picker for /language). Lay out again once
            // if it changed.
            if (openFeature == built && (advancedHeader != null) != reserved) {
                hasAdvanced.put(built, advancedHeader != null);
                adoptRowAnims();
                noteDrawerChange();
                rebuild();
                return;
            }
        }
        adoptRowAnims();
        noteDrawerChange();
        resumeLiveDrag();
    }

    /** The pane and drawer as they were before this rebuild, kept in case the drawer just closed (it slides out). */
    private ScrollingContentPane priorPane;
    private BaseTab priorDrawerTab;
    private MasterSwitch priorMaster;
    private SettingsButtonWidget priorAdvanced;
    private int priorX, priorY, priorW, priorH, priorContentY, priorVisible, priorMax;

    /** Starts the drawer's open / switch / close animation when this rebuild changed which feature it shows. */
    private void noteDrawerChange() {
        BaseTab now = openFeature != null && !pageMode() ? openFeature : null;
        BaseTab before = drawerShownTab;
        drawerShownTab = now;
        if (now == before) {
            return;
        }
        ModuleKeybinds.cancelCapture();
        long t = MenuAnim.changeTime();
        if (before == null) {
            drawerOpenedAt = t;
            closingPane = null;
        } else if (now != null) {
            drawerSwitchedAt = t;
        } else if (priorPane != null && priorDrawerTab == before) {
            closingPane = priorPane;
            closingTab = before;
            closingMaster = priorMaster;
            closingAdvanced = priorAdvanced;
            closingX = priorX; closingY = priorY; closingW = priorW; closingH = priorH;
            closingContentY = priorContentY; closingVisible = priorVisible; closingMax = priorMax;
            closingScroll = Math.round(scrollShown.get());
            closingAt = t;
        }
        if (now != null) {
            drawerKnob.snap(drawerMaster != null && drawerMaster.isOn() ? 1f : 0f);
            drawerOn.snap(drawerKnob.target());
        }
    }

    // ---- row animation hand-over: a rebuilt row keeps animating from where its predecessor was ----------------------
    private final Map<String, MenuAnim.RowAnim> priorRowAnims = new java.util.HashMap<>();
    private BaseTab priorRowTab;

    private BaseTab paneTab() {
        return pageMode() ? selected() : openFeature;
    }

    private void collectRowAnims() {
        priorRowAnims.clear();
        priorRowTab = null;
        priorPane = contentPane;
        priorDrawerTab = drawerShownTab;
        priorMaster = drawerMaster;
        priorAdvanced = advancedHeader;
        priorX = drawerX; priorY = drawerY; priorW = drawerW; priorH = drawerH;
        priorContentY = contentY; priorVisible = visibleContentHeight; priorMax = maxScroll;
        if (contentPane == null) {
            return;
        }
        priorRowTab = paneTab();
        for (AbstractWidget w : contentPane.children()) {
            if (w instanceof MenuAnim.Animated a) {
                String key = a.animKey();
                while (priorRowAnims.containsKey(key)) {
                    key = key + "#";
                }
                priorRowAnims.put(key, a.anim());
            }
        }
    }

    private void adoptRowAnims() {
        if (contentPane == null || priorRowAnims.isEmpty() || priorRowTab != paneTab()) {
            priorRowAnims.clear();
            return;
        }
        java.util.Set<String> used = new java.util.HashSet<>();
        for (AbstractWidget w : contentPane.children()) {
            if (w instanceof MenuAnim.Animated a) {
                String key = a.animKey();
                while (used.contains(key)) {
                    key = key + "#";
                }
                used.add(key);
                MenuAnim.RowAnim old = priorRowAnims.get(key);
                if (old != null && old != a.anim()) {
                    a.anim().copyFrom(old);
                }
            }
        }
        priorRowAnims.clear();
    }

    /**
     * A slider dragged while the menu is laid out again (HUD Scale resizes this menu live) is rebuilt as a
     * new widget: give the drag to the new one, so the press that started it keeps moving it until the release.
     */
    private void resumeLiveDrag() {
        String key = ThemedSliderButton.liveDragKey();
        if (key == null || contentPane == null) {
            return;
        }
        for (AbstractWidget w : contentPane.children()) {
            if (w instanceof ThemedSliderButton s && key.equals(s.dragKey())) {
                this.setFocused(contentPane);
                this.setDragging(true);
                contentPane.setFocused(s);
                contentPane.setDragging(true);
                return;
            }
        }
    }

    /** Whether the tab has an Advanced section (cached): its drawer then gets the Basic / Advanced strip. */
    private static final Map<BaseTab, Boolean> hasAdvanced = new IdentityHashMap<>();

    private boolean advancedLabel(BaseTab tab) {
        return tab != null && hasAdvanced.getOrDefault(tab, false);
    }

    private void buildContent(BaseTab tab, int visibleBottom) {
        paneTop = contentY;
        List<AbstractWidget> widgets = new ArrayList<>();
        int startY = contentY;
        if (com.killer560.hub.BuildVariant.TESTING) {
            widgets.addAll(com.killer560.hub.testing.TestingMenu.markButtons(tab, contentX, startY, contentW));
            startY += com.killer560.hub.testing.TestingMenu.MARK_ROW_HEIGHT;
        }
        List<AbstractWidget> built;
        boolean wasOnScreen = BaseTab.setOnScreenBuild(true);
        try {
            built = RowLayout.build(tab, contentX, startY, contentW, this::rebuild);
        } finally {
            BaseTab.setOnScreenBuild(wasOnScreen);
        }
        for (AbstractWidget w : built) {
            SettingTooltips.scope(w, tab.name);
        }
        if (openFeature == tab && contentW < STACK_BELOW && !tab.keepsRows()) {
            stackRows(built, contentX, contentW);
        } else if (openFeature == tab) {
            widenLoneRows(built, contentX, contentW);
        }
        if (openFeature == tab) {
            RowLayout.normalize(built); // a slider's height follows the width it ended up with
        }
        widgets.addAll(built);
        java.util.Set<AbstractWidget> dimmed = java.util.Set.of();
        AbstractWidget banner = null;
        SettingsButtonWidget dropped = null;
        if (openFeature == tab) {
            drawerMaster = MasterSwitch.of(tab, built);
            if (drawerMaster != null) {
                FeatureCards.setKnownState(tab, drawerMaster.isOn());
                List<SettingsButtonWidget> parts = drawerMaster.parts();
                if (parts.size() == 1 && aloneOnLine(parts.get(0), widgets)) {
                    dropped = parts.get(0);
                    dropRow(widgets, dropped);
                }
                if (!drawerMaster.isOn() && !tab.liveWhileOff()) {
                    dimmed = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
                    for (AbstractWidget w : built) {
                        if (!parts.contains(w)) {
                            dimmed.add(w);
                        }
                    }
                    for (AbstractWidget w : widgets) {
                        if (w.getY() >= startY) {
                            w.setY(w.getY() + BANNER_PITCH);
                        }
                    }
                    String blocked = drawerMaster.blockedReason();
                    banner = offBanner(startY, blocked);
                    widgets.add(0, banner);
                    if (blocked == null) {
                        AbstractWidget turnOn = SettingsButtonWidget.builder(Component.literal("Turn on"), b -> pressDrawerMaster())
                                .primary().bounds(contentX + contentW - 62, startY + 2, 58, BANNER_H - 4).build();
                        SettingTooltips.scope(turnOn, tab.name);
                        widgets.add(1, turnOn);
                    }
                }
                // Every module's toggle key, as the drawer's very last row: ModuleKeybinds.
                int bottom = bottomOf(widgets, startY, true);
                AbstractWidget keyRow = ModuleKeybinds.row(id(tab), contentX, bottom + 8, contentW);
                SettingTooltips.scope(keyRow, tab.name);
                widgets.add(keyRow);
            }
        }

        if (pendingFocusLabel != null) {
            String want = pendingFocusLabel.toLowerCase(Locale.ROOT);
            AbstractWidget hit = rowNamed(widgets, banner, want);
            boolean found = hit != null;
            if (found) {
                scrollOffset = Math.max(0, hit.getY() - contentY - 24);
                flashWidget = hit;
                flashUntil = System.currentTimeMillis() + 1600;
            }
            if (!found && dropped != null && label(dropped).toLowerCase(Locale.ROOT).contains(want)) {
                // The card's own switch, now the drawer's: show the banner if there is one.
                scrollOffset = 0;
                flashWidget = banner;
                flashUntil = System.currentTimeMillis() + 1600;
                found = true;
            }
            if (!found && !focusRetried) {
                // A setting found by search can sit in a closed Advanced section: open it (its own saved flag) and look
                // again once the tab has rebuilt.
                for (AbstractWidget w : widgets) {
                    if (w instanceof SettingsButtonWidget b && b.parts().look() == SettingsButtonWidget.Look.HEADER
                            && !b.parts().on()) {
                        focusRetried = true;
                        int before = rebuilds;
                        b.press();
                        if (rebuilds == before) {
                            rebuild();
                        }
                        return;
                    }
                }
            }
            pendingFocusLabel = null;
            focusRetried = false;
        }

        int naturalBottom = bottomOf(widgets, contentY, false);
        visibleContentHeight = visibleBottom - contentY;
        maxScroll = Math.max(0, (naturalBottom + 6 - contentY) - visibleContentHeight);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
        for (AbstractWidget w : widgets) {
            w.setY(w.getY() - scrollOffset);
        }
        // The pane reaches 4 units above the first row, so a row scrolled to the very top is clear of the clip edge.
        contentPane = new ScrollingContentPane(contentX - 4, contentY - 4, contentW + 8, visibleContentHeight + 4, widgets);
        contentPane.dimmed = dimmed;
        this.addRenderableWidget(contentPane);
    }

    /** The row whose whole name is {@code want} ("Min Profit", not "Min Profit Per Day" above it), else the first that holds it. */
    private static AbstractWidget rowNamed(List<AbstractWidget> rows, AbstractWidget banner, String want) {
        AbstractWidget part = null;
        for (AbstractWidget w : rows) {
            String l = w == banner ? "" : label(w).toLowerCase(Locale.ROOT);
            if (l.equals(want) || l.startsWith(want + ":")) {
                return w;
            }
            if (part == null && l.contains(want)) {
                part = w;
            }
        }
        return part;
    }

    private long resetArmedAt;

    private boolean resetArmed() {
        return System.currentTimeMillis() - resetArmedAt < 4000;
    }

    /** The drawer's "Reset" word beside the star: a card with settings of its own only. */
    private int[] drawerResetBounds() {
        if (openFeature == null || !CardReset.resettable(openFeature)) {
            return null;
        }
        int[] st = drawerStarBounds();
        return new int[]{st[0] - 36, drawerY + 5, 34, 14};
    }

    /** The OFF banner's height and the room it takes above the rows (the standard row pitch). */
    static final int BANNER_H = 20;
    private static final int BANNER_PITCH = 24;
    /** How strongly the rows of an OFF feature are drawn (they stay usable). */
    private static final float OFF_ROW_FADE = 0.4f;
    public static final String BANNER_TEXT = "OFF: these settings do nothing";

    /** The banner across the top of an OFF feature's drawer; the Turn on button is placed on it. */
    private AbstractWidget offBanner(int y, String blocked) {
        String text = blocked == null ? BANNER_TEXT : font.plainSubstrByWidth(blocked, contentW - 14);
        return new PaintedPanel(contentX, y, contentW, BANNER_H, Component.literal(text), (g, x, by, w, h, hov) -> {
            GuiRects r = GuiRects.begin(g);
            r.fill(x, by, x + w, by + h, MenuStyle.RED_BAND);
            r.outline(x, by, w, h, MenuStyle.RED);
            r.submit();
            g.text(font, text, x + 7, by + (h - 8) / 2, MenuStyle.RED_TITLE, MenuStyle.TEXT_SHADOW);
        });
    }

    /** Whether nothing else shares {@code row}'s line. */
    private static boolean aloneOnLine(AbstractWidget row, List<AbstractWidget> widgets) {
        for (AbstractWidget w : widgets) {
            if (w != row && w.visible && w.getY() < row.getY() + row.getHeight() && w.getY() + w.getHeight() > row.getY()) {
                return false;
            }
        }
        return true;
    }

    /** Takes {@code row} out (the drawer's switch stands for it) and closes its gap. */
    private static void dropRow(List<AbstractWidget> widgets, AbstractWidget row) {
        widgets.remove(row);
        int below = Integer.MAX_VALUE;
        for (AbstractWidget w : widgets) {
            if (w.getY() >= row.getY() + row.getHeight()) {
                below = Math.min(below, w.getY());
            }
        }
        if (below == Integer.MAX_VALUE) {
            return;
        }
        for (AbstractWidget w : widgets) {
            if (w.getY() >= below) {
                w.setY(w.getY() - (below - row.getY()));
            }
        }
    }

    private static int bottomOf(List<AbstractWidget> widgets, int floor, boolean visibleOnly) {
        int bottom = floor;
        for (AbstractWidget w : widgets) {
            if (w.visible || !visibleOnly) {
                bottom = Math.max(bottom, w.getY() + w.getHeight());
            }
        }
        return bottom;
    }

    /** A drawer narrower than this stacks a tab's side-by-side setting rows (see {@link #stackRows}). */
    private static final int STACK_BELOW = 380;
    /** The drawer's narrowest: 340 units of content (22 go to its padding and scrollbar). */
    private static final int DRAWER_MIN = 362;

    static boolean isSimpleRow(AbstractWidget w) {
        return w instanceof SettingsButtonWidget || w instanceof ThemedSliderButton || w instanceof RangeSliderWidget;
    }

    /**
     * Puts side-by-side setting rows one under the other, each the drawer's full width, and moves everything below down
     * to make room (in the narrow drawer a half-width row cut most labels
     * short). Only a line made purely of plain setting rows (buttons and sliders sharing one y, nothing else overlapping
     * it) is stacked; a line holding anything else (a text box and its Set button, a preview, a list) keeps its layout and
     * only moves down. Every widget keeps its own behavior - only its x, y and width change.
     */
    static void stackRows(List<AbstractWidget> widgets, int x, int width) {
        List<AbstractWidget> order = new ArrayList<>(widgets);
        order.sort(java.util.Comparator.comparingInt(AbstractWidget::getY).thenComparingInt(AbstractWidget::getX));
        Map<AbstractWidget, Integer> newY = new IdentityHashMap<>();
        // rows: simple widgets grouped by identical y
        java.util.TreeMap<Integer, List<AbstractWidget>> rows = new java.util.TreeMap<>();
        for (AbstractWidget w : order) {
            if (isSimpleRow(w) && w.visible) {
                rows.computeIfAbsent(w.getY(), k -> new ArrayList<>()).add(w);
            }
        }
        // the shift to apply to anything starting at or below a given y, built row by row
        java.util.TreeMap<Integer, Integer> shiftFrom = new java.util.TreeMap<>();
        int shift = 0;
        Set<AbstractWidget> stacked = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Map.Entry<Integer, List<AbstractWidget>> e : rows.entrySet()) {
            List<AbstractWidget> row = e.getValue();
            int y = e.getKey();
            int h = row.stream().mapToInt(AbstractWidget::getHeight).max().orElse(0);
            if (order.stream().anyMatch(w -> !row.contains(w) && w.visible && w.getY() < y + h && w.getY() + w.getHeight() > y)) {
                continue;
            }
            if (row.size() < 2) {
                // A row with no partner (its partner hidden, or none planned) still sat at half width, so its switch
                // stopped in the middle of the drawer while every stacked row's sat on the right edge.
                // It takes the full width like the rest; nothing moves down.
                AbstractWidget w = row.get(0);
                if (w.getWidth() < width) {
                    w.setX(x);
                    w.setWidth(width);
                }
                continue;
            }
            int pitch = h + RowLayout.ROW_GAP;
            int base = y + shiftAt(shiftFrom, y);
            for (int i = 0; i < row.size(); i++) {
                AbstractWidget w = row.get(i);
                newY.put(w, base + i * pitch);
                w.setX(x);
                w.setWidth(width);
                stacked.add(w);
            }
            shift += (row.size() - 1) * pitch;
            shiftFrom.put(y + h, shift);
        }
        if (shiftFrom.isEmpty()) {
            return;
        }
        for (AbstractWidget w : order) {
            if (stacked.contains(w)) {
                w.setY(newY.get(w));
            } else {
                w.setY(w.getY() + shiftAt(shiftFrom, w.getY()));
            }
        }
    }

    /**
     * In a drawer wide enough for side-by-side rows: a plain setting row with nothing beside it (its partner hidden by a
     * toggle, or none planned) takes the full width, so its switch or value sits on the drawer's right edge with the
     * right-hand column's instead of stopping halfway.
     * Only x and width change.
     */
    static void widenLoneRows(List<AbstractWidget> widgets, int x, int width) {
        for (AbstractWidget w : widgets) {
            if (!isSimpleRow(w) || !w.visible || w.getWidth() >= width) {
                continue;
            }
            if (widgets.stream().noneMatch(o -> o != w && o.visible && o.getY() < w.getY() + w.getHeight() && o.getY() + o.getHeight() > w.getY())) {
                w.setX(x);
                w.setWidth(width);
            }
        }
    }

    private static int shiftAt(java.util.TreeMap<Integer, Integer> shiftFrom, int y) {
        Map.Entry<Integer, Integer> e = shiftFrom.floorEntry(y);
        return e == null ? 0 : e.getValue();
    }

    static String label(AbstractWidget w) {
        String s = w.getMessage().getString();
        String plain = net.minecraft.ChatFormatting.stripFormatting(s);
        return plain == null ? s : plain;
    }

    private void buildItems() {
        items.clear();
        if (pageMode()) {
            return;
        }
        if (favouritesSelected) {
            List<BaseTab> leaves = allLeaves();
            for (String fav : MenuConfig.getInstance().getFavourites()) {
                leaves.stream().filter(leaf -> !hiddenByStreamer(leaf) && id(leaf).equals(fav)).findFirst().ifPresent(this::addCard);
            }
            if (items.isEmpty()) {
                addBlock(new HintBlock(
                        "No favorites yet. Click the star on a feature card, or in a drawer's title bar, to pin it here."));
            }
            return;
        }
        BaseTab cat = selected();
        if (cat instanceof HomeTab) {
            addBlock(new HeroBlock());
            addBlock(new ThemeBlock());
            items.add(new Item(ItemKind.HEADER, null, "Mod settings", false, null));
        }
        FolderTab folder = (FolderTab) cat;
        List<BaseTab> legit = new ArrayList<>();
        List<BaseTab> cheat = new ArrayList<>();
        for (BaseTab s : folder.subTabs()) {
            if (cat instanceof HomeTab && s.isMenuThemePage()) {
                continue; // killer560, 2026-10-13: set from Home's Menu Theme row; Customize... still opens its drawer
            }
            if (hiddenByStreamer(s)) {
                continue;
            }
            (s.isCheatOnly() ? cheat : legit).add(s);
        }
        addSections(legit, false);
        if (!cheat.isEmpty()) {
            items.add(new Item(ItemKind.HEADER, null, "Cheat", true, null));
            addSections(cheat, true);
        }
    }

    private void addSections(List<BaseTab> sections, boolean cheatBlock) {
        List<FolderTab> groups = new ArrayList<>();
        for (BaseTab s : sections) {
            if (s instanceof FolderTab g) {
                groups.add(g);
            } else {
                addCard(s);
            }
        }
        // The groups kept together (Secrets, Puzzle Solvers) follow as titled runs of cards.
        for (FolderTab g : groups) {
            items.add(new Item(ItemKind.HEADER, g, g.name, cheatBlock || g.isCheatOnly(), null));
            boolean cheatHeader = cheatBlock || g.isCheatOnly();
            for (BaseTab s : g.subTabs()) {
                if (s instanceof FolderTab || hiddenByStreamer(s)) {
                    continue;
                }
                if (s.isCheatOnly() && !cheatHeader) {
                    // A group's cheat cards come last (MenuCategories.cheatLastGroup), under their own red header.
                    items.add(new Item(ItemKind.HEADER, null, "Cheat", true, null));
                    cheatHeader = true;
                }
                addCard(s);
            }
        }
    }

    private void addCard(BaseTab tab) {
        items.add(new Item(ItemKind.CARD, tab, null, false, null));
    }

    private void addBlock(Block block) {
        items.add(new Item(ItemKind.BLOCK, null, null, false, block));
    }

    private int gridInnerX() {
        return gridX + GRID_PAD;
    }

    private int gridInnerW() {
        return gridW - 2 * GRID_PAD - 6;
    }

    private boolean laidCompact;

    private void layoutGrid() {
        int cardH = FeatureCards.cardH();
        laidCompact = cardH != CARD_H;
        int innerW = gridInnerW();
        int cols = Math.max(1, Math.min(5, (innerW + GAP) / (CARD_MIN_W + GAP)));
        int cardW = (innerW - (cols - 1) * GAP) / cols;
        int x0 = gridInnerX();
        int y = gridY + GRID_PAD;
        int col = 0;
        boolean first = true;
        for (Item it : items) {
            if (it.kind == ItemKind.CARD) {
                if (col == cols) {
                    col = 0;
                    y += cardH + GAP;
                }
                it.x = x0 + col * (cardW + GAP);
                it.y = y;
                it.w = cardW;
                it.h = cardH;
                col++;
                first = false;
                continue;
            }
            if (col > 0) {
                y += cardH + GAP;
                col = 0;
            }
            if (it.kind == ItemKind.HEADER && !first) {
                y += 2;
            }
            it.x = x0;
            it.y = y;
            it.w = innerW;
            it.h = it.kind == ItemKind.HEADER ? 14 : it.block.height(innerW);
            y += it.h + GAP;
            first = false;
        }
        if (col > 0) {
            y += cardH + GAP;
        }
        gridContentH = y - (gridY + GRID_PAD) + GRID_PAD - GAP;
        gridMax = Math.max(0, gridContentH - (gridH - 2 * GRID_PAD) + GRID_PAD);
        gridScroll = Math.max(0, Math.min(gridScroll, gridMax));
        placeCards();
    }

    /**
     * Gives every card its new place. On the same page a card that moved (the drawer opened and the grid narrowed, a
     * favorite was removed) glides there; a new page puts every card in place at once and slides the page in.
     */
    private void placeCards() {
        int ctx = pageMode() ? -3 : favouritesSelected ? -2 : selectedTab;
        boolean switched = ctx != gridContext;
        if (switched) {
            if (gridContext != Integer.MIN_VALUE) {
                gridContextAt = MenuAnim.changeTime();
            }
            gridContext = ctx;
            gridScrollShown.snap(gridScroll);
        }
        for (Item it : items) {
            if (it.kind != ItemKind.CARD) {
                continue;
            }
            CardAnim a = cardAnim(it.tab);
            if (switched || !a.x.placed()) {
                a.x.snap(it.x);
                a.y.snap(it.y);
                a.w.snap(it.w);
            } else {
                a.x.set(it.x);
                a.y.set(it.y);
                a.w.set(it.w);
            }
        }
    }

    private void scrollGridTo(BaseTab leaf) {
        for (Item it : items) {
            if (it.kind == ItemKind.CARD && it.tab == leaf) {
                int top = gridY + GRID_PAD;
                int bottom = gridY + gridH - GRID_PAD;
                if (it.y - gridScroll < top) {
                    gridScroll = it.y - top;
                } else if (it.y + it.h - gridScroll > bottom) {
                    gridScroll = it.y + it.h - bottom;
                }
                gridScroll = Math.max(0, Math.min(gridScroll, gridMax));
                return;
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        MenuAnim.input();
        if (paletteOpen) {
            layoutPalette();
        }
        if (paletteOpen && inside(mouseX, mouseY, palX, palY, palW, palRowsY + palRows * PAL_ROW - palY + 4)) {
            int max = Math.max(0, palRowCount() - palRows);
            paletteScroll = Math.max(0, Math.min(max, paletteScroll - (int) Math.signum(scrollY)));
            return true;
        }
        // A list that scrolls itself gets the wheel first, and keeps it while the cursor is over it.
        if (contentPane != null && contentPane.hoveredChild((int) mouseX, (int) mouseY) instanceof WheelTarget target
                && target.wheel(mouseX, mouseY, scrollY)) {
            return true;
        }
        boolean overContent = pageMode()
                ? inside(mouseX, mouseY, gridX, gridY, gridW, gridH)
                : openFeature != null && inside(mouseX, mouseY, drawerX, drawerY, drawerW, drawerH);
        if (overContent) {
            if (maxScroll > 0) {
                scrollOffset -= (int) Math.round(scrollY * 16);
                rebuild();
            }
            return true;
        }
        if (inside(mouseX, mouseY, gridX, gridY, gridW, gridH) && gridMax > 0) {
            gridScroll = Math.max(0, Math.min(gridMax, gridScroll - (int) Math.round(scrollY * 20)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(KeyEvent keyEvent) {
        MenuAnim.input();
        KeyCaptureTab listening = findListeningKeyCaptureTab();
        if (listening != null) {
            // One rule for every key row: Escape, Backspace and Delete clear the bind, anything else binds.
            listening.onKeyCaptured(com.killer560.hub.util.KeyUtil.captured(com.killer560.hub.compat.McInput.key(keyEvent)));
            rebuild();
            return true;
        }
        int key = keyEvent.key();
        // Ctrl F. A text box in the page or drawer
        // that has focus is asked first, so it keeps any Ctrl shortcut of its own; vanilla's EditBox has none on F.
        if (key == InputConstants.KEY_F && keyEvent.hasControlDown()) {
            GuiEventListener typing = contentPane == null ? null : contentPane.getFocused();
            if (typing instanceof EditBox && typing.keyPressed(keyEvent)) {
                return true;
            }
            focusSearch();
            return true;
        }
        boolean searching = searchField.isFocused() || paletteOpen;
        if (searching) {
            if (key == InputConstants.KEY_ESCAPE) {
                clearSearch();
                return true;
            }
            boolean opens = key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER;
            // text typed since the last frame, or nothing found so far: these keys act on the whole list
            if (paletteOpen && (searchDue || results.isEmpty())
                    && (opens || key == InputConstants.KEY_DOWN || key == InputConstants.KEY_UP)) {
                searchResults();
            }
            if (paletteOpen && !results.isEmpty()) {
                if (key == InputConstants.KEY_DOWN) {
                    paletteSel = Math.min(results.size() - 1, paletteSel + 1);
                    keepPaletteSelVisible();
                    return true;
                }
                if (key == InputConstants.KEY_UP) {
                    paletteSel = Math.max(0, paletteSel - 1);
                    keepPaletteSelVisible();
                    return true;
                }
                if (opens) {
                    activate(results.get(Math.max(0, Math.min(paletteSel, results.size() - 1))));
                    return true;
                }
            }
        }
        // Escape closes the menu with the drawer left open (reopening the menu reopens the same
        // drawer at the same scroll - openFeature and scrollOffset are static). The drawer's X closes the drawer.
        return super.keyPressed(keyEvent);
    }

    private void keepPaletteSelVisible() {
        int row = palRowOf(paletteSel);
        int top = paletteSel == 0 || paletteSel == palFeatures ? row - 1 : row; // keep the group header in view
        if (top < paletteScroll) {
            paletteScroll = top;
        } else if (palRows > 0 && row >= paletteScroll + palRows) {
            paletteScroll = row - palRows + 1;
        }
    }

    /** Puts the cursor in the search box (Ctrl F). */
    public void focusSearch() {
        this.setFocused(searchField);
        searchField.setFocused(true);
        paletteOpen = !searchQuery.isBlank();
    }

    private void clearSearch() {
        searchField.setValue("");
        searchQuery = "";
        paletteOpen = false;
        results.clear();
        searchField.setFocused(false);
        if (this.getFocused() == searchField) {
            this.setFocused(null);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        MenuAnim.input();
        // A tab waiting for a bind eats the next mouse press too, so a bind can be a mouse button.
        // Checked before anything else so the click doesn't also press what is under the cursor.
        KeyCaptureTab listening = findListeningKeyCaptureTab();
        if (listening != null && listening.supportsMouseCapture()) {
            listening.onMouseCaptured(com.killer560.hub.compat.McInput.button(event));
            rebuild();
            return true;
        }
        double mx = event.x();
        double my = event.y();
        int button = com.killer560.hub.compat.McInput.button(event);
        if (button == 0 && !(paletteOpen && !searchQuery.isBlank()) && startScrollDrag(mx, my)) {
            unfocusSearch();
            return true;
        }
        if (paletteOpen) {
            if (paletteClick(mx, my, button)) {
                return true;
            }
            if (!inside(mx, my, searchX, searchY, searchW, searchH)) {
                clearSearch();
                return true;
            }
        }
        if (inside(mx, my, searchX, searchY, searchW, searchH)) {
            focusSearch();
            return super.mouseClicked(event, doubleClick);
        }
        if (headerClick(mx, my, button)) {
            unfocusSearch();
            return true;
        }
        if (button == 0 && sidebarClick(mx, my)) {
            unfocusSearch();
            return true;
        }
        if (openFeature != null && !pageMode() && inside(mx, my, drawerX, drawerY, drawerW, drawerH)) {
            if (button == 0 && drawerHeaderClick(mx, my)) {
                unfocusSearch();
                return true;
            }
            return super.mouseClicked(event, doubleClick);
        }
        if (!pageMode() && inside(mx, my, gridX, gridY, gridW, gridH)) {
            unfocusSearch();
            if (button == 0 || button == 1) {
                // A right click reaches the Home blocks too, so the Main Menu: Fancy/Simple chip steps back on it.
                gridClick(mx, my, button);
            }
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    // ---- scrollbar dragging ----------------------------------------------------------------------------------------

    private enum Bar { GRID, CONTENT }

    /** The bar being dragged, or null; and where on its thumb it was taken (units below the thumb's top). */
    private Bar dragBar;
    private double dragGrab;

    /**
     * A scrollbar as drawn {x, top, height, offset, max, view}, or null when there is none to drag. The same numbers the
     * draw calls hand {@link MenuStyle#scrollbar}.
     */
    private int[] barGeometry(Bar bar) {
        if (bar == Bar.GRID) {
            if (pageMode() || (drawerOverlay && openFeature != null) || gridMax <= 0) {
                return null;
            }
            return new int[]{gridX + gridW - 7, gridY + 5, gridH - 10, gridScroll, gridMax, gridH - 2 * GRID_PAD};
        }
        if (maxScroll <= 0) {
            return null;
        }
        if (pageMode()) {
            return new int[]{gridX + gridW - 7, gridY + 5, gridH - 10, scrollOffset, maxScroll, visibleContentHeight};
        }
        if (openFeature == null) {
            return null;
        }
        return new int[]{drawerX + drawerW - 8, contentY, visibleContentHeight, scrollOffset, maxScroll,
                visibleContentHeight};
    }

    /** {thumb top, thumb height} of a bar, exactly as {@link MenuStyle#scrollbar} draws it. */
    private static int[] thumb(int[] b) {
        int height = b[2];
        int content = b[5] + b[4];
        int th = Math.max(14, height * b[5] / Math.max(1, content));
        int ty = b[1] + (height - th) * Math.max(0, Math.min(b[3], b[4])) / b[4];
        return new int[]{ty, th};
    }

    /** The bar's track {x, y, w, h} that takes a press: the 4-unit bar and a little either side of it. */
    public int[] scrollbarBounds(String which) {
        int[] b = barGeometry("grid".equalsIgnoreCase(which) ? Bar.GRID : Bar.CONTENT);
        return b == null ? null : new int[]{b[0] - 2, b[1], 8, b[2]};
    }

    /** A press on a bar: on the thumb it takes hold where it was pressed; on the track the thumb jumps under the cursor. */
    private boolean startScrollDrag(double mx, double my) {
        for (Bar bar : new Bar[]{Bar.CONTENT, Bar.GRID}) {
            int[] b = barGeometry(bar);
            if (b == null || b[2] <= 6 || !inside(mx, my, b[0] - 2, b[1], 8, b[2])) {
                continue;
            }
            int[] t = thumb(b);
            dragBar = bar;
            dragGrab = my >= t[0] && my < t[0] + t[1] ? my - t[0] : t[1] / 2.0;
            dragScroll(my);
            return true;
        }
        return false;
    }

    private void dragScroll(double my) {
        int[] b = barGeometry(dragBar);
        if (b == null) {
            dragBar = null;
            return;
        }
        int[] t = thumb(b);
        int travel = Math.max(1, b[2] - t[1]);
        int to = (int) Math.round((my - dragGrab - b[1]) * b[4] / travel);
        to = Math.max(0, Math.min(b[4], to));
        if (dragBar == Bar.GRID) {
            gridScroll = to;
            gridScrollShown.snap(to);
        } else if (to != scrollOffset) {
            scrollOffset = to;
            scrollShown.snap(to);
            rebuild();
        }
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (dragBar != null) {
            dragScroll(event.y());
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragBar != null) {
            dragBar = null;
            return true;
        }
        return super.mouseReleased(event);
    }

    private void unfocusSearch() {
        if (searchField.isFocused()) {
            searchField.setFocused(false);
        }
        if (this.getFocused() == searchField) {
            this.setFocused(null);
        }
    }

    private static boolean inside(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private static boolean inside(double mx, double my, int[] b) {
        return inside(mx, my, b[0], b[1], b[2], b[3]);
    }

    private static boolean inside(double mx, double my, int[] b, int pad) {
        return inside(mx, my, b[0] - pad, b[1] - pad, b[2] + 2 * pad, b[3] + 2 * pad);
    }

    /** The button click, for rows a screen draws itself. */
    public static void clickSound() {
        Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
    }

    private boolean headerClick(double mx, double my, int button) {
        if (button != 0) {
            return false;
        }
        // The fourth round icon is the YouTube channel.
        // Themes are picked in the Themes tab.
        String[] urls = {DISCORD_URL, GITHUB_URL, FEATURES_URL, YOUTUBE_URL};
        for (int i = 0; i < 4; i++) {
            int[] b = iconBounds(i);
            if (inside(mx, my, b)) {
                clickSound();
                com.killer560.hub.util.ExternalOpen.uri(urls[i]);
                return true;
            }
        }
        return false;
    }

    /** The header's round buttons {x, y, w, h}: 0 Discord, 1 GitHub, 2 website features page, 3 YouTube. */
    private boolean insideIcon(int mouseX, int mouseY, int i) {
        int[] b = iconBounds(i); // once, not four times a frame
        return inside(mouseX, mouseY, b);
    }

    public int[] iconBounds(int i) {
        int size = 14;
        int x = headerX + headerW - 8 - (4 - i) * (size + 2) + 2;
        return new int[]{x, headerY + (headerH - size) / 2, size, size};
    }

    private boolean sidebarClick(double mx, double my) {
        for (SideEntry e : side) {
            if (inside(mx, my, e.x(), e.y(), e.w(), e.h())) {
                clickSound();
                if (e.sub()) {
                    pressSectionRow(e);
                    return true;
                }
                if (e.favourites()) {
                    favouritesSelected = true;
                    gridScroll = 0;
                } else {
                    selectCategory(e.tab());
                    if (pageMode()) {
                        openFeature = null;
                        scrollOffset = 0;
                    }
                }
                rebuild();
                return true;
            }
        }
        return false;
    }

    // drawer header controls
    private int[] drawerCloseBounds() {
        return new int[]{drawerX + drawerW - 18, drawerY + 6, 12, 12};
    }

    private int[] drawerSwitchBounds() {
        return new int[]{drawerX + drawerW - 22 - MenuStyle.SWITCH_W - 4, drawerY + 7, MenuStyle.SWITCH_W,
                MenuStyle.SWITCH_H};
    }

    private int[] drawerStarBounds() {
        int sx = drawerMaster != null ? drawerSwitchBounds()[0] - 16 : drawerX + drawerW - 22 - 14;
        return new int[]{sx, drawerY + 5, 12, 14};
    }

    private int[] stripBounds(int i) {
        int y = drawerY + 26;
        int w = 52;
        return new int[]{drawerX + 8 + i * (w + 4), y, w, 14};
    }

    private boolean drawerHeaderClick(double mx, double my) {
        int[] c = drawerCloseBounds();
        if (inside(mx, my, c, 2)) {
            clickSound();
            closeDrawer();
            return true;
        }
        if (drawerMaster != null) {
            int[] s = drawerSwitchBounds();
            if (inside(mx, my, s, 2)) {
                clickSound();
                pressDrawerMaster();
                return true;
            }
        }
        int[] st = drawerStarBounds();
        if (inside(mx, my, st)) {
            clickSound();
            toggleFavourite(openFeature);
            return true;
        }
        int[] rs = drawerResetBounds();
        if (rs != null && inside(mx, my, rs)) {
            clickSound();
            if (resetArmed()) {
                resetArmedAt = 0;
                CardReset.reset(openFeature);
                rebuild();
            } else {
                resetArmedAt = System.currentTimeMillis();
            }
            return true;
        }
        if (advancedLabel(openFeature)) {
            for (int i = 0; i < 2; i++) {
                int[] b = stripBounds(i);
                if (inside(mx, my, b)) {
                    clickSound();
                    showAdvanced(i == 1);
                    return true;
                }
            }
        }
        return my < drawerY + 26 + (advancedLabel(openFeature) ? 16 : 0);
    }

    /** The drawer's Basic / Advanced strip: Advanced opens the tab's own Advanced section and scrolls to it, Basic closes
     *  it and goes back to the top. The section's own open flag (saved by the tab) stays the one source of truth. */
    private void showAdvanced(boolean advanced) {
        if (advancedHeader == null) {
            return;
        }
        boolean open = advancedHeader.parts().on();
        if (open != advanced) {
            advancedHeader.press();
        }
        if (advanced) {
            pendingFocusLabel = null;
            rebuild();
            if (advancedHeader != null) {
                scrollOffset += advancedHeader.getY() - contentY;
                rebuild();
            }
        } else {
            scrollOffset = 0;
            rebuild();
        }
    }

    /** The drawer title's switch: presses the open tab's own master row (exactly a click on it). */
    public void pressDrawerMaster() {
        if (drawerMaster == null || openFeature == null) {
            return;
        }
        BaseTab tab = openFeature;
        drawerMaster.press();
        FeatureCards.refresh(tab);
        rebuild();
    }

    private void toggleFavourite(BaseTab tab) {
        if (tab == null) {
            return;
        }
        MenuConfig cfg = MenuConfig.getInstance();
        cfg.setFavourite(id(tab), !cfg.isFavourite(id(tab)));
        cfg.save();
        rebuild();
    }

    /** Presses a card's switch: the tab's own master button, built off-screen (see {@link FeatureCards}). */
    public void toggleCard(BaseTab tab) {
        if (openFeature == tab && drawerMaster != null) {
            pressDrawerMaster();
            return;
        }
        FeatureCards.toggle(tab, () -> { });
        rebuild();
    }

    private void gridClick(double mx, double my, int button) {
        double gy = my + gridScroll;
        if (my < gridY + 2 || my > gridY + gridH - 2) {
            return;
        }
        for (Item it : items) {
            if (!inside(mx, gy, it.x, it.y, it.w, it.h)) {
                continue;
            }
            if (it.kind == ItemKind.BLOCK) {
                it.block.click(it.x, it.y - gridScroll, it.w, mx, my, button);
                return;
            }
            if (it.kind != ItemKind.CARD || button != 0) {
                return;
            }
            clickSound();
            cardAnim(it.tab).press.play(1f, 0f);
            int[] sw = cardSwitch(it);
            if (FeatureCards.state(it.tab) != null && inside(mx, gy, sw, 3)) {
                toggleCard(it.tab);
                return;
            }
            int[] st = cardStar(it);
            if (inside(mx, gy, st, 2)) {
                toggleFavourite(it.tab);
                return;
            }
            if (openFeature == it.tab) {
                closeDrawer();
            } else {
                if (openFeature != null) {
                    FeatureCards.refresh(openFeature);
                }
                openFeature = it.tab;
                scrollOffset = 0;
                rebuild();
                scrollGridTo(it.tab);
            }
            return;
        }
    }

    private static int[] cardSwitch(Item it) {
        return new int[]{it.x + it.w - 7 - MenuStyle.SWITCH_W, it.y + 7, MenuStyle.SWITCH_W, MenuStyle.SWITCH_H};
    }

    private static int[] cardStar(Item it) {
        return new int[]{it.h < CARD_H ? it.x + it.w - 25 : it.x + 5, it.y + it.h - 13, 10, 10};
    }

    /** Screen bounds {x, y, w, h} of {@code tab}'s card, its switch and its star (each null when not on screen). */
    public int[][] cardBounds(BaseTab tab) {
        for (Item it : items) {
            if (it.kind == ItemKind.CARD && it.tab == tab) {
                int[] sw = cardSwitch(it);
                int[] st = cardStar(it);
                return new int[][]{{it.x, it.y - gridScroll, it.w, it.h}, {sw[0], sw[1] - gridScroll, sw[2], sw[3]},
                        {st[0], st[1] - gridScroll, st[2], st[3]}};
            }
        }
        return null;
    }

    /**
     * Where a slider's knob belongs for the value it has just saved: the open drawer's (or page's) tab is built again
     * off-screen and the same row (same label, same position among rows of that label) is read back - its constructor
     * turns the saved setting into a knob position, exactly as opening the drawer would. Used only when that twin's text
     * matches the slider's (so it really describes the same value); null otherwise, and outside the menu.
     */
    static Double twinSliderValue(ThemedSliderButton slider) {
        if (!(McCompat.screen(Minecraft.getInstance()) instanceof ModScreen m) || m.contentPane == null) {
            return null;
        }
        BaseTab tab = m.paneTab();
        if (tab == null) {
            return null;
        }
        String key = slider.dragKey();
        int ordinal = 0;
        boolean found = false;
        for (AbstractWidget w : m.contentPane.children()) {
            if (w == slider) {
                found = true;
                break;
            }
            if (w instanceof ThemedSliderButton t && key.equals(t.dragKey())) {
                ordinal++;
            }
        }
        if (!found) {
            return null;
        }
        List<AbstractWidget> fresh;
        try {
            fresh = tab.buildWidgets(m.contentX, m.contentY, m.contentW, () -> { });
        } catch (RuntimeException e) {
            return null;
        }
        String text = slider.getMessage().getString();
        for (AbstractWidget w : fresh) {
            if (w instanceof ThemedSliderButton t && key.equals(t.dragKey()) && ordinal-- == 0) {
                return text.equals(t.getMessage().getString()) ? t.sliderValue() : null;
            }
        }
        return null;
    }

    /** Testkit: {@code tab}'s card animation as of the last frame - {hover, knob, on color, selected, press, x, y, w,
     *  lift} (x, y in grid-content units, before scroll) - or null when it has never been laid out. */
    public float[] cardAnimState(BaseTab tab) {
        CardAnim a = cardAnims.get(tab);
        return a == null ? null : new float[]{a.hover.get(), a.knob.get(), a.on.get(), a.sel.get(), a.press.get(),
                a.x.get(), a.y.get(), a.w.get(), a.lift.get()};
    }

    /** Testkit: the menu's own animations at the current clock - {open fade, open grow, drawer slide (1 hidden .. 0 in
     *  place), drawer fade, drawn drawer scroll, drawn grid scroll, page fade, closing drawer (1 while one slides out),
     *  sidebar selection y, drawer title switch knob, tooltip fade (0 when none is up), the drawer's (or page's) rows'
     *  opacity as last drawn}. */
    public float[] animState() {
        float slide = openFeature == null ? 1f : 1f - MenuAnim.progress(drawerOpenedAt, MenuAnim.DRAWER_MS, true);
        float dfade = openFeature == null ? 0f : MenuAnim.progress(drawerOpenedAt, MenuAnim.DRAWER_MS, false);
        boolean closing = closingPane != null && MenuAnim.progress(closingAt, MenuAnim.DRAWER_MS, false) < 1f;
        return new float[]{MenuAnim.progress(openedAt, MenuAnim.OPEN_MS, false),
                MenuAnim.progress(openedAt, MenuAnim.OPEN_MS, true), slide, dfade, scrollShown.get(),
                gridScrollShown.get(), MenuAnim.progress(gridContextAt, MenuAnim.CATEGORY_MS, false), closing ? 1f : 0f,
                sideSelY.get(), drawerKnob.get(),
                tooltipShownAt == Long.MIN_VALUE ? 0f : MenuAnim.progress(tooltipShownAt, MenuAnim.TOOLTIP_MS, false),
                contentPane == null ? 0f : contentPane.alpha};
    }

    /** Scrolls the grid so {@code tab}'s card is in view (no drawer change). */
    public void revealCard(BaseTab tab) {
        scrollGridTo(tab);
    }

    /** The features with a card on the current page, in order. */
    public List<BaseTab> cards() {
        return items.stream().filter(it -> it.kind == ItemKind.CARD).map(it -> it.tab).toList();
    }

    /** True while a tab waits for a key ("Press any key..."): that key is his, not a shortcut (util/TypingDetector). */
    public boolean isCapturingKey() {
        return findListeningKeyCaptureTab() != null;
    }

    private KeyCaptureTab findListeningKeyCaptureTab() {
        if (tabs == null) {
            return null;
        }
        BaseTab active = pageMode() ? selected() : openFeature;
        KeyCaptureTab moduleKey = ModuleKeybinds.listening(openFeature == null || pageMode() ? null : id(openFeature));
        if (moduleKey != null) {
            return moduleKey;
        }
        if (active instanceof KeyCaptureTab captureTab && captureTab.isListeningForKey()) {
            return captureTab;
        }
        if (active instanceof FolderTab folder) {
            return folder.findListeningKeyCaptureTab();
        }
        // Home's sections are pinned (always shown in the old menu): one of them waiting counts while Home is up.
        if (!favouritesSelected && selected() instanceof HomeTab home) {
            return home.findListeningKeyCaptureTab();
        }
        return null;
    }

    /** Every search hit for the text in the box (features first, then settings), whatever is not read yet read now.
     *  For Enter and the testkit. */
    public List<Result> searchResults() {
        if (searchDue || searchReading) {
            computeResults();
        }
        return new ArrayList<>(results);
    }

    /** Categories holding a search hit (the old menu's "visible tabs"), for the testkit. */
    private List<BaseTab> visibleTabs() {
        if (searchQuery.isBlank()) {
            return tabs;
        }
        return searchResults().stream().map(r -> MenuCategories.category(r.tab())).distinct().collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    /** The search: every typed word, in any order, against each feature's name, description,
     *  rows and tooltips, with partial words, plurals and synonyms, best first - see {@link MenuSearch}. The text is read
     *  once per search and kept, so a keystroke does not rebuild every tab. */
    private void computeResults() {
        if (!searchQuery.isBlank()) {
            MenuSearch.step(allLeaves(), Long.MAX_VALUE);
        }
        searchReading = false;
        listResults();
    }

    private void listResults() {
        searchDue = false;
        searchListedAt = System.nanoTime();
        Result selected = paletteSel > 0 && paletteSel < results.size() ? results.get(paletteSel) : null;
        results.clear();
        palFeatures = 0;
        if (searchQuery.isBlank()) {
            return;
        }
        for (MenuSearch.Hit h : MenuSearch.searchRead(searchQuery, allLeaves(), ModScreen::hiddenByStreamer)) {
            results.add(new Result(h.tab(), h.label(), h.feature(),
                    h.feature() ? where(h.tab()) : where(h.tab()) + " › " + h.tab().name));
            if (h.feature()) {
                palFeatures++; // MenuSearch lists every feature before the first setting
            }
        }
        paletteSel = Math.max(0, results.indexOf(selected));
    }

    /** Once a frame: the typed keys' hits, over the tabs read so far, until every tab is read. */
    private void stepSearch() {
        if (!searchDue && !searchReading) {
            return;
        }
        searchReading = !searchQuery.isBlank() && MenuSearch.step(allLeaves(), SEARCH_STEP_NANOS);
        if (searchDue || !searchReading || System.nanoTime() - searchListedAt > SEARCH_LIST_NANOS) {
            listResults();
        }
    }

    // The palette shows "Features", then "Settings inside features"; a header shows only with rows under it. Display
    // rows are derived from the counts, so nothing is built per frame (searchsplit-1202).
    private int palRowCount() {
        int ns = results.size() - palFeatures;
        return (palFeatures > 0 ? 1 + palFeatures : 0) + (ns > 0 ? 1 + ns : 0) + (palFeatures > 0 && ns > 0 ? 1 : 0);
    }

    /** The result on display row d, {@link #PAL_HEAD_FEATURES} or {@link #PAL_HEAD_SETTINGS} for a header. */
    private int palResultAt(int d) {
        if (palFeatures > 0) {
            if (d == 0) {
                return PAL_HEAD_FEATURES;
            }
            d--;
        }
        if (d < palFeatures) {
            return d;
        }
        d -= palFeatures;
        if (palFeatures > 0) {
            if (d == 0) {
                return PAL_GAP; // blank row between the two sections
            }
            d--;
        }
        return d == 0 ? PAL_HEAD_SETTINGS : palFeatures + d - 1;
    }

    private int palRowOf(int idx) {
        return (palFeatures > 0 ? 1 : 0) + idx + (idx >= palFeatures ? (palFeatures > 0 ? 2 : 1) : 0);
    }

    private static String where(BaseTab leaf) {
        BaseTab parent = MenuCategories.parent(leaf);
        BaseTab cat = MenuCategories.category(leaf);
        return parent != null && parent != cat ? cat.name + " › " + parent.name : cat.name;
    }

    /** Opens what a hit names: the feature's drawer, scrolled to the setting for a setting hit. */
    public void activate(Result r) {
        clearSearch();
        if (!r.feature()) {
            pendingFocusLabel = r.label().startsWith("a setting in ") ? null : r.label();
            if (pendingFocusLabel != null) {
                r.tab().revealSetting(pendingFocusLabel); // a row on a sub-page: open that page first
            }
        }
        navigateTo(r.tab());
        rebuild();
        scrollGridTo(r.tab());
    }

    private boolean paletteClick(double mx, double my, int button) {
        layoutPalette();
        int bottom = palRowsY + palRows * PAL_ROW;
        if (!inside(mx, my, palX, palY, palW, bottom - palY + 4)) {
            return false;
        }
        if (my < palRowsY) {
            return true;
        }
        int d = paletteScroll + (int) ((my - palRowsY) / PAL_ROW);
        int i = d < palRowCount() ? palResultAt(d) : PAL_HEAD_FEATURES;
        if (i < 0 || i >= results.size()) {
            return true; // a header or empty space
        }
        Result r = results.get(i);
        clickSound();
        if (r.feature() && FeatureCards.state(r.tab()) != null) {
            int sx = palX + palW - 8 - MenuStyle.SWITCH_W;
            if (mx >= sx - 3) {
                FeatureCards.toggle(r.tab(), () -> { });
                if (openFeature == r.tab()) {
                    rebuild();
                }
                return true;
            }
        }
        if (button == 0) {
            activate(r);
        }
        return true;
    }

    /** Testkit: when set, the bytes the render thread allocates inside each menu frame are added up (1594). */
    public static boolean allocProbe;
    public static long allocBytes;
    public static long allocFrames;

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        // The menu's String lines keep their visual order between frames (hud/HudTextCache: the same sequence vanilla
        // computes, without an ICU Bidi per string per frame - about 45% of the menu's allocation).
        com.killer560.hub.hud.HudTextCache.begin();
        try {
            extractCounted(g, mouseX, mouseY, partialTick);
        } finally {
            com.killer560.hub.hud.HudTextCache.end();
        }
    }

    private void extractCounted(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (!allocProbe || drawingClosed) {
            draw(g, mouseX, mouseY, partialTick);
            return;
        }
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory
                .getThreadMXBean();
        long before = mx.getCurrentThreadAllocatedBytes();
        try {
            draw(g, mouseX, mouseY, partialTick);
        } finally {
            allocBytes += mx.getCurrentThreadAllocatedBytes() - before;
            allocFrames++;
        }
    }

    private void draw(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        if (!drawingClosed) {
            MenuAnim.frame();
        }
        if (openedAt == Long.MIN_VALUE) {
            openedAt = MenuAnim.now();
        }
        if (openFeature != null && drawerMaster != null) {
            FeatureCards.setKnownState(openFeature, drawerMaster.isOn());
        }
        FeatureCards.frame();
        stepSearch();
        MenuStyle.use();
        // Opening: the whole menu fades in and grows from 96%; closing (drawn over the next screen) the reverse.
        boolean closed = closedAt != Long.MIN_VALUE;
        float fadeP = closed ? 1f - MenuAnim.progress(closedAt, MenuAnim.CLOSE_MS, false)
                : MenuAnim.progress(openedAt, MenuAnim.OPEN_MS, false);
        float growP = closed ? 1f - MenuAnim.progress(closedAt, MenuAnim.CLOSE_MS, true)
                : MenuAnim.progress(openedAt, MenuAnim.OPEN_MS, true);
        float prevFade = MenuAnim.pushFade(fadeP);
        boolean grown = growP < 1f;
        try {
            g.fill(0, 0, this.width, this.height, MenuStyle.BACKDROP);
            if (grown) {
                float sc = 0.96f + 0.04f * growP;
                float cx = panelX + panelW / 2f;
                float cy = panelY + panelH / 2f;
                g.pose().pushMatrix();
                g.pose().translate(cx, cy);
                g.pose().scale(sc, sc);
                g.pose().translate(-cx, -cy);
            }
            drawMenu(g, mouseX, mouseY, partialTick);
            drawNoWorldNotice(g);
        } finally {
            if (grown) {
                g.pose().popMatrix();
            }
            MenuAnim.popFade(prevFade);
        }
    }

    // ---- opened from the title screen
    private static volatile String noWorldNotice;
    private static volatile long noWorldUntil;

    /**
     * For something that needs a world (the HUD editors draw the live HUD over the game): with no world loaded - the menu
     * opened from the main menu's Mod Settings - it says so in the menu for three seconds and returns true (refused).
     */
    public static boolean refuseWithoutWorld(String what) {
        if (Minecraft.getInstance().level != null) {
            return false;
        }
        noWorldNotice = "Join a world to use " + what + ".";
        noWorldUntil = System.currentTimeMillis() + 3000;
        return true;
    }

    /** The notice {@link #refuseWithoutWorld} set, while it shows (testkit). */
    public static String noWorldNotice() {
        return System.currentTimeMillis() < noWorldUntil ? noWorldNotice : null;
    }

    private void drawNoWorldNotice(GuiGraphicsExtractor g) {
        String msg = noWorldNotice();
        if (msg == null) {
            return;
        }
        var font = this.font != null ? this.font : Minecraft.getInstance().font;
        int w = font.width(msg) + 20;
        int h = 18;
        int x = this.width / 2 - w / 2;
        int y = panelY + 34;
        com.killer560.hub.hud.GuiRects r = com.killer560.hub.hud.GuiRects.begin(g);
        MenuStyle.dropShadow(r, x, y, w, h, 3);
        MenuStyle.bevel(r, x, y, w, h, MenuStyle.TITLE_TOP, MenuStyle.TITLE_BOTTOM);
        r.outline(x - 1, y - 1, w + 2, h + 2, MenuStyle.OR);
        r.submit();
        g.text(font, msg, x + 10, y + 5, MenuStyle.TXT, MenuStyle.TEXT_SHADOW);
    }

    private void drawMenu(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        drawFrame(g);
        drawHeader(g, mouseX, mouseY);
        drawSidebar(g, mouseX, mouseY);
        // The drawer's (or page's) scroll eases toward where its rows are laid out; the pane draws them displaced.
        Object sc = paneTab();
        if (sc != scrollContext) {
            scrollContext = sc;
            scrollShown.snap(scrollOffset);
        } else {
            scrollShown.set(scrollOffset);
        }
        drawnScroll = Math.round(scrollShown.get());
        if (contentPane != null) {
            contentPane.drawDy = scrollOffset - drawnScroll;
            contentPane.drawDx = 0;
            contentPane.alpha = 1f;
            contentPane.clipRight = Integer.MAX_VALUE;
        }
        if (pageMode()) {
            closingPane = null;
            drawPageWell(g);
        } else {
            drawGrid(g, mouseX, mouseY);
            drawClosingDrawer(g, partialTick);
            if (openFeature != null) {
                // Opening slides the drawer in from the right as it fades in; switching feature fades its rows in.
                float slide = 1f - MenuAnim.progress(drawerOpenedAt, MenuAnim.DRAWER_MS, true);
                float drawerFade = MenuAnim.progress(drawerOpenedAt, MenuAnim.DRAWER_MS, false);
                float rows = 0.25f + 0.75f * MenuAnim.progress(drawerSwitchedAt, MenuAnim.CATEGORY_MS, false);
                int dx = Math.round(slide * DRAWER_SLIDE);
                float prev = MenuAnim.pushFade(drawerFade);
                boolean moved = dx != 0;
                if (moved) {
                    g.enableScissor(drawerX - 6, drawerY - 2, panelX + panelW - 4, drawerY + drawerH + 2);
                    g.pose().pushMatrix();
                    g.pose().translate(dx, 0);
                }
                try {
                    drawDrawer(g, mouseX, mouseY);
                } finally {
                    if (moved) {
                        g.pose().popMatrix();
                        g.disableScissor();
                    }
                    MenuAnim.popFade(prev);
                }
                if (contentPane != null) {
                    contentPane.drawDx = dx;
                    contentPane.alpha = drawerFade * rows;
                    contentPane.clipRight = panelX + panelW - 4;
                }
            }
        }
        boolean paletteUp = paletteOpen && !searchQuery.isBlank();
        super.extractRenderState(g, paletteUp ? -1 : mouseX, paletteUp ? -1 : mouseY, partialTick);
        drawContentDecor(g);
        if (paletteUp) {
            if (paletteShownAt == Long.MIN_VALUE) {
                paletteShownAt = MenuAnim.now();
            }
            float prev = MenuAnim.pushFade(MenuAnim.progress(paletteShownAt, MenuAnim.TOOLTIP_MS, false));
            try {
                drawPalette(g, mouseX, mouseY);
            } finally {
                MenuAnim.popFade(prev);
            }
        } else {
            paletteShownAt = Long.MIN_VALUE;
            drawSettingTooltip(g, mouseX, mouseY);
        }
    }

    /** How far (layout units) the drawer slides in from / out to the right. */
    private static final int DRAWER_SLIDE = 28;
    /** The drawer's scroll as drawn this frame (its scrollbar). */
    private int drawnScroll;

    /** The drawer that was just closed, sliding out and fading over the grid; its rows are drawn but never pressed. */
    private void drawClosingDrawer(GuiGraphicsExtractor g, float partialTick) {
        if (closingPane == null) {
            return;
        }
        float fade = 1f - MenuAnim.progress(closingAt, MenuAnim.DRAWER_MS, false);
        float slide = MenuAnim.progress(closingAt, MenuAnim.DRAWER_MS, true);
        if (fade <= 0f) {
            closingPane = null;
            return;
        }
        // Drawn with the drawer's own code: the closed drawer's geometry and parts are swapped in for the call.
        BaseTab openWas = openFeature;
        MasterSwitch masterWas = drawerMaster;
        SettingsButtonWidget advWas = advancedHeader;
        int xw = drawerX, yw = drawerY, ww = drawerW, hw = drawerH;
        int cyw = contentY, vw = visibleContentHeight, mw = maxScroll, sw = drawnScroll;
        openFeature = closingTab;
        drawerMaster = closingMaster;
        advancedHeader = closingAdvanced;
        drawerX = closingX; drawerY = closingY; drawerW = closingW; drawerH = closingH;
        contentY = closingContentY; visibleContentHeight = closingVisible; maxScroll = closingMax;
        drawnScroll = closingScroll;
        int dx = Math.round(slide * DRAWER_SLIDE);
        float prev = MenuAnim.pushFade(fade);
        g.enableScissor(drawerX - 6, drawerY - 2, panelX + panelW - 4, drawerY + drawerH + 2);
        g.pose().pushMatrix();
        g.pose().translate(dx, 0);
        try {
            drawDrawer(g, -1, -1);
            closingPane.drawDx = 0;
            closingPane.alpha = 1f;
            closingPane.clipRight = Integer.MAX_VALUE;
            closingPane.extractRenderState(g, -1, -1, partialTick);
        } finally {
            g.pose().popMatrix();
            g.disableScissor();
            MenuAnim.popFade(prev);
            openFeature = openWas;
            drawerMaster = masterWas;
            advancedHeader = advWas;
            drawerX = xw; drawerY = yw; drawerW = ww; drawerH = hw;
            contentY = cyw; visibleContentHeight = vw; maxScroll = mw; drawnScroll = sw;
        }
    }

    private void drawFrame(GuiGraphicsExtractor g) {
        GuiRects r = GuiRects.begin(g);
        // drop shadow (0 18px 50px #000c): a few widening dark rings below and around the panel
        for (int i = 6; i >= 1; i--) {
            int a = 0x18 + (6 - i) * 0x10;
            r.fill(panelX - i, panelY - i + 4, panelX + panelW + i, panelY + panelH + i + 4, MenuStyle.shadow(a / 2));
        }
        r.outline(panelX - 1, panelY - 1, panelW + 2, panelH + 2, MenuStyle.FRAME_RING);
        MenuStyle.panel(r, panelX, panelY, panelW, panelH);
        r.outline(panelX, panelY, panelW, panelH, MenuStyle.BLACK);
        r.fill(panelX + 1, panelY + 1, panelX + panelW - 1, panelY + 2, MenuStyle.HILITE_SOFT);
        r.submit();
    }

    private void drawHeader(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.dropShadow(r, headerX, headerY, headerW, headerH, 2);
        MenuStyle.bevel(r, headerX, headerY, headerW, headerH, MenuStyle.HEADER_TOP, MenuStyle.HEADER_BOTTOM);
        // search well
        boolean focus = searchField.isFocused();
        MenuStyle.well(r, searchX, searchY, searchW, searchH, MenuStyle.WELL_DEEP);
        if (focus || inside(mouseX, mouseY, searchX, searchY, searchW, searchH)) {
            r.outline(searchX - 1, searchY - 1, searchW + 2, searchH + 2, focus ? MenuStyle.OR2 : MenuStyle.KEY_CHIP_EDGE);
        }
        // Ctrl F chip
        boolean showHint = searchQuery.isEmpty();
        int kw = font.width("Ctrl F") + 6;
        int kx = searchX + searchW - kw - 3;
        if (showHint) {
            r.outline(kx, searchY + 3, kw, searchH - 6, MenuStyle.KEY_CHIP_EDGE);
            r.fill(kx + 1, searchY + 4, kx + kw - 1, searchY + searchH - 4, MenuStyle.KEY_CHIP_BG);
        }
        // icons
        // Discord's, GitHub's and YouTube's own colors, the features page icon in the menu's accent.
        int[] colours = {0xFF5865F2, 0xFF333333, MenuStyle.OR2, 0xFFFF0033};
        for (int i = 0; i < 4; i++) {
            int[] b = iconBounds(i);
            boolean hover = inside(mouseX, mouseY, b);
            roundIcon(r, b[0], b[1], b[2], hover ? MenuStyle.mix(colours[i], 0xFFFFFFFF, 0.18f) : colours[i], hover);
        }
        r.submit();
        // brand: gradient title, a third larger, then the version and variant, each where the window has room for it
        float scale = font.width("Killer560's Mod") * BRAND_SCALE <= searchX - headerX - 12 ? BRAND_SCALE : 1f;
        int brandY = headerY + (headerH - Math.round(8 * scale)) / 2;
        MenuStyle.gradientText(g, "Killer560's Mod", headerX + 8, brandY, scale, MenuStyle.BRAND_TOP, MenuStyle.BRAND_BOTTOM);
        int bw = Math.round(font.width("Killer560's Mod") * scale);
        String ver = headerVersion();
        if (headerX + 8 + bw + 8 + font.width(ver) <= searchX) {
            MenuStyle.text(g, ver, headerX + 8 + bw + 8, headerY + (headerH - 8) / 2 + 1, MenuStyle.DIM2);
        }
        MenuStyle.flat(g, "⌕", searchX + 4, searchY + 4, MenuStyle.DIM2);
        // The theme can change with the menu open (the ◐ icon), so the box takes its color and shadow every frame.
        searchField.setTextColor(MenuStyle.TXT);
        searchField.setTextShadow(MenuStyle.TEXT_SHADOW);
        if (showHint && !focus) {
            MenuStyle.flat(g, MenuStyle.ellipsize("Search features & settings", kx - 3 - searchField.getX()),
                    searchField.getX(), searchField.getY(), MenuStyle.DIM2);
        }
        if (showHint) {
            MenuStyle.flat(g, "Ctrl F", kx + 3, searchY + 4, MenuStyle.DIM2);
        }
        String[] glyphs = {"D", "G", "?", "▶"};
        for (int i = 0; i < 4; i++) {
            int[] b = iconBounds(i);
            g.text(font, glyphs[i], b[0] + (b[2] - font.width(glyphs[i])) / 2 + 1, b[1] + 3, 0xFFFFFFFF, true);
        }
    }

    private static void roundIcon(GuiRects r, int x, int y, int s, int colour, boolean hover) {
        r.fill(x + 3, y - 1 + 1, x + s - 3, y + s, MenuStyle.BLACK);
        r.fill(x + 1, y + 1, x + s - 1, y + s - 1, MenuStyle.BLACK);
        r.fill(x, y + 3, x + s, y + s - 3, MenuStyle.BLACK);
        r.fill(x + 3, y + 1, x + s - 3, y + s - 1, colour);
        r.fill(x + 2, y + 2, x + s - 2, y + s - 2, colour);
        r.fill(x + 1, y + 3, x + s - 1, y + s - 3, colour);
        r.fill(x + 3, y + 1, x + s - 3, y + 3, 0x40FFFFFF);
        r.fill(x + 3, y + s - 3, x + s - 3, y + s - 1, MenuStyle.shadow(0x50));
        if (hover) {
            MenuStyle.glow(r, x, y, s, s, colour, 0x40);
        }
    }

    private static final float BRAND_SCALE = 4f / 3f;

    private static String headerVersion;

    /** "1.1.0 · cheat" under the brand: fixed for the session, so built once rather than every frame. */
    private static String headerVersion() {
        if (UiHooks.hidesCheatUi.getAsBoolean()) {
            return modVersion(); // streamer mode: no build name on screen
        }
        if (headerVersion == null) {
            headerVersion = modVersion() + " · " + com.killer560.hub.autoupdate.BuildInfo.variant()
                    + (com.killer560.hub.BuildVariant.TESTING ? " · testing" : "");
        }
        return headerVersion;
    }

    private static String modVersion() {
        try {
            return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("killer560smod")
                    .map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?");
        } catch (RuntimeException e) {
            return "?";
        }
    }

    private void drawSidebar(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.dropShadow(r, sideX, sideY, sideW, sideH, 3);
        MenuStyle.sidePanel(r, sideX, sideY, sideW, sideH);
        for (int y : sideSeparators) {
            MenuStyle.separator(r, sideX + 6, sideX + sideW - 6, y);
        }
        // Hover shades ease in and out per row; the selection box glides from the old category to the new one.
        SideEntry selEntry = null;
        for (int i = 0; i < side.size(); i++) {
            SideEntry e = side.get(i);
            boolean sel = !e.sub() && (e.favourites() ? favouritesSelected : (!favouritesSelected && e.tab() == selectedTab));
            boolean hover = inside(mouseX, mouseY, e.x(), e.y(), e.w(), e.h());
            sideHover[i].set(hover && !sel ? 1f : 0f);
            sideSel[i].set(sel ? 1f : 0f);
            if (sel) {
                selEntry = e;
            }
            float hv = sideHover[i].get();
            if (hv > 0f) {
                r.fill(e.x(), e.y(), e.x() + e.w(), e.y() + e.h(), MenuStyle.alpha(MenuStyle.TXT, Math.round(0x14 * hv)));
            }
        }
        if (selEntry != null) {
            sideSelY.set(selEntry.y());
            int ex = selEntry.x();
            int ey = Math.round(sideSelY.get());
            int ew = selEntry.w();
            int eh = selEntry.h();
            MenuStyle.dropShadow(r, ex, ey, ew, eh, 2);
            MenuStyle.glow(r, ex, ey, ew, eh, MenuStyle.OR, 0x22);
            MenuStyle.hGradient(r, ex + 1, ey + 1, ex + ew - 1, ey + eh - 1, MenuStyle.SEL_TOP, MenuStyle.SEL_BOTTOM, 6);
            r.outline(ex, ey, ew, eh, MenuStyle.ACCENT_EDGE);
            r.fill(ex + 1, ey + 1, ex + ew - 1, ey + 2, MenuStyle.HILITE);
            r.fill(ex + 1, ey + 1, ex + 3, ey + eh - 1, MenuStyle.OR);
        }
        // The section the grid is scrolled to: a short orange bar beside its row, the row's text lit.
        // A cheat section gets the red theme instead:
        // a faint red band behind the row, a wider bright red bar and bright red text, while
        // the other cheat rows are drawn a dimmer red.
        SideEntry cur = currentSection();
        if (cur != null) {
            int[] bar = sectionBar(cur);
            if (cheatSection(cur)) {
                r.fill(cur.x(), cur.y() + 1, cur.x() + cur.w(), cur.y() + cur.h() - 1, MenuStyle.RED_BAND);
                r.fill(bar[0], bar[1], bar[0] + bar[2], bar[1] + bar[3], MenuStyle.RED_TITLE);
            } else {
                r.fill(bar[0], bar[1], bar[0] + bar[2], bar[1] + bar[3], MenuStyle.OR);
            }
        }
        for (SideEntry e : side) {
            if (e.sub()) {
                r.fill(e.x() - 3, e.y(), e.x() - 3 + 1, e.y() + e.h(), MenuStyle.alpha(MenuStyle.DIM2, 0x60));
            }
        }
        r.submit();
        for (int i = 0; i < side.size(); i++) {
            SideEntry e = side.get(i);
            float hv = sideHover[i].get();
            float sl = sideSel[i].get();
            if (e.sub()) {
                int ty = e.y() + (e.h() - 8) / 2;
                boolean red = e.jump().kind == ItemKind.HEADER && e.jump().red;
                int base = red ? MenuStyle.mix(MenuStyle.RED, MenuStyle.DIM, 0.35f) : MenuStyle.DIM;
                int lit = red ? MenuStyle.RED_TITLE : MenuStyle.OR2;
                int tc = e == cur ? lit : MenuStyle.ease(base, MenuStyle.TXT_SOFT, hv);
                MenuStyle.text(g, MenuStyle.ellipsize(e.label(), e.w() - 6), e.x() + 3, ty, tc);
                continue;
            }
            int ty = e.y() + (e.h() - 8) / 2;
            int tc = MenuStyle.ease(MenuStyle.ease(MenuStyle.DIM, MenuStyle.TXT_SOFT, hv), MenuStyle.OR, sl);
            MenuStyle.text(g, e.icon(), e.x() + 7, ty, MenuStyle.ease(MenuStyle.DIM2, MenuStyle.OR, sl));
            String count = sideCount(e);
            int cw = font.width(count);
            String label = MenuStyle.ellipsize(e.label(), e.w() - 26 - cw - 4);
            MenuStyle.text(g, label, e.x() + 20, ty, tc);
            if (!count.isEmpty()) {
                MenuStyle.flat(g, count, e.x() + e.w() - 5 - cw, ty, MenuStyle.ease(MenuStyle.DIM2, MenuStyle.OR2, sl));
            }
        }
    }

    /** The small number beside a sidebar row: only Favorites has one (how many are starred). The categories' on/total
     *  counts were taken out ("HUD 7/12" became "HUD"). */
    private static String sideCount(SideEntry e) {
        int n = e.favourites() ? MenuConfig.getInstance().getFavourites().size() : 0;
        return n == 0 ? "" : String.valueOf(n);
    }

    /** Every sidebar row's text exactly as drawn (label, then its number if it has one). Read by the testkit. */
    public List<String> sideTexts() {
        return side.stream().map(e -> {
            String count = sideCount(e);
            return count.isEmpty() ? e.label() : e.label() + " " + count;
        }).toList();
    }

    private void drawPageWell(GuiGraphicsExtractor g) {
        GuiRects r = GuiRects.begin(g);
        MenuStyle.pageWell(r, gridX, gridY, gridW, gridH);
        MenuStyle.scrollbar(r, gridX + gridW - 7, gridY + 5, gridH - 10, drawnScroll, maxScroll, visibleContentHeight);
        r.submit();
    }

    private void drawGrid(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (laidCompact == DescriptionConfig.getInstance().menuShown()) {
            layoutGrid();
        }
        GuiRects r = GuiRects.begin(g);
        MenuStyle.pageWell(r, gridX, gridY, gridW, gridH);
        r.submit();
        int clipTop = gridY + 2;
        int clipBottom = gridY + gridH - 2;
        boolean paletteUp = paletteOpen && !searchQuery.isBlank();
        boolean overGrid = !paletteUp && inside(mouseX, mouseY, gridX, clipTop, gridW, clipBottom - clipTop)
                && !(openFeature != null && drawerOverlay);
        // The grid's scroll eases toward gridScroll (where clicks land); a new page slides up and fades in.
        gridScrollShown.set(gridScroll);
        int shown = Math.round(gridScrollShown.get());
        float pageFade = MenuAnim.progress(gridContextAt, MenuAnim.CATEGORY_MS, false);
        int pageDy = Math.round((1f - MenuAnim.progress(gridContextAt, MenuAnim.CATEGORY_MS, true)) * PAGE_SLIDE);
        boolean smooth = MenuAnim.mode() == MenuAnim.Mode.SMOOTH;
        float prevFade = MenuAnim.pushFade(pageFade);
        g.enableScissor(gridX + 1, clipTop, gridX + gridW - 1, clipBottom);
        try {
            for (Item it : items) {
                int y = it.y - shown + pageDy;
                // Hover and clicks are judged on the final layout (where a press lands), never on a card in flight.
                int hitY = it.y - gridScroll;
                if (it.kind == ItemKind.CARD) {
                    CardAnim a = cardAnim(it.tab);
                    int ay = Math.round(a.y.get()) - shown + pageDy;
                    if (Math.min(ay, y) + it.h + 8 < clipTop || Math.max(ay, y) - 8 > clipBottom) {
                        continue;
                    }
                    boolean hover = overGrid && inside(mouseX, mouseY, it.x, hitY, it.w, it.h);
                    int[] sw = cardSwitch(it);
                    boolean swHover = hover && inside(mouseX, mouseY, sw[0] - 3, sw[1] - gridScroll - 3, sw[2] + 6, sw[3] + 6);
                    int[] st = cardStar(it);
                    boolean starHover = hover && inside(mouseX, mouseY, st[0] - 2, st[1] - gridScroll - 2, st[2] + 4, st[3] + 4);
                    drawCard(g, it, a, Math.round(a.x.get()), ay, Math.round(a.w.get()), hover, swHover, starHover, smooth);
                    continue;
                }
                if (y + it.h + 8 < clipTop || y - 8 > clipBottom) {
                    continue;
                }
                switch (it.kind) {
                    case HEADER -> {
                        GuiRects hr = GuiRects.begin(g);
                        MenuStyle.sectionBand(hr, it.x, y, it.w, it.h, it.red);
                        hr.submit();
                        MenuStyle.text(g, it.text.toUpperCase(Locale.ROOT), it.x + 6, y + 4,
                                it.red ? MenuStyle.RED : MenuStyle.OR2);
                    }
                    case BLOCK -> it.block.render(g, it.x, y, it.w, overGrid && y == hitY ? mouseX : -1,
                            overGrid && y == hitY ? mouseY : -1);
                    default -> {
                    }
                }
            }
        } finally {
            g.disableScissor();
            MenuAnim.popFade(prevFade);
        }
        if (!drawerOverlay || openFeature == null) {
            GuiRects sb = GuiRects.begin(g);
            MenuStyle.scrollbar(sb, gridX + gridW - 7, gridY + 5, gridH - 10, shown, gridMax, gridH - 2 * GRID_PAD);
            sb.submit();
        }
    }

    /** How far (layout units) a new page of cards rises as it fades in. */
    private static final int PAGE_SLIDE = 10;

    /**
     * One card at its drawn place ({@code x}, {@code y}, {@code w}: where its glide has got to). Hover, the switch's
     * knob, the selected glow, the switched-off veil and a press all ease ({@link CardAnim}); a hovered card lifts a unit
     * under Smooth. Settled, it draws exactly the pixels it always did.
     */
    private void drawCard(GuiGraphicsExtractor g, Item it, CardAnim a, int x, int y, int w, boolean hoverNow,
                          boolean swHover, boolean starHover, boolean smooth) {
        BaseTab tab = it.tab;
        Boolean state = FeatureCards.drawnState(tab);
        boolean selected = openFeature == tab;
        boolean fav = MenuConfig.getInstance().isFavourite(id(tab));
        int h = it.h;
        a.hover.set(hoverNow ? 1f : 0f);
        a.lift.set(hoverNow && smooth ? 1f : 0f);
        a.sel.set(selected ? 1f : 0f);
        float on = state == null || state ? 1f : 0f;
        a.knob.set(on);
        a.on.set(on);
        float hv = a.hover.get();
        float sl = a.sel.get();
        float pr = a.press.get();
        float lift = a.lift.get();
        boolean hover = hv >= 0.5f;
        boolean lifted = lift > 0f;
        if (lifted) {
            g.pose().pushMatrix();
            g.pose().translate(0f, -lift);
        }
        try {
            GuiRects r = GuiRects.begin(g);
            MenuStyle.dropShadow(r, x, y, w, h, 3);
            int glow = Math.round(0x50 * Math.max(sl, pr));
            if (glow > 0) {
                MenuStyle.glow(r, x, y, w, h, MenuStyle.OR, glow);
            }
            MenuStyle.bevel(r, x, y, w, h, MenuStyle.ease(MenuStyle.CARD_TOP, MenuStyle.CARD_HOVER_TOP, hv),
                    MenuStyle.ease(MenuStyle.CARD_BOTTOM, MenuStyle.CARD_HOVER_BOTTOM, hv));
            float edge = Math.max(hv, sl);
            if (edge > 0f) {
                // hover's dim accent ring, the selected card's full accent ring, faded in from nothing
                int ring = MenuStyle.ease(MenuStyle.ACCENT_EDGE, MenuStyle.OR, sl);
                r.outline(x - 1, y - 1, w + 2, h + 2, edge >= 1f ? ring
                        : MenuStyle.alpha(ring, Math.round(((ring >>> 24) & 0xFF) * edge)));
            }
            if (state != null) {
                MenuStyle.toggle(r, x + w - 7 - MenuStyle.SWITCH_W, y + 7, a.knob.get(), a.on.get(), swHover ? 1f : 0f);
            }
            r.submit();
            FeatureCards.CardText text = FeatureCards.cardText(tab, w, h, state != null);
            int ty = y + 6;
            int nameColour = tab.isCheatOnly() ? MenuStyle.RED_TITLE : MenuStyle.ease(MenuStyle.TXT, MenuStyle.TXT_HOVER, hv);
            for (String line : text.name()) {
                MenuStyle.text(g, line, x + 7, ty, nameColour);
                ty += 10;
            }
            ty += 2;
            for (String line : text.desc()) {
                MenuStyle.flat(g, line, x + 7, ty, MenuStyle.DIM);
                ty += 10;
            }
            int stx = h < CARD_H ? x + w - 25 : x + 5;
            int sty = y + h - 13;
            if (fav || hover) {
                g.text(font, fav ? "★" : "☆", stx + 1, sty + 1, fav ? (starHover ? MenuStyle.OR_LIGHT : MenuStyle.OR)
                        : (starHover ? MenuStyle.OR : MenuStyle.DIM2), MenuStyle.TEXT_SHADOW);
            }
            g.text(font, "⚙", x + w - 13, y + h - 12, MenuStyle.ease(MenuStyle.GEAR, MenuStyle.OR2, Math.max(hv, sl)), false);
            // the switched-off veil fades with the switch (and lifts while the card is open)
            float veil = (1f - a.on.get()) * (1f - sl);
            if (veil > 0f) {
                int c = MenuStyle.ease(MenuStyle.OFF_VEIL, MenuStyle.OFF_VEIL_HOVER, hv);
                GuiRects o = GuiRects.begin(g);
                o.fill(x, y, x + w, y + h, veil >= 1f ? c : MenuStyle.alpha(c, Math.round(((c >>> 24) & 0xFF) * veil)));
                o.submit();
            }
        } finally {
            if (lifted) {
                g.pose().popMatrix();
            }
        }
    }

    private void drawDrawer(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        GuiRects r = GuiRects.begin(g);
        // -4px 0 12px #000a shadow on the grid side
        for (int i = 1; i <= 4; i++) {
            r.fill(drawerX - i, drawerY + 1, drawerX - i + 1, drawerY + drawerH - 1, MenuStyle.shadow(0x70 - i * 0x14));
        }
        MenuStyle.drawerPanel(r, drawerX, drawerY, drawerW, drawerH);
        // title bar
        r.gradient(drawerX + 1, drawerY + 1, drawerX + drawerW - 1, drawerY + 25, MenuStyle.TITLE_TOP, MenuStyle.TITLE_BOTTOM);
        r.fill(drawerX + 1, drawerY + 1, drawerX + drawerW - 1, drawerY + 2, MenuStyle.HILITE);
        MenuStyle.separator(r, drawerX + 1, drawerX + drawerW - 1, drawerY + 25);
        if (drawerMaster != null) {
            int[] s = drawerSwitchBounds();
            float on = drawerMaster.isOn() ? 1f : 0f;
            drawerKnob.set(on);
            drawerOn.set(on);
            MenuStyle.toggle(r, s[0], s[1], drawerKnob.get(), drawerOn.get(),
                    inside(mouseX, mouseY, s, 2) ? 1f : 0f);
        }
        boolean adv = advancedLabel(openFeature);
        boolean advOpen = advancedHeader != null && advancedHeader.parts().on();
        if (adv) {
            for (int i = 0; i < 2; i++) {
                int[] b = stripBounds(i);
                boolean active = (i == 1) == advOpen;
                if (active) {
                    r.fill(b[0] + 4, b[1] + b[3] - 2, b[0] + b[2] - 4, b[1] + b[3], MenuStyle.OR);
                    r.fill(b[0] + 3, b[1] + b[3] - 3, b[0] + b[2] - 3, b[1] + b[3] - 2, MenuStyle.alpha(MenuStyle.OR, 0x40));
                }
            }
            MenuStyle.separator(r, drawerX + 1, drawerX + drawerW - 1, drawerY + 26 + 16);
        }
        MenuStyle.scrollbar(r, drawerX + drawerW - 8, contentY, visibleContentHeight, drawnScroll, maxScroll,
                visibleContentHeight);
        r.submit();
        int[] c = drawerCloseBounds();
        boolean closeHover = inside(mouseX, mouseY, c, 2);
        int[] st = drawerStarBounds();
        int[] rs = drawerResetBounds();
        int titleMax = (rs != null ? rs[0] : st[0]) - drawerX - 14;
        String title = MenuStyle.ellipsize(openFeature.name, titleMax);
        int titleColour = openFeature.isCheatOnly() ? MenuStyle.RED_TITLE : MenuStyle.OR;
        MenuStyle.text(g, MenuStyle.bold(title), drawerX + 9,
                drawerY + 9, titleColour);
        boolean fav = MenuConfig.getInstance().isFavourite(id(openFeature));
        boolean starHover = inside(mouseX, mouseY, st);
        g.text(font, fav ? "★" : "☆", st[0] + 2, st[1] + 3, fav || starHover ? MenuStyle.OR : MenuStyle.DIM2, MenuStyle.TEXT_SHADOW);
        if (rs != null) {
            boolean armed = resetArmed();
            String word = armed ? "Sure?" : "Reset";
            g.text(font, word, rs[0] + (rs[2] - font.width(word)) / 2, rs[1] + 3,
                    armed ? MenuStyle.RED_TITLE : inside(mouseX, mouseY, rs) ? MenuStyle.OR : MenuStyle.DIM, MenuStyle.TEXT_SHADOW);
        }
        g.text(font, "✕", c[0] + 2, c[1] + 2, closeHover ? MenuStyle.OR : MenuStyle.DIM, MenuStyle.TEXT_SHADOW);
        if (adv) {
            String[] names = {"Basic", "Advanced"};
            for (int i = 0; i < 2; i++) {
                int[] b = stripBounds(i);
                boolean active = (i == 1) == advOpen;
                boolean hov = inside(mouseX, mouseY, b);
                int col = active ? MenuStyle.OR : (hov ? MenuStyle.TXT_SOFT : MenuStyle.DIM);
                MenuStyle.text(g, names[i], b[0] + (b[2] - font.width(names[i])) / 2, b[1] + 3, col);
            }
        }
    }

    /** Streamer mode hides every cheat-only tab from the menu: sections, Favorites and search. */
    private static boolean hiddenByStreamer(BaseTab tab) {
        return tab.isCheatOnly() && UiHooks.hidesCheatUi.getAsBoolean();
    }

    /** The search flash around the setting a search result jumped to. */
    private void drawContentDecor(GuiGraphicsExtractor g) {
        if (contentPane == null) {
            return;
        }
        if (flashWidget != null && System.currentTimeMillis() < flashUntil
                && contentPane.children().contains(flashWidget)) {
            GuiRects r = GuiRects.begin(g);
            int a = (int) ((com.killer560.hub.util.HighlightPulse.fill(0xFFFFFFFF) >>> 24) * Math.min(1.0, (flashUntil - System.currentTimeMillis()) / 600.0));
            g.enableScissor(contentPane.getX(), contentPane.getY(), contentPane.getX() + contentPane.getWidth(),
                    contentPane.getY() + contentPane.getHeight());
            int fy = flashWidget.getY() + contentPane.drawDy;
            MenuStyle.glow(r, flashWidget.getX(), fy, flashWidget.getWidth(), flashWidget.getHeight(),
                    MenuStyle.OR, a);
            r.outline(flashWidget.getX() - 1, fy - 1, flashWidget.getWidth() + 2,
                    flashWidget.getHeight() + 2, MenuStyle.alpha(MenuStyle.OR, a + 0x40));
            r.submit();
            g.disableScissor();
        }
    }

    /** Places the search palette (its rows are {@link #PAL_ROW} tall from {@code palRowsY}); drawn and hit-tested there. */
    public void layoutPalette() {
        palW = Math.min(panelW - 60, 440);
        palX = panelX + (panelW - palW) / 2;
        palY = headerY + headerH + 3;
        int maxRows = Math.max(3, (panelY + panelH - 20 - (palY + 20)) / PAL_ROW);
        palRows = Math.min(maxRows, Math.max(1, palRowCount()));
        palRowsY = palY + 18;
    }

    private int lastPalMouseX = Integer.MIN_VALUE, lastPalMouseY = Integer.MIN_VALUE;

    private void drawPalette(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        layoutPalette();
        // the mouse picks a row only when it moves, so it does not undo the arrow keys every frame
        boolean mouseMoved = mouseX != lastPalMouseX || mouseY != lastPalMouseY;
        lastPalMouseX = mouseX;
        lastPalMouseY = mouseY;
        int palH = palRowsY - palY + palRows * PAL_ROW + 4;
        GuiRects r = GuiRects.begin(g);
        r.fill(panelX, panelY, panelX + panelW, panelY + panelH, MenuStyle.shadow(0x60));
        for (int i = 8; i >= 1; i--) {
            r.fill(palX - i, palY - i + 6, palX + palW + i, palY + palH + i + 6, MenuStyle.shadow(0x14));
        }
        MenuStyle.glow(r, palX, palY, palW, palH, MenuStyle.OR, 0x40);
        r.outline(palX - 1, palY - 1, palW + 2, palH + 2, MenuStyle.OR);
        MenuStyle.bevel(r, palX, palY, palW, palH, MenuStyle.DRAWER_TOP, MenuStyle.DRAWER_BOTTOM);
        r.fill(palX + 1, palY + 1, palX + palW - 1, palY + 16, MenuStyle.WELL_DEEP);
        r.fill(palX + 1, palY + 16, palX + palW - 1, palY + 17, MenuStyle.BLACK);
        int shown = Math.min(palRows, palRowCount() - paletteScroll);
        for (int i = 0; i < shown; i++) {
            int idx = palResultAt(paletteScroll + i);
            int ry = palRowsY + i * PAL_ROW;
            if (idx == PAL_GAP) {
                continue;
            }
            if (idx < 0) {
                r.fill(palX + 1, ry, palX + palW - 1, ry + PAL_ROW, MenuStyle.WELL_DEEP);
                r.fill(palX + 1, ry + PAL_ROW - 1, palX + palW - 1, ry + PAL_ROW, MenuStyle.BLACK);
                if (idx == PAL_HEAD_SETTINGS && paletteScroll + i > 0) {
                    r.fill(palX + 1, ry, palX + palW - 1, ry + 2, MenuStyle.OR);
                }
                continue;
            }
            boolean hover = inside(mouseX, mouseY, palX, ry, palW, PAL_ROW);
            if (hover && mouseMoved) {
                paletteSel = idx;
            }
            if (idx == paletteSel) {
                MenuStyle.hGradient(r, palX + 1, ry, palX + palW - 1, ry + PAL_ROW, MenuStyle.SEL_TOP, MenuStyle.SEL_BOTTOM, 8);
                r.fill(palX + 1, ry, palX + 3, ry + PAL_ROW, MenuStyle.OR);
            }
            Result res = results.get(idx);
            Boolean st = res.feature() ? FeatureCards.drawnState(res.tab()) : null;
            if (st != null) {
                int sx = palX + palW - 8 - MenuStyle.SWITCH_W;
                MenuStyle.toggle(r, sx, ry + 3, st, hover && mouseX >= sx - 3);
            }
        }
        MenuStyle.scrollbar(r, palX + palW - 5, palRowsY, palRows * PAL_ROW, paletteScroll,
                Math.max(0, palRowCount() - palRows), palRows);
        r.submit();
        String head = results.isEmpty() ? searchReading ? "Searching..." : "No features or settings match \"" + searchQuery + "\""
                : results.size() + " result" + (results.size() == 1 ? "" : "s") + " for \"" + searchQuery + "\"";
        MenuStyle.text(g, MenuStyle.ellipsize(head, palW - 120), palX + 8, palY + 5, MenuStyle.DIM);
        MenuStyle.flat(g, "↑↓  Enter opens", palX + palW - 8 - font.width("↑↓  Enter opens"), palY + 5, MenuStyle.DIM2);
        for (int i = 0; i < shown; i++) {
            int idx = palResultAt(paletteScroll + i);
            int ry = palRowsY + i * PAL_ROW;
            if (idx == PAL_GAP) {
                continue;
            }
            if (idx < 0) {
                boolean feat = idx == PAL_HEAD_FEATURES;
                String hn = feat ? "Features" : "Settings inside features";
                String cnt = String.valueOf(feat ? palFeatures : results.size() - palFeatures);
                MenuStyle.text(g, hn, palX + 8, ry + 4, feat ? MenuStyle.OR2 : MenuStyle.DIM);
                MenuStyle.flat(g, cnt, palX + palW - 12 - font.width(cnt), ry + 4, MenuStyle.DIM2);
                continue;
            }
            Result res = results.get(idx);
            boolean sel = idx == paletteSel;
            int ind = res.feature() ? 0 : 12; // settings sit indented under their header, dimmer, with no switch
            int right = palX + palW - 8 - (res.feature() && FeatureCards.drawnState(res.tab()) != null ? MenuStyle.SWITCH_W + 8 : 0);
            String where = res.where();
            int whereW = Math.min(font.width(where), palW / 3);
            where = MenuStyle.ellipsize(where, whereW);
            MenuStyle.flat(g, where, right - font.width(where), ry + 4, MenuStyle.DIM2);
            MenuStyle.text(g, res.feature() ? "★" : "⚙", palX + 8 + ind, ry + 4, res.feature() ? MenuStyle.OR2 : MenuStyle.DIM2);
            int nameColour = res.tab().isCheatOnly() && res.feature() ? MenuStyle.RED_TITLE
                    : (sel ? MenuStyle.OR : res.feature() ? MenuStyle.TXT : MenuStyle.DIM);
            String label = MenuStyle.ellipsize(res.label(), right - font.width(where) - 10 - (palX + 22 + ind));
            MenuStyle.text(g, label, palX + 22 + ind, ry + 4, nameColour);
        }
    }

    private Object tooltipKey = null;
    private long tooltipHoverSinceMs = 0L;

    /** Hover description box for the setting under the mouse (see {@link SettingTooltips}), or a card's full
     *  description, after a short delay. */
    private void drawSettingTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        String text = hoverTextAt(mouseX, mouseY);
        Object key = hoverKey;
        long now = System.currentTimeMillis();
        if (key != tooltipKey) {
            tooltipKey = key;
            tooltipHoverSinceMs = now;
            tooltipShownAt = Long.MIN_VALUE;
        }
        if (key == null || now - tooltipHoverSinceMs < 350L || text == null || text.isBlank()) {
            return;
        }
        // After its delay the box fades in and rises a few units into place.
        if (tooltipShownAt == Long.MIN_VALUE) {
            tooltipShownAt = MenuAnim.now();
        }
        float prevFade = MenuAnim.pushFade(MenuAnim.progress(tooltipShownAt, MenuAnim.TOOLTIP_MS, false));
        try {
            drawTooltipBox(graphics, mouseX, mouseY, text,
                    Math.round((1f - MenuAnim.progress(tooltipShownAt, MenuAnim.TOOLTIP_MS, true)) * 3f));
        } finally {
            MenuAnim.popFade(prevFade);
        }
    }

    private static final String[] DRAWER_HEADER_TIPS = {
            "Close this feature's settings and go back to the cards.",
            "Star this feature to pin it in Favorites; click again to unstar it.",
            "Puts every setting of this feature back to its default. Click once to arm it, then again to reset."};

    /** What {@link #hoverTextAt} is over: compared by identity to restart the hover delay. */
    private Object hoverKey;

    /** The text the menu's hover box shows at the mouse once its delay passes, or null. Public for the testkit's
     *  hover case, which hovers every control this way. */
    public String hoverTextAt(int mouseX, int mouseY) {
        hoverKey = null;
        if (openFeature != null && inside(mouseX, mouseY, drawerX, drawerY, drawerW, 26)) {
            if (drawerMaster != null && inside(mouseX, mouseY, drawerSwitchBounds(), 2)) {
                List<SettingsButtonWidget> parts = drawerMaster.parts();
                String tip = parts.size() == 1 ? SettingTooltips.describe(MenuCategories.legacyCategory(openFeature),
                        parts.get(0), parts.get(0).getMessage().getString()) : null;
                hoverKey = drawerMaster;
                return tip != null ? tip : "Turns " + openFeature.name + " on or off: every part of it at once.";
            }
            int[] rs = drawerResetBounds();
            int i = inside(mouseX, mouseY, drawerCloseBounds(), 2) ? 0 : inside(mouseX, mouseY, drawerStarBounds()) ? 1
                    : rs != null && inside(mouseX, mouseY, rs) ? 2 : -1;
            hoverKey = i < 0 ? null : DRAWER_HEADER_TIPS[i];
            return i < 0 ? null : DRAWER_HEADER_TIPS[i];
        }
        AbstractWidget hovered = contentPane == null ? null : contentPane.hoveredChild(mouseX, mouseY);
        String text = null;
        Object key = hovered;
        if (hovered != null) {
            try {
                text = SettingTooltips.describe(tooltipCategory(hovered), hovered, hovered.getMessage().getString());
            } catch (RuntimeException e) {
                text = null;
            }
        } else if (insideIcon(mouseX, mouseY, 3)) {
            key = "youtube";
            text = "Killer560's YouTube channel.";
        } else if (!pageMode() && inside(mouseX, mouseY, gridX, gridY, gridW, gridH)
                && !(openFeature != null && drawerOverlay)) {
            String homeLabel = homeButtonAt(mouseX, mouseY);
            if (homeLabel != null) {
                key = homeLabel; // a literal label, so the same object every frame (the hover delay compares by identity)
                text = SettingTooltips.describeScoped(null, "home button", homeLabel);
            }
            for (Item it : homeLabel != null ? List.<Item>of() : items) {
                if ((it.kind == ItemKind.CARD || (it.kind == ItemKind.HEADER && it.tab != null))
                        && inside(mouseX, mouseY + gridScroll, it.x, it.y, it.w, it.h)) {
                    key = it.tab;
                    text = cardHoverText(it);
                    break;
                }
            }
        }
        hoverKey = key;
        return text;
    }

    private String tooltipLinesFor;
    private net.minecraft.client.gui.Font tooltipLinesFont;
    private int tooltipLinesFontVersion;
    private List<net.minecraft.util.FormattedCharSequence> tooltipLines;

    private Object cardHoverFor;
    private ItemKind cardHoverKind;
    private Boolean cardHoverState;
    private boolean cardHoverShowMenu;
    private String cardHoverText;

    /** A hovered card's (or category header's) tooltip text. {@link FeatureCards#longDescription} builds the tab's whole
     *  widget list to read its master toggle, so it is computed when the hovered card, its switch or Show In Menu
     *  changes - not on every frame the mouse rests there. */
    private String cardHoverText(Item it) {
        String blocked = it.kind == ItemKind.CARD ? FeatureCards.blocked(it.tab) : null;
        if (blocked != null) {
            return blocked;
        }
        Boolean state = it.kind == ItemKind.CARD ? FeatureCards.state(it.tab) : null;
        boolean show = DescriptionConfig.getInstance().menuShown();
        if (cardHoverFor == it.tab && cardHoverKind == it.kind && java.util.Objects.equals(cardHoverState, state) && cardHoverShowMenu == show) {
            return cardHoverText;
        }
        String text = cardTooltip(it.tab);
        if (text == null && it.kind == ItemKind.CARD) {
            // The card carries a short line; the longer text is the hover. With the line hidden, hover
            // shows it too, so a card is never left with nothing to say what it does.
            text = FeatureCards.longDescription(it.tab);
            if (text == null && !show) {
                text = FeatureCards.description(it.tab);
            }
        }
        cardHoverFor = it.tab;
        cardHoverKind = it.kind;
        cardHoverState = state;
        cardHoverShowMenu = show;
        cardHoverText = text;
        return text;
    }

    private void drawTooltipBox(GuiGraphicsExtractor graphics, int mouseX, int mouseY, String text, int rise) {
        int maxW = 220;
        int fontVersion = UiHooks.fontVersion.getAsInt();
        if (!text.equals(tooltipLinesFor) || tooltipLinesFont != this.font || tooltipLinesFontVersion != fontVersion) {
            tooltipLines = this.font.split(Component.literal(text), maxW); // once per text, not every frame
            tooltipLinesFor = text;
            tooltipLinesFont = this.font;
            tooltipLinesFontVersion = fontVersion;
        }
        List<net.minecraft.util.FormattedCharSequence> lines = tooltipLines;
        int w = 0;
        for (var line : lines) {
            w = Math.max(w, this.font.width(line));
        }
        int h = lines.size() * 10 - 2;
        int x = mouseX + 12;
        int y = mouseY + 12;
        if (x + w + 8 > this.width) {
            x = Math.max(4, mouseX - w - 16);
        }
        if (y + h + 8 > this.height) {
            y = Math.max(4, mouseY - h - 16);
        }
        y += rise;
        GuiRects r = GuiRects.begin(graphics);
        MenuStyle.dropShadow(r, x - 4, y - 4, w + 8, h + 8, 3);
        r.outline(x - 5, y - 5, w + 10, h + 10, MenuStyle.OR2);
        MenuStyle.bevel(r, x - 4, y - 4, w + 8, h + 8, MenuStyle.TOOLTIP_TOP, MenuStyle.TOOLTIP_BOTTOM);
        r.submit();
        int ly = y;
        for (var line : lines) {
            graphics.text(this.font, line, x, ly, MenuStyle.TXT, MenuStyle.TEXT_SHADOW);
            ly += 10;
        }
    }

    @Override
    public void removed() {
        ThemedSliderButton.endLiveDrag();
        super.removed();
    }

    @Override
    public void onClose() {
        if (openFeature != null) {
            FeatureCards.refresh(openFeature);
        }
        // The menu is gone at once (whatever comes next takes input now); its fade out is drawn over it (MenuCloseFade).
        if (MenuAnim.mode() != MenuAnim.Mode.OFF) {
            closedAt = MenuAnim.changeTime();
            MenuCloseFade.start(this);
        }
        McCompat.setScreen(this.minecraft, parent);
    }

    /** Draws this closed menu fading out, over whatever is on screen now. False once the fade has finished. */
    boolean drawClosing(GuiGraphicsExtractor g, float partialTick) {
        if (closedAt == Long.MIN_VALUE || MenuAnim.progress(closedAt, MenuAnim.CLOSE_MS, false) >= 1f) {
            return false;
        }
        drawingClosed = true;
        try {
            extractRenderState(g, -1, -1, partialTick);
        } finally {
            drawingClosed = false;
        }
        return true;
    }

    @Override
    public void added() {
        super.added();
        // Reopened (the same object back from a color picker, or a new menu): no old fade out left over it.
        closedAt = Long.MIN_VALUE;
        MenuCloseFade.stop();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Rebuilds the open content - for state that changes outside the menu while it is open (a profile zip dropped
     *  into the import folder, a profile applied). Client thread only. */
    public void refresh() {
        for (BaseTab leaf : allLeaves()) {
            FeatureCards.refresh(leaf);
        }
        rebuild();
    }

    /** Lays the menu out again when it shows {@code tab} and no text box in it is being typed in. */
    public void rebuildIfShown(BaseTab tab) {
        if ((pageMode() ? selected() : openFeature) == tab) {
            CommitEditBox.rebuildWhenIdle(this::rebuild);
        }
    }

    /**
     * What hovering a card, or a group's title in the grid, shows: the description the tab's NAME had as an accordion
     * header row before the Option A menu (looked up under its old category), or null when it had none - the card's
     * own line then shows instead, in full, when the card cuts it short. Read by the testkit's tooltip cases.
     */
    public static String cardTooltip(BaseTab tab) {
        String header = SettingTooltips.describeScoped(null, MenuCategories.legacyCategory(tab), tab.name);
        return header == null || header.isBlank() ? null : header;
    }

    /**
     * The category name a row's tooltip is looked up under: the OLD category of the tab that built it
     * ({@link MenuCategories#legacyCategory}), so the category-scoped keys ("dungeon/mode") still answer after the
     * regroup. Read by the testkit's tooltip cases too, so they judge exactly what the menu shows.
     */
    public static String tooltipCategory(AbstractWidget w) {
        String scope = SettingTooltips.scopeOf(w);
        if (scope != null) {
            for (BaseTab leaf : allLeaves()) {
                if (leaf.name.equals(scope)) {
                    return MenuCategories.legacyCategory(leaf);
                }
            }
        }
        if (openFeature != null) {
            return MenuCategories.legacyCategory(openFeature);
        }
        return tabs == null || tabs.isEmpty() ? null : tabs.get(Math.max(0, Math.min(selectedTab, tabs.size() - 1))).name;
    }

    /** A plain line of text across the grid (Favorites with nothing starred). */
    private final class HintBlock implements Block {
        private final String text;

        HintBlock(String text) {
            this.text = text;
        }

        @Override
        public int height(int width) {
            return 12 + 10 * MenuStyle.wrap(text, width - 20, 4).size();
        }

        @Override
        public void render(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
            int ty = y + 6;
            for (String line : MenuStyle.wrap(text, w - 20, 4)) {
                MenuStyle.text(g, line, x + 10, ty, MenuStyle.DIM);
                ty += 10;
            }
        }

        @Override
        public boolean click(int x, int y, int w, double mx, double my) {
            return false;
        }
    }

    /** A hand-drawn raised button on the Home page. */
    private record HomeButton(String label, Runnable action) {
    }

    private static final String HOME_SWEAT = "Sweat Mode";

    /** Home's quick button label under the mouse, or null. Its tooltip is SettingTooltipsData's "home button/<label>". */
    private String homeButtonAt(int mouseX, int mouseY) {
        Item it = heroItem();
        if (it == null) {
            return null;
        }
        HeroBlock hero = (HeroBlock) it.block;
        List<HomeButton> buttons = hero.buttons();
        for (int i = 0; i < buttons.size(); i++) {
            if (inside(mouseX, mouseY, hero.buttonBox(i, it.x, it.y - gridScroll, it.w))) {
                return buttons.get(i).label();
            }
        }
        return null;
    }

    private Item heroItem() {
        return items.stream().filter(it -> it.kind == ItemKind.BLOCK && it.block instanceof HeroBlock).findFirst().orElse(null);
    }

    /** Screen box {x, y, w, h} of Home's quick button {@code label} on the current page, or null. For the testkit. */
    public int[] homeButtonBounds(String label) {
        Item it = heroItem();
        if (it == null) {
            return null;
        }
        HeroBlock hero = (HeroBlock) it.block;
        List<HomeButton> buttons = hero.buttons();
        for (int i = 0; i < buttons.size(); i++) {
            if (buttons.get(i).label().equals(label)) {
                return hero.buttonBox(i, it.x, it.y - gridScroll, it.w);
            }
        }
        return null;
    }

    /** Home's version line: the mod version and the variant only - no Minecraft version, no build. */
    public String versionLine() {
        if (homeVersion == null) { // fixed for the session: built once, not every frame Home is drawn
            homeVersion = "Version " + modVersion() + " · " + com.killer560.hub.autoupdate.BuildInfo.variant();
        }
        return homeVersion;
    }

    private static String homeVersion;

    /** Home's Main Menu scene chip: its bounds {x, y, w, h} on screen, or null when Home is not showing. For the testkit. */
    public int[] homeSceneChipBounds() {
        for (Item it : items) {
            if (it.kind == ItemKind.BLOCK && it.block instanceof ThemeBlock) {
                return ((ThemeBlock) it.block).chip(MenuTheme.values().length + 1, it.x, it.y - gridScroll, it.w);
            }
        }
        return null;
    }

    /** Labels of Home's quick buttons, in order. For the testkit. */
    public List<String> homeButtonLabels() {
        Item it = heroItem();
        return it == null ? List.of() : ((HeroBlock) it.block).buttons().stream().map(HomeButton::label).toList();
    }

    /** Home's top box: the build, the update channel and its last result, and the quick buttons. */
    private final class HeroBlock implements Block {

        private List<HomeButton> buttons() {
            List<HomeButton> b = new ArrayList<>();
            // A 4x2 grid: tools on the top row (Edit HUD, Edit Bars, Check Updates, Sweat Mode), links below (YouTube,
            // Website, Discord, GitHub).
            b.add(editorButton("Edit HUD", com.killer560.hub.hud.HudEditorScreen::new));
            b.add(editorButton("Edit Bars", com.killer560.hub.hud.HudEditorScreen::forBars));
            UiHooks.Updates updates = UiHooks.updates;
            if (updates != null) {
                b.add(new HomeButton("Check Updates", updates::checkNow));
            }
            b.add(new HomeButton(HOME_SWEAT, com.killer560.hub.util.SweatMode::enter));
            b.add(new HomeButton("YouTube", () -> com.killer560.hub.util.ExternalOpen.uri(YOUTUBE_URL)));
            b.add(new HomeButton("Website", () -> com.killer560.hub.util.ExternalOpen.uri(WEBSITE_URL)));
            b.add(new HomeButton("Discord", () -> com.killer560.hub.util.ExternalOpen.uri(DISCORD_URL)));
            b.add(new HomeButton("GitHub", () -> com.killer560.hub.util.ExternalOpen.uri(GITHUB_URL)));
            return b;
        }

        private HomeButton editorButton(String label, java.util.function.Function<Screen, Screen> editor) {
            return new HomeButton(label, () -> {
                Minecraft client = Minecraft.getInstance();
                if (!refuseWithoutWorld(label)) {
                    McCompat.setScreen(client, editor.apply(McCompat.screen(client)));
                }
            });
        }

        private int cols(int w) {
            return w >= 400 ? 4 : w >= 180 ? 2 : 1;
        }

        @Override
        public int height(int width) {
            int rows = (buttons().size() + cols(width) - 1) / cols(width);
            return 50 + rows * 20 + 6;
        }

        private int[] buttonBox(int i, int x, int y, int w) {
            int cols = cols(w);
            int bw = (w - 20 - (cols - 1) * 6) / cols;
            return new int[]{x + 10 + (i % cols) * (bw + 6), y + 50 + (i / cols) * 20, bw, 16};
        }

        @Override
        public void render(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
            int h = height(w);
            GuiRects r = GuiRects.begin(g);
            MenuStyle.dropShadow(r, x, y, w, h, 3);
            MenuStyle.bevel(r, x, y, w, h, MenuStyle.BOX_TOP, MenuStyle.BOX_BOTTOM);
            r.gradient(x + 1, y + 1, x + w - 1, y + 15, MenuStyle.TITLE_TOP, MenuStyle.TITLE_BOTTOM);
            r.fill(x + 1, y + 15, x + w - 1, y + 16, MenuStyle.BLACK);
            List<HomeButton> buttons = buttons();
            for (int i = 0; i < buttons.size(); i++) {
                int[] b = buttonBox(i, x, y, w);
                MenuStyle.raisedButton(r, b[0], b[1], b[2], b[3], mouseX >= 0 && inside(mouseX, mouseY, b), false);
            }
            r.submit();
            MenuStyle.text(g, "WELCOME BACK", x + 8, y + 4, MenuStyle.OR2);
            String line1 = versionLine();
            MenuStyle.text(g, MenuStyle.ellipsize(line1, w - 20), x + 10, y + 21, MenuStyle.TXT);
            if (UiHooks.updates != null) {
                String line2 = "Updates: " + UiHooks.updates.statusLine();
                MenuStyle.text(g, MenuStyle.ellipsize(line2, w - 20), x + 10, y + 33, MenuStyle.DIM);
            }
            for (int i = 0; i < buttons.size(); i++) {
                int[] b = buttonBox(i, x, y, w);
                boolean hov = mouseX >= 0 && inside(mouseX, mouseY, b);
                String l = MenuStyle.ellipsize(buttons.get(i).label(), b[2] - 6);
                MenuStyle.text(g, l, b[0] + (b[2] - font.width(l)) / 2, b[1] + 4, hov ? MenuStyle.OR_HOVER : MenuStyle.OR);
            }
        }

        @Override
        public boolean click(int x, int y, int w, double mx, double my) {
            List<HomeButton> buttons = buttons();
            for (int i = 0; i < buttons.size(); i++) {
                int[] b = buttonBox(i, x, y, w);
                if (inside(mx, my, b)) {
                    clickSound();
                    buttons.get(i).action().run();
                    return true;
                }
            }
            return false;
        }
    }

    /** Home's Menu Theme row: the presets as chips (the active one lit), Customize, which opens the Menu Theme drawer with
     *  Custom's colors, and the main menu's Fancy / Simple scene (left click forward, right click back). */
    private final class ThemeBlock implements Block {

        private static final String CUSTOMISE = "Customize...";

        private int columnsAt = -1;
        private int columns;

        /** The theme chips' row, and under it the two editing buttons on a row of their own (beside the themes they were cut off).
         *  Each editing button is half the theme row's width; when
         *  the window is too narrow for "Main Menu: Simple" at half width they stack, each the row's full width. */
        @Override
        public int height(int width) {
            return (stacked(width) ? 80 : 60) + secondRow(width);
        }

        /** Theme chips in a row: all of them, or half on each of two rows where a name would be cut. */
        private int columns(int w) {
            if (w != columnsAt) {
                columnsAt = w;
                int n = MenuTheme.values().length;
                int cw = (w - 20 - (n - 1) * 6) / n;
                boolean fit = java.util.Arrays.stream(MenuTheme.values()).allMatch(t -> font.width(t.label) + 6 <= cw);
                columns = fit ? n : (n + 1) / 2;
            }
            return columns;
        }

        /** What the theme chips' second row adds to the box; 0 without one. */
        private int secondRow(int w) {
            return columns(w) < MenuTheme.values().length ? 18 : 0;
        }

        private int themeWidth(int w) {
            int n = columns(w);
            return Math.min(90, (w - 20 - (n - 1) * 6) / n);
        }

        private int rowWidth(int w) {
            int n = columns(w);
            return n * themeWidth(w) + (n - 1) * 6;
        }

        /** True when either editing label would be cut at half the row's width. */
        private boolean stacked(int w) {
            int half = (rowWidth(w) - 6) / 2;
            int widest = font.width(CUSTOMISE);
            UiHooks.SceneChip chip = UiHooks.sceneChip;
            for (String label : chip == null ? new String[0] : chip.labels()) {
                widest = Math.max(widest, font.width("Main Menu: " + label));
            }
            return widest + 6 > half;
        }

        /** Chip {@code i}: a theme (MenuTheme order), then Customize... ({@code values().length}), then the main menu
         *  scene ({@code values().length + 1}). */
        private int[] chip(int i, int x, int y, int w) {
            int n = MenuTheme.values().length;
            if (i < n) {
                int cw = themeWidth(w);
                int cols = columns(w);
                return new int[]{x + 10 + i % cols * (cw + 6), y + 20 + i / cols * 18, cw, 14};
            }
            y += secondRow(w);
            int rw = rowWidth(w);
            if (stacked(w)) {
                return new int[]{x + 10, y + 40 + (i - n) * 20, rw, 14};
            }
            int half = (rw - 6) / 2;
            return new int[]{x + 10 + (i - n) * (rw - half), y + 40, half, 14};
        }

        @Override
        public void render(GuiGraphicsExtractor g, int x, int y, int w, int mouseX, int mouseY) {
            GuiRects r = GuiRects.begin(g);
            int h = height(w);
            MenuStyle.dropShadow(r, x, y, w, h, 3);
            MenuStyle.bevel(r, x, y, w, h, MenuStyle.BOX_TOP, MenuStyle.BOX_BOTTOM);
            r.gradient(x + 1, y + 1, x + w - 1, y + 15, MenuStyle.TITLE_TOP, MenuStyle.TITLE_BOTTOM);
            r.fill(x + 1, y + 15, x + w - 1, y + 16, MenuStyle.BLACK);
            MenuTheme active = MenuConfig.getInstance().getTheme();
            MenuTheme[] all = MenuTheme.values();
            for (int i = 0; i <= all.length + 1; i++) {
                int[] b = chip(i, x, y, w);
                boolean hov = mouseX >= 0 && inside(mouseX, mouseY, b);
                if (i < all.length) {
                    MenuStyle.pill(r, b[0], b[1], b[2], b[3], all[i] == active, hov);
                } else {
                    MenuStyle.raisedButton(r, b[0], b[1], b[2], b[3], hov, false);
                }
            }
            r.submit();
            MenuStyle.text(g, "MENU THEME", x + 8, y + 4, MenuStyle.OR2);
            for (int i = 0; i <= all.length + 1; i++) {
                int[] b = chip(i, x, y, w);
                boolean lit = i < all.length && all[i] == active;
                String l = MenuStyle.ellipsize(i < all.length ? all[i].label : i == all.length ? CUSTOMISE : sceneLabel(),
                        b[2] - 6);
                int colour = lit ? (MenuStyle.luminance(MenuStyle.OR) > 0.55f ? 0xFF160C02 : 0xFFFFFFFF) : MenuStyle.OR;
                g.text(font, l, b[0] + (b[2] - font.width(l)) / 2, b[1] + 3, colour, MenuStyle.TEXT_SHADOW && !lit);
            }
        }

        private String sceneLabel() {
            UiHooks.SceneChip chip = UiHooks.sceneChip;
            return chip == null ? "Main Menu" : "Main Menu: " + chip.label();
        }

        /** The scene chip, stepped (dir 1 = left click, -1 = right click); for the testkit too. */
        void stepScene(int dir) {
            if (UiHooks.sceneChip != null) {
                UiHooks.sceneChip.step(dir);
            }
        }

        @Override
        public boolean click(int x, int y, int w, double mx, double my) {
            return click(x, y, w, mx, my, 0);
        }

        @Override
        public boolean click(int x, int y, int w, double mx, double my, int button) {
            MenuTheme[] all = MenuTheme.values();
            for (int i = 0; i <= all.length + 1; i++) {
                int[] b = chip(i, x, y, w);
                if (!inside(mx, my, b)) {
                    continue;
                }
                if (button != 0 && i != all.length + 1) {
                    return false; // only the scene chip steps back on a right click; the other chips take the left
                }
                clickSound();
                if (i == all.length + 1) {
                    stepScene(button == 1 ? -1 : 1);
                    rebuild();
                } else if (i < all.length) {
                    MenuConfig cfg = MenuConfig.getInstance();
                    cfg.setTheme(all[i]);
                    cfg.save();
                    rebuild();
                } else {
                    for (BaseTab leaf : allLeaves()) {
                        if (leaf.isMenuThemePage()) {
                            openFeature = leaf;
                            scrollOffset = 0;
                            rebuild();
                        }
                    }
                }
                return true;
            }
            return false;
        }
    }

    /** Wraps every widget the open drawer (or page) builds, so the content scrolls and is scissor-clipped as one pane.
     *  <p>Implements {@link ContainerEventHandler} so clicks, drags and typing route down into whichever real child
     *  (button, slider, edit box) they land on - the same routing {@code Screen} uses for its own children. A child's
     *  hovered flag is only set while {@code containsPointInScissor} is true (26.1.2 {@code AbstractWidget}), so a row's
     *  clipped half can neither hover nor take a click. */
    private static final class ScrollingContentPane extends AbstractWidget implements ContainerEventHandler {

        private final List<AbstractWidget> children;
        private GuiEventListener focused;
        private boolean dragging;
        /** Drawing only (gui/MenuAnim): the rows are drawn {@code drawDy} below where they are laid out (an easing
         *  scroll), the whole pane {@code drawDx} to the right (the drawer sliding), at {@code alpha}, clipped at
         *  {@code clipRight}. Clicks and hover always use the laid-out positions. */
        int drawDx;
        int drawDy;
        float alpha = 1f;
        int clipRight = Integer.MAX_VALUE;
        /** Rows of an OFF feature, drawn faded but still live. */
        java.util.Set<AbstractWidget> dimmed = java.util.Set.of();

        ScrollingContentPane(int x, int y, int width, int height, List<AbstractWidget> children) {
            super(x, y, width, height, Component.empty());
            this.children = children;
        }

        @Override
        public List<AbstractWidget> children() {
            return children;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int dy = drawDy;
            int top = getY() - dy;
            int bottom = getY() + getHeight() - dy;
            boolean clipped = clipRight != Integer.MAX_VALUE;
            if (clipped) {
                graphics.enableScissor(getX() - 8, getY() - 2, clipRight, getY() + getHeight() + 2);
            }
            if (drawDx != 0) {
                graphics.pose().pushMatrix();
                graphics.pose().translate(drawDx, 0);
            }
            graphics.enableScissor(getX(), getY(), getX() + getWidth(), getY() + getHeight());
            if (dy != 0) {
                graphics.pose().pushMatrix();
                graphics.pose().translate(0, dy);
            }
            float prevFade = MenuAnim.pushFade(alpha);
            try {
                // Section headings (SectionHeaders' "§6§l" / "§c§l" StringWidgets) get the menu's section band.
                GuiRects bands = GuiRects.begin(graphics);
                boolean any = false;
                for (AbstractWidget child : children) {
                    if (child instanceof StringWidget s && child.getY() + child.getHeight() > top && child.getY() < bottom) {
                        String raw = s.getMessage().getString();
                        boolean red = raw.startsWith(SectionHeaders.CHEAT_PREFIX);
                        if (red || raw.startsWith(SectionHeaders.LEGIT_PREFIX)) {
                            MenuStyle.sectionBand(bands, getX() + 2, child.getY() - 3, getWidth() - 10,
                                    child.getHeight() + 3, red);
                            any = true;
                        }
                    }
                }
                if (any) {
                    bands.submit();
                }
                for (AbstractWidget child : children) {
                    if (child.getY() + child.getHeight() <= top || child.getY() >= bottom) {
                        continue;
                    }
                    float rowFade = dimmed.contains(child) ? MenuAnim.pushFade(OFF_ROW_FADE) : -1f;
                    try {
                        if (!(child instanceof StringWidget s && drawString(graphics, s))) {
                            child.extractRenderState(graphics, mouseX, mouseY, partialTick);
                        }
                    } finally {
                        if (rowFade >= 0f) {
                            MenuAnim.popFade(rowFade);
                        }
                    }
                }
            } finally {
                // Must run even if a child's render throws, or the rest of the frame inherits this clip.
                MenuAnim.popFade(prevFade);
                if (dy != 0) {
                    graphics.pose().popMatrix();
                }
                graphics.disableScissor();
                if (drawDx != 0) {
                    graphics.pose().popMatrix();
                }
                if (clipped) {
                    graphics.disableScissor();
                }
            }
        }

        /**
         * A tab's text line in the theme: a section heading ("§6§l" / "§c§l") in the accent or the cheat red, and on a
         * light theme every other line with its washed-out color codes darkened. False leaves it to the widget.
         */
        private static boolean drawString(GuiGraphicsExtractor g, StringWidget s) {
            String raw = s.getMessage().getString();
            boolean red = raw.startsWith(SectionHeaders.CHEAT_PREFIX);
            boolean heading = red || raw.startsWith(SectionHeaders.LEGIT_PREFIX);
            // Inline "§6" gold (a value or a label inside a line) follows the theme's accent on every theme but Amber.
            boolean gold = !heading && raw.indexOf("§6") >= 0
                    && MenuConfig.getInstance().getTheme() != MenuTheme.AMBER;
            if (!heading && !MenuStyle.LIGHT && !gold) {
                return false;
            }
            var font = Minecraft.getInstance().font;
            int y = s.getY() + (s.getHeight() - 8) / 2;
            if (gold) {
                int x = s.getX();
                int plain = MenuStyle.LIGHT ? MenuStyle.TXT : 0xFFFFFFFF;
                int color = plain;
                String fmt = "";
                for (int i = 0, from = 0; i <= raw.length(); i++) {
                    if (i < raw.length() && !(raw.charAt(i) == '§' && i + 1 < raw.length())) {
                        continue;
                    }
                    if (i > from) {
                        String seg = fmt + raw.substring(from, i);
                        g.text(font, MenuStyle.LIGHT ? MenuStyle.lightReadable(seg) : seg, x, y, color, MenuStyle.TEXT_SHADOW);
                        x += font.width(seg);
                    }
                    if (i >= raw.length()) {
                        break;
                    }
                    char c = Character.toLowerCase(raw.charAt(i + 1));
                    if (c == '6' || c == 'r' || (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')) {
                        color = c == '6' ? MenuStyle.OR : plain;
                        fmt = c == '6' || c == 'r' ? "" : "§" + c;
                    } else {
                        fmt += "§" + c;
                    }
                    i++;
                    from = i + 1;
                }
                return true;
            }
            if (heading) {
                String plain = net.minecraft.ChatFormatting.stripFormatting(raw);
                g.text(font, MenuStyle.bold(MenuStyle.ellipsize(plain == null ? raw : plain, s.getWidth())), s.getX(), y,
                        red ? MenuStyle.RED_TITLE : MenuStyle.OR, MenuStyle.TEXT_SHADOW);
                return true;
            }
            g.text(font, MenuStyle.ellipsize(MenuStyle.lightReadable(raw), s.getWidth()), s.getX(), y, MenuStyle.TXT, false);
            return true;
        }

        AbstractWidget hoveredChild(int mouseX, int mouseY) {
            if (!isMouseOver(mouseX, mouseY)) {
                return null;
            }
            // A painted card (PaintedPanel) answers only where no real widget sits on it.
            AbstractWidget panel = null;
            for (AbstractWidget child : children) {
                if (child.visible && mouseX >= child.getX() && mouseX < child.getX() + child.getWidth()
                        && mouseY >= child.getY() && mouseY < child.getY() + child.getHeight()) {
                    if (!(child instanceof PaintedPanel)) {
                        return child;
                    }
                    if (panel == null) {
                        panel = child;
                    }
                }
            }
            return panel;
        }

        // AbstractWidget implements every method below as a leaf; each override opts back into the container routing.
        @Override
        public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
            return ContainerEventHandler.super.mouseClicked(event, doubleClick);
        }

        @Override
        public boolean mouseReleased(MouseButtonEvent event) {
            return ContainerEventHandler.super.mouseReleased(event);
        }

        @Override
        public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
            return ContainerEventHandler.super.mouseDragged(event, dragX, dragY);
        }

        @Override
        public ComponentPath nextFocusPath(FocusNavigationEvent event) {
            return ContainerEventHandler.super.nextFocusPath(event);
        }

        @Override
        public void setFocused(boolean value) {
            ContainerEventHandler.super.setFocused(value);
        }

        @Override
        public boolean isFocused() {
            return ContainerEventHandler.super.isFocused();
        }

        @Override
        public GuiEventListener getFocused() {
            return focused;
        }

        @Override
        public void setFocused(GuiEventListener guiEventListener) {
            // Tell the old and new widgets, like vanilla's AbstractContainerEventHandler does (a
            // clicked EditBox never learned it was focused, so no text box in the menu took typing).
            if (this.focused == guiEventListener) {
                return;
            }
            if (this.focused != null) {
                this.focused.setFocused(false);
            }
            if (guiEventListener != null) {
                guiEventListener.setFocused(true);
            }
            this.focused = guiEventListener;
        }

        @Override
        public boolean isDragging() {
            return dragging;
        }

        @Override
        public void setDragging(boolean value) {
            this.dragging = value;
        }

        @Override
        public Collection<? extends NarratableEntry> getNarratables() {
            return children;
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
        }
    }
}
