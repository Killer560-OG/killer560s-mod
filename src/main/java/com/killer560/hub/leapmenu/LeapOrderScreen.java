package com.killer560.hub.leapmenu;

import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.dungeonclass.ClassOverrides;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.network.chat.Component;

import java.util.Arrays;
import com.killer560.hub.compat.McCompat;

/**
 * Leap Order editor. Page 1 picks the class you are playing; page 2 shows your party in the same 4 spots the custom leap
 * menu uses (click a name, then another spot, to swap). Each class keeps its own layout; the leap menu uses the one for
 * the class the dungeon tab list says you play.
 * <p>
 * The Default Order button picks a {@link LeapOrderMode}; every teammate not moved by hand sits where it puts their
 * class. A swap pins both names (drawn with a gray "pinned"); shift-click unpins one, Reset Positions all.
 * <p>
 * Class wizard: starts on its own only when some teammate's class is unknown. Each teammate gets a page (face, name, the
 * tab list's class pre-filled, a Class button, the five classes, Skip / Next); a pick is the mod-wide class override (what
 * the tab list already says just clears it). Opening the editor asks for the party list itself (/pl, at most every 10 s,
 * not in a dungeon).
 * <p>
 * The window has the shared header; its Back goes one page back. Chat, at the left end of the bottom row, opens
 * {@link LeapChatPanel} above it; the page's content shrinks into the space right of the panel. While its input has the
 * keyboard every key goes to it (Enter sends, Escape leaves the box, Up/Down recall).
 */
public class LeapOrderScreen extends Screen implements MenuThemedScreen {

    /** The Theme setting this screen follows (ScreenThemes; "Theme Default" = the menu's theme). */
    public static final String THEME_ID = "leaporder";

    @Override
    public String themeId() {
        return THEME_ID;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{EDGE, EDGE, width - 2 * EDGE, height - 2 * EDGE};
    }

    /** Between the window and the panel. */
    private static final int EDGE = 6;
    /** From the window's edge to the content: {@link #EDGE} and the panel's own margin. */
    static final int MARGIN = EDGE + WindowScreen.PAD;
    /** The top of a page's content, under the header. */
    static final int TOP = EDGE + WindowScreen.CONTENT_Y;
    /** What the bottom row and the gap above it take off the window's height. */
    static final int FOOT = MARGIN + WindowScreen.CONTROL_H + WindowScreen.GAP;
    /** The top of page 1's cards, under its one big line. */
    private static final int CARDS_Y = TOP + 26;
    /** The top of page 2's spots, under the Default Order button. */
    private static final int SPOTS_Y = TOP + WindowScreen.CONTROL_H + WindowScreen.GAP;
    private static final int CARD_GAP = 6;
    private static final int BOX_W = 180;
    private static final int BOX_H = 50;
    private static final int GAP = 6;

    private final Screen parent;
    private DungeonClass editing = null;
    /** The header's title for the page that is open. */
    private String heading = "";
    private int selectedSpot = -1;
    /** The names the spot buttons were built for - a party change rebuilds them (auto-detects new members). */
    private String builtFor = "";
    /** The class wizard: the teammates it walks through (null = not running) and which one is showing. */
    private java.util.List<String> wizard = null;
    private int wizardIndex = 0;
    /** The editor opened with nobody in the party yet: start the wizard once names arrive (a /pl answer). */
    private boolean wizardWhenPartyArrives = false;
    /** The chat panel, on every stage, closed when the editor opens. */
    private final LeapChatPanel chat = new LeapChatPanel();
    /** Set by the Chat button when it opens the panel during a mouse press (see {@link #addChat}). */
    private boolean focusChatAfterClick = false;

    public LeapOrderScreen(Screen parent) {
        super(Component.literal("Leap Order"));
        this.parent = parent;
    }

    /** What {@code /leaporder} and {@code /killer560 leaporder} run: opens this editor over whatever
     *  is showing, one tick later (never from inside command execution). */
    public static int openFromCommand() {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.setScreenAndShow(new LeapOrderScreen(McCompat.screen(client))));
        return 1;
    }

    /** When the editor last asked Hypixel for the party list (any instance): opening it again within
     *  {@link #REFRESH_EVERY_MS} sends nothing. */
    private static long lastPartyRefreshMs = 0L;
    private static final long REFRESH_EVERY_MS = 10_000L;
    /** /pl requests this editor has sent (testkit). */
    private static int partyRefreshes = 0;
    private boolean refreshedOnOpen = false;

    public static int partyRefreshes() {
        return partyRefreshes;
    }

    @Override
    protected void init() {
        DropdownWidget.closeAll(); // a rebuilt screen never keeps the old widgets' list open
        if (!refreshedOnOpen) {
            // Asks for the party on every opening (init() also runs on a resize, so once per opening), at most once per
            // REFRESH_EVERY_MS.
            refreshedOnOpen = true;
            refreshParty();
        }
        rebuild();
    }

    /** Asks Hypixel for the party list (/pl), as the old Refresh Party button did - not inside a dungeon, where the tab
     *  list already names the party, and not twice within {@link #REFRESH_EVERY_MS}. */
    private static void refreshParty() {
        Minecraft client = Minecraft.getInstance();
        long now = System.currentTimeMillis();
        if (client.player == null || DungeonState.isInDungeon() || now - lastPartyRefreshMs < REFRESH_EVERY_MS) {
            return;
        }
        lastPartyRefreshMs = now;
        partyRefreshes++;
        client.player.connection.sendCommand("pl");
    }

    private void rebuild() {
        boolean typing = chat.input != null && getFocused() == chat.input;
        clearWidgets();
        selectedSpot = -1;
        heading = wizard != null ? "Teammate " + (wizardIndex + 1) + " of " + wizard.size() + " - what class are they?"
                : editing != null ? "Leap Order - " + editing.displayName() : "Leap Order";
        addChat(typing);
        if (editing == null) {
            buildClasses();
        } else if (wizard != null) {
            buildWizard();
        } else {
            buildSpots();
        }
        addRenderableWidget(SettingsButtonWidget.back(EDGE, EDGE, this::back));
    }

    /** One page back: the teammate before, then the class cards, then out of the editor. */
    private void back() {
        if (editing == null) {
            onClose();
            return;
        }
        if (wizard != null && wizardIndex > 0) {
            wizardIndex--;
        } else {
            wizard = null;
            editing = null;
        }
        rebuild();
    }

    /** Adds {@code b} to the bottom row, {@code fromRight} places from its right end. */
    private void addAction(SettingsButtonWidget.Builder b, int fromRight) {
        int w = 90;
        addRenderableWidget(b.bounds(width - MARGIN - w - fromRight * (w + WindowScreen.GAP), rowY(), w,
                WindowScreen.CONTROL_H).build());
    }

    private int rowY() {
        return height - MARGIN - WindowScreen.CONTROL_H;
    }

    /** Page 1: the five classes are tall cards side by side across the whole panel. */
    private void buildClasses() {
        DungeonClass[] classes = DungeonClass.values();
        int[] area = classArea();
        int cardW = (area[2] - CARD_GAP * (classes.length - 1)) / classes.length;
        int x = area[0] + (area[2] - (cardW * classes.length + CARD_GAP * (classes.length - 1))) / 2;
        for (DungeonClass c : classes) {
            addRenderableWidget(new ClassCard(x, area[1], cardW, area[3], c, () -> {
                editing = c;
                LeapMenuConfig cfg = LeapMenuConfig.getInstance();
                cfg.setLastEditedClass(c);
                // Your own pick: it beats Hypixel's last "You have selected".
                String me = Minecraft.getInstance().player == null ? null : Minecraft.getInstance().player.getGameProfile().name();
                if (me != null) {
                    ClassOverrides.set(me, c);
                }
                cfg.save();
                if (!startWizard(false)) {
                    wizardWhenPartyArrives = PartyTracker.teammates().isEmpty();
                    rebuild();
                }
            }));
            x += cardW + CARD_GAP;
        }
        // Every class pick on the party and every saved class layout, in one go.
        addAction(SettingsButtonWidget.confirming("Reset All", () -> {
            LeapMenuConfig cfg = LeapMenuConfig.getInstance();
            ClassOverrides.clearAll();
            cfg.clearAllPins();
            cfg.save();
            rebuild();
        }), 0);
    }

    /** Page 2: the Default Order button, the class picks in the spots and the resets (joins and leaves arrive by themselves). */
    private void buildSpots() {
        // Where every teammate not moved by hand goes, by their class.
        addRenderableWidget(SettingsButtonWidget.cycling(defaultOrderText(), (btn, dir) -> {
            LeapMenuConfig cfg = LeapMenuConfig.getInstance();
            cfg.setDefaultOrder(SettingsButtonWidget.step(cfg.getDefaultOrder(), dir));
            cfg.save();
            rebuild();
        }).bounds(width / 2 - 80, TOP, 160, WindowScreen.CONTROL_H).build());
        addClassButtons();
        addAction(SettingsButtonWidget.builder(Component.literal("Reset Classes"), btn -> {
            // Every class pick (the wizard's or a Class button's) on the current party: classes come from the tab list.
            for (String name : PartyTracker.teammatesInLeapOrder()) {
                ClassOverrides.clear(name);
            }
            rebuild();
        }).danger(true), 1);
        addAction(SettingsButtonWidget.builder(Component.literal("Reset Positions"), btn -> {
            // Every pin of this class's layout: the Default Order places everyone again.
            LeapMenuConfig cfg = LeapMenuConfig.getInstance();
            cfg.clearClassOrder(editing);
            cfg.save();
            rebuild(); // the class buttons follow the names
        }).danger(true), 0);
    }

    /** {x, y, w, h} of the row of class cards on page 1: between its big line and the bottom row, from edge to edge of the
     *  panel's content, or from the chat panel's right edge when it is open. */
    private int[] classArea() {
        int room = Math.max(40, height - FOOT - CARDS_Y);
        // Tall enough to fill a normal window, but not a long empty strip on a big one: past 280 units the row is centered.
        int h = Math.min(room, 280);
        return new int[]{contentLeft(), CARDS_Y + (room - h) / 2, Math.max(50, contentWidth()), h};
    }

    /**
     * Class picks: every spot with a player gets a button at the bottom of its box that cycles that player's mod-wide
     * class pick (None -> Mage -> Tank -> Healer -> Archer -> Berserker -> None); right-click does the same when the boxes are too small.
     */
    private void addClassButtons() {
        String[] layout = currentLayout();
        builtFor = layoutKey(layout);
        for (int spot = 0; spot < 4; spot++) {
            String name = layout[spot];
            int[] b = spotBounds(spot);
            if (name == null || b[3] < 34) {
                continue;
            }
            addRenderableWidget(classDropdown(name, b[0] + 4, b[1] + b[3] - 17, b[2] - 8, 14));
        }
    }

    private static String layoutKey(String[] layout) {
        return String.join(",", Arrays.stream(layout).map(n -> n == null ? "" : n).toList());
    }

    /** "Default Order: the reference" - the label is also the tooltip key "default order". */
    public static Component defaultOrderText() {
        return Component.literal("Default Order: §6" + LeapMenuConfig.getInstance().getDefaultOrder().label());
    }

    private static Component classButtonText(String name, DungeonClass override) {
        DungeonClass shown = override != null ? override : PartyTracker.classOf(name);
        String cls = shown == null ? "\u00a77?" : com.killer560.hub.dungeonclass.DungeonClass.colourCode(shown) + shown.displayName();
        return Component.literal("Class: " + cls + (override != null ? " \u00a78(override)" : ""));
    }

    /** The class button as a drop-down: Auto (the tab list's class, no override) then every class, picked straight. */
    private DropdownWidget<DungeonClass> classDropdown(String name, int x, int y, int w, int h) {
        DungeonClass override = ClassOverrides.has(name) ? ClassOverrides.classOf(name, null) : null;
        java.util.List<DropdownWidget.Option<DungeonClass>> options = new java.util.ArrayList<>();
        options.add(new DropdownWidget.Option<>(null, "Auto (tab list class)", classButtonText(name, null).getString()));
        for (DungeonClass c : DungeonClass.values()) {
            String label = DungeonClass.colourCode(c) + c.displayName();
            options.add(new DropdownWidget.Option<>(c, label, classButtonText(name, c).getString()));
        }
        return DropdownWidget.of(x, y, w, h, options, override, next -> {
            if (next == null) {
                ClassOverrides.clear(name);
            } else {
                ClassOverrides.set(name, next);
            }
            rebuild();
        }).within(width, height);
    }

    private static void cycleOverride(String name, int dir) {
        DungeonClass override = ClassOverrides.has(name) ? ClassOverrides.classOf(name, null) : null;
        DungeonClass next = com.killer560.hub.dungeonclass.DungeonClass.step(override, dir);
        if (next == null) {
            ClassOverrides.clear(name);
        } else {
            ClassOverrides.set(name, next);
        }
    }

    /** Starts the wizard over the current teammates (at most 4). Unless {@code always}, only when one of them has no
     *  known class. @return true when it started. */
    private boolean startWizard(boolean always) {
        java.util.List<String> names = PartyTracker.teammatesInLeapOrder().stream().limit(4).toList();
        if (names.isEmpty() || !always && names.stream().allMatch(n -> PartyTracker.classOf(n) != null)) {
            return false;
        }
        wizard = names;
        wizardIndex = 0;
        wizardWhenPartyArrives = false;
        rebuild();
        return true;
    }

    private void endWizard() {
        wizard = null;
        rebuild();
    }

    /** Sets a teammate's class from the wizard: what the tab list already says clears the override, anything else
     *  sets it, nothing (?) clears it. */
    private static void pickClass(String name, DungeonClass cls) {
        DungeonClass detected = PartyTracker.detectedClassOf(name);
        if (cls == null || cls == detected) {
            ClassOverrides.clear(name);
        } else {
            ClassOverrides.set(name, cls);
        }
    }

    /** The order the wizard's Class button steps through: unknown, then every class. */
    private static final DungeonClass[] WIZARD_CYCLE = {null, DungeonClass.MAGE, DungeonClass.TANK, DungeonClass.HEALER,
            DungeonClass.ARCHER, DungeonClass.BERSERKER};

    public static Component wizardClassText(DungeonClass cls) {
        return Component.literal("Class: " + (cls == null ? "\u00a77?" : com.killer560.hub.dungeonclass.DungeonClass.colourCode(cls)
                + cls.displayName()));
    }

    private void buildWizard() {
        String name = wizard.get(wizardIndex);
        DungeonClass now = PartyTracker.classOf(name);
        int ccx = contentCx(); // the page's own rows sit in the part of the panel the chat leaves
        addRenderableWidget(SettingsButtonWidget.cycling(wizardClassText(now), (btn, dir) -> {
            int at = Math.max(0, Arrays.asList(WIZARD_CYCLE).lastIndexOf(PartyTracker.classOf(name)));
            pickClass(name, WIZARD_CYCLE[SettingsButtonWidget.step(at, dir, WIZARD_CYCLE.length)]);
            rebuild();
        }).bounds(ccx - 80, wizardY() + 64, 160, 18).build());
        DungeonClass[] classes = DungeonClass.values();
        int bw = Math.min(70, (contentWidth() - (classes.length - 1) * 4) / classes.length);
        int x = ccx - (classes.length * (bw + 4) - 4) / 2;
        for (DungeonClass c : classes) {
            String label = c == now ? "> " + c.displayName() + " <" : c.displayName();
            addRenderableWidget(new ColoredButton(x, wizardY() + 88, bw, 18, label, c.color(), () -> {
                pickClass(name, c);
                rebuild();
            }));
            x += bw + 4;
        }
        addAction(SettingsButtonWidget.builder(Component.literal("Skip"), btn -> endWizard()), 1);
        boolean last = wizardIndex >= wizard.size() - 1;
        addAction(SettingsButtonWidget.builder(Component.literal(last ? "Finish" : "Next"), btn -> {
            if (last) {
                endWizard();
            } else {
                wizardIndex++;
                rebuild();
            }
        }).primary(), 0);
    }

    private int wizardY() {
        return Math.max(TOP + 6, height / 2 - 70);
    }

    private void renderWizard(GuiGraphicsExtractor graphics) {
        String name = wizard.get(wizardIndex);
        int cx = contentCx();
        int y = wizardY();
        int face = 32;
        GuiRects r = GuiRects.begin(graphics);
        ScreenChrome.card(r, cx - face / 2 - 4, y - 4, face + 8, face + 8, false, false);
        r.fill(cx - face / 2 - 1, y - 1, cx + face / 2 + 1, y + face + 1, MenuStyle.BLACK);
        r.submit();
        com.killer560.hub.livemap.LeapMapView.drawFace(graphics, name, cx - face / 2, y, face);
        DungeonClass now = PartyTracker.classOf(name);
        ScreenChrome.centered(graphics, name, cx, y + 40, now != null ? ScreenChrome.readable(now.color()) : MenuStyle.TXT);
        DungeonClass detected = PartyTracker.detectedClassOf(name);
        String source = detected != null ? "The tab list says " + detected.displayName()
                + (now != detected ? " (you picked " + (now == null ? "?" : now.displayName()) + ")" : "")
                : now != null ? "Picked by you" : "Not detected yet - pick their class";
        ScreenChrome.centered(graphics, source, cx, y + 51, MenuStyle.DIM);
    }

    @Override
    public void tick() {
        super.tick();
        if (editing == null) {
            return;
        }
        if (wizard != null) {
            return; // the wizard's names are fixed while it runs
        }
        if (wizardWhenPartyArrives && !PartyTracker.teammates().isEmpty()) {
            wizardWhenPartyArrives = false;
            if (startWizard(false)) {
                return;
            }
        }
        if (!layoutKey(currentLayout()).equals(builtFor) && DropdownWidget.openOne() == null) {
            rebuild(); // someone joined / left: new spot buttons
        }
    }

    /** The four spots keep the leap menu's proportions but grow to fill the panel. */
    private float boxScale() {
        float fitW = contentWidth() / (float) (BOX_W * 2 + GAP * 2);
        float fitH = (height - FOOT - SPOTS_Y) / (float) (BOX_H * 2 + GAP * 2);
        return Math.max(0.4f, Math.min(2.5f, Math.min(fitW, fitH)));
    }

    /** The middle of what page 2's spots may use. */
    private int spotsCy() {
        return (SPOTS_Y + height - FOOT) / 2;
    }

    /** @return {x0, y0, w, h} of a spot, laid out exactly like the custom leap menu. */
    private int[] spotBounds(int spot) {
        float s = boxScale();
        int w = (int) (BOX_W * s);
        int h = (int) (BOX_H * s);
        int cx = contentCx();
        int cy = spotsCy();
        int x0 = spot % 2 == 0 ? cx - GAP - w : cx + GAP;
        int y0 = spot < 2 ? cy - GAP - h : cy + GAP;
        return new int[]{x0, y0, w, h};
    }

    private static boolean inSpot(int[] b, double x, double y) {
        return x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3];
    }

    private String[] currentLayout() {
        // teammatesInLeapOrder(), not teammates(): spots nobody has been placed in yet auto-fill in the real Spirit Leap
        // menu's slot order, or the saved layout is off by a position until something is swapped. Hand-moved teammates
        // keep their spot; the rest follow the default order, as in the custom leap menu.
        return LeapMenuFeature.layout(PartyTracker.teammatesInLeapOrder(), editing);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        // The shared panel over the whole window, the spots as cards edged in their class color, the class buttons as cards
        // too; every spot is where the leap menu puts it.
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, EDGE, EDGE, width - 2 * EDGE, height - 2 * EDGE);
        ScreenChrome.header(graphics, EDGE, EDGE, width - 2 * EDGE, heading, "");
        if (editing == null) {
            String ask = "Select the class you are playing";
            drawLarge(graphics, ask, width / 2, TOP + 4, Math.min(2f, (width - 2f * MARGIN) / font.width(ask)), MenuStyle.TXT_SOFT);
        } else if (wizard != null) {
            renderWizard(graphics);
        } else {
            String[] layout = currentLayout();
            LeapMenuConfig cfg = LeapMenuConfig.getInstance();
            boolean any = false;
            for (int spot = 0; spot < 4; spot++) {
                int[] b = spotBounds(spot);
                boolean hovered = inSpot(b, mouseX, mouseY);
                String name = layout[spot];
                any |= name != null;
                DungeonClass c = name == null ? null : PartyTracker.classOf(name);
                int color = c != null ? ScreenChrome.readable(c.color()) : MenuStyle.OR;
                GuiRects card = GuiRects.begin(graphics);
                ScreenChrome.card(card, b[0], b[1], b[2], b[3], hovered, spot == selectedSpot);
                // The class color as the card's edge and a strip down its left side.
                card.outline(b[0] + 1, b[1] + 1, b[2] - 2, b[3] - 2, name == null ? MenuStyle.ACCENT_EDGE : color);
                if (name != null) {
                    card.fill(b[0] + 2, b[1] + 2, b[0] + 4, b[1] + b[3] - 2, color);
                }
                card.submit();
                if (name != null) {
                    // Above the class button when the box has one.
                    boolean withButton = b[3] >= 34;
                    int bodyH = withButton ? b[3] - 17 : b[3];
                    int textY = b[1] + bodyH / 2 - 4;
                    int face = Math.max(12, Math.min(40, bodyH - 8));
                    int textCx = b[0] + b[2] / 2;
                    if (b[2] >= face + 70) {
                        // The teammate's face on the left (the custom leap menu draws it too), the name in the rest.
                        int fx = b[0] + 8;
                        int fy = b[1] + (bodyH - face) / 2;
                        GuiRects fr = GuiRects.begin(graphics);
                        fr.fill(fx - 1, fy - 1, fx + face + 1, fy + face + 1, MenuStyle.BLACK);
                        fr.submit();
                        com.killer560.hub.livemap.LeapMapView.drawFace(graphics, name, fx, fy, face);
                        textCx = fx + face + (b[0] + b[2] - fx - face) / 2;
                    }
                    ScreenChrome.centered(graphics, name, textCx, textY, color);
                    if (cfg.isPinned(editing, name)) {
                        // Subtle: moved by hand, so the default order leaves this one alone until Reset.
                        MenuStyle.text(graphics, "pinned", b[0] + b[2] - font.width("pinned") - 4, b[1] + 4, MenuStyle.DIM2);
                    }
                }
            }
            if (!any) {
                ScreenChrome.centered(graphics, "No party members found", contentCx(), spotsCy() - 4, MenuStyle.DIM);
            }
        }
        chat.draw(graphics, font, mouseX, mouseY);
        boolean covered = DropdownWidget.coversMouse(mouseX, mouseY);
        super.extractRenderState(graphics, covered ? -1 : mouseX, covered ? -1 : mouseY, partialTick);
        DropdownWidget.extractOpen(graphics, mouseX, mouseY);
    }

    /** The left edge of a page's content: the panel's margin, or a little right of the chat panel when it is open. */
    private int contentLeft() {
        return chat.open ? chat.right() + 8 : MARGIN;
    }

    private int contentWidth() {
        return width - MARGIN - contentLeft();
    }

    /** The center line of the page's content. */
    private int contentCx() {
        return contentLeft() + contentWidth() / 2;
    }

    /** The Chat button at the left end of the bottom row and, when open, the panel above it, down the left side: it never
     *  covers a bottom button, and a narrow window shrinks the panel, not the buttons. */
    private void addChat(boolean typing) {
        addRenderableWidget(SettingsButtonWidget.builder(Component.literal(chat.open ? "Hide Chat" : "Chat"), btn -> {
            chat.open = !chat.open;
            chat.scroll = 0;
            rebuild();
            if (chat.open && chat.input != null) {
                // Opening it is for typing: no extra click. A mouse press re-focuses the pressed button after this runs
                // (ContainerEventHandler.mouseClicked), so mouseClicked focuses the input again afterward.
                setFocused(chat.input);
                focusChatAfterClick = true;
            }
        }).bounds(MARGIN, rowY(), 60, WindowScreen.CONTROL_H).build());
        if (!chat.open) {
            return;
        }
        int top = editing == null ? CARDS_Y : wizard != null ? TOP : SPOTS_Y;
        addRenderableWidget(chat.layout(font, width, height, top));
        if (typing) {
            setFocused(chat.input);
        }
    }

    /** True while the chat input has the keyboard: every key goes to it, none to the editor or its buttons. */
    private boolean chatTyping() {
        return chat.open && chat.input != null && getFocused() == chat.input && chat.input.isFocused();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (DropdownWidget.keyOpen(event)) {
            return true;
        }
        if (!chatTyping()) {
            return super.keyPressed(event);
        }
        int key = event.key();
        if (key == InputConstants.KEY_ESCAPE) {
            setFocused(null); // Escape leaves the box; a second one closes the editor as before
        } else if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
            chat.send();
        } else if (key == InputConstants.KEY_UP || key == InputConstants.KEY_DOWN) {
            chat.history(key == InputConstants.KEY_UP ? 1 : -1);
        } else if (key == InputConstants.KEY_PAGEUP || key == InputConstants.KEY_PAGEDOWN) {
            chat.page(key == InputConstants.KEY_PAGEUP ? 1 : -1);
        } else {
            chat.input.keyPressed(event);
        }
        return true;
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        if (chatTyping()) {
            chat.input.charTyped(event);
            return true;
        }
        return super.charTyped(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return DropdownWidget.scrollOpen(mouseX, mouseY, scrollY) || chat.scroll(mouseX, mouseY, scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /** Testkit: whether the chat panel is open, the lines it shows (plain text, top to bottom), and lines it has sent. */
    public boolean chatPanelOpen() {
        return chat.open;
    }

    public java.util.List<String> chatPanelLines() {
        return chat.shown();
    }

    public boolean chatPanelTyping() {
        return chatTyping();
    }

    public static int chatPanelSent() {
        return LeapChatPanel.sent;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (DropdownWidget.clickOpen(event)) {
            return true;
        }
        if (chat.input != null && getFocused() == chat.input && !chat.input.isMouseOver(event.x(), event.y())) {
            setFocused(null); // a click anywhere else gives the keyboard back to the editor
        }
        focusChatAfterClick = false;
        if (super.mouseClicked(event, doubleClick)) {
            if (focusChatAfterClick && chat.input != null) {
                setFocused(chat.input);
            }
            focusChatAfterClick = false;
            return true;
        }
        if (chat.over(event.x(), event.y())) {
            return true; // the panel's own area: nothing under it to click
        }
        if (editing == null || wizard != null) {
            return false;
        }
        for (int spot = 0; spot < 4; spot++) {
            int[] b = spotBounds(spot);
            if (!inSpot(b, event.x(), event.y())) {
                continue;
            }
            String[] layout = currentLayout();
            if (com.killer560.hub.compat.McInput.button(event) == 1) {
                if (layout[spot] != null) {
                    cycleOverride(layout[spot], 1);
                    rebuild();
                }
                return true;
            }
            if (event.hasShiftDown()) {
                LeapMenuConfig cfg = LeapMenuConfig.getInstance();
                if (layout[spot] != null && cfg.unpin(editing, layout[spot])) {
                    cfg.save();
                    rebuild();
                }
                selectedSpot = -1;
                return true;
            }
            if (selectedSpot < 0) {
                if (layout[spot] != null) {
                    selectedSpot = spot;
                }
            } else if (selectedSpot == spot) {
                selectedSpot = -1;
            } else {
                // Both teammates are pinned where they land (a manual move sticks until Reset).
                LeapMenuConfig cfg = LeapMenuConfig.getInstance();
                cfg.swap(editing, layout, selectedSpot, spot);
                cfg.save();
                rebuild(); // the class buttons follow the names
            }
            return true;
        }
        selectedSpot = -1;
        return false;
    }

    @Override
    public void onClose() {
        McCompat.setScreen(minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Text drawn {@code scale} times its size, centered on {@code cx} with its top at {@code y}. */
    private static void drawLarge(GuiGraphicsExtractor g, String s, int cx, int y, float scale, int colour) {
        int w = MenuStyle.font().width(s);
        g.pose().pushMatrix();
        g.pose().translate(cx, y);
        g.pose().scale(scale, scale);
        ScreenChrome.text(g, s, -w / 2, 0, colour);
        g.pose().popMatrix();
    }

    /** One class on page 1: a tall card showing just the class name, large. Its message is the class name, so it is
     *  found like the old button. */
    private static final class ClassCard extends AbstractWidget {
        private final DungeonClass cls;
        private final Runnable onClick;

        ClassCard(int x, int y, int w, int h, DungeonClass cls, Runnable onClick) {
            super(x, y, w, h, Component.literal(cls.displayName()));
            this.cls = cls;
            this.onClick = onClick;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int c = ScreenChrome.readable(cls.color());
            // Lit: the class you are playing as the mod reads it (tab list, else Hypixel's last "You have selected"), not
            // the class last opened here.
            boolean last = LeapMenuFeature.playingClass() == cls;
            int x = getX();
            int y = getY();
            int w = getWidth();
            int h = getHeight();
            // Just the class, large, so nobody mistakes what to do. No names here.
            GuiRects r = GuiRects.begin(graphics);
            ScreenChrome.card(r, x, y, w, h, isHovered, last);
            r.outline(x + 1, y + 1, w - 2, h - 2, c);
            r.fill(x + 2, y + 2, x + w - 2, y + h - 2, MenuStyle.alpha(cls.color(), 0x30));
            r.submit();
            // Three times size on all five, smaller when a card is too narrow for the longest name (the chat panel narrows them).
            float longest = MenuStyle.font().width(DungeonClass.BERSERKER.displayName());
            float scale = Math.max(Math.min(1f, (w - 8) / longest), Math.min(3f, (w - 16) / longest));
            drawLarge(graphics, cls.displayName(), x + w / 2, y + h / 2 - (int) (4 * scale), scale, c);
        }

        @Override
        public void onClick(MouseButtonEvent event, boolean doubleClick) {
            onClick.run();
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            output.add(NarratedElementType.TITLE, getMessage());
        }
    }

    /** A class-colored button for the class picker. */
    private static final class ColoredButton extends AbstractWidget {
        private final String label;
        private final int color;
        private final Runnable onClick;

        ColoredButton(int x, int y, int w, int h, String label, int color, Runnable onClick) {
            super(x, y, w, h, Component.literal(label));
            this.label = label;
            this.color = color;
            this.onClick = onClick;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            // A card in the menu theme with the class color as its edge.
            int c = ScreenChrome.readable(color);
            GuiRects r = GuiRects.begin(graphics);
            ScreenChrome.card(r, getX(), getY(), getWidth(), getHeight(), isHovered, false);
            r.outline(getX() + 1, getY() + 1, getWidth() - 2, getHeight() - 2, c);
            r.submit();
            ScreenChrome.centered(graphics, label, getX() + getWidth() / 2, getY() + (getHeight() - 8) / 2, c);
        }

        @Override
        public void onClick(MouseButtonEvent event, boolean doubleClick) {
            onClick.run();
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            output.add(NarratedElementType.TITLE, getMessage());
        }
    }
}
