package com.killer560.hub.autoupdate;

import com.killer560.hub.autoupdate.FeatureList.Feature;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.DragScrollbar;
import com.killer560.hub.gui.MenuSearch;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.modules.pack.ModuleSet;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Add More Modules, for a jar built from a pick of modules: categories on the left, a search over all of them, and one row
 * per feature with a switch and what will happen to it. Apply stages a jar of exactly the picked features for the next
 * start ({@link AutoUpdateFeature#applyPicks}). In offer mode it lists only the new features of an update, none picked;
 * whatever is left off is never offered again.
 * <p>
 * Rows are laid out when the category, the search or the size changes and only the ones in view are drawn.
 */
public class ChangeFeaturesScreen extends Screen implements MenuThemedScreen {

    private static final String ALL = "All";
    private static final String INSTALLED = "Installed";
    private static final String CHANGES = "Changes";
    private static final String READY = "Ready: restart the game to get your features.";
    private static final String KEPT = "Ready: you keep the features you have now.";
    private static final int PAD = 8;
    private static final int SIDE_W = 106;
    private static final int BOTTOM_H = 50;
    private static final int TEXT_X = 30;
    private static final long TIP_DELAY_MS = 450;

    private enum State {
        NONE(""), INSTALLED("Installed"), ALWAYS("Always included"), NEEDED("Needed"), ADD("Will be added"),
        REMOVE("Will be removed"), CHEAT("Cheat Build only");

        final String label;
        final FormattedCharSequence text;

        State(String label) {
            this.label = label;
            this.text = seq(label);
        }
    }

    /** A drawn line of the list: a feature, or a section label when {@code feature} is null. */
    private record Item(Feature feature, String label, boolean red, int y, int h, List<FormattedCharSequence> name,
                        List<FormattedCharSequence> text) {
    }

    private record Side(String key, FormattedCharSequence name, FormattedCharSequence count, int countW) {
    }

    private final Screen parent;
    private final boolean offer;
    private final boolean legitJar = !"cheat".equals(BuildInfo.variant());
    private final Set<String> picked = new LinkedHashSet<>();
    private boolean cheat = "cheat".equals(FeaturePicks.variant());
    private FeatureList list;
    private List<Feature> features = List.of();
    private MenuSearch.TextIndex index;

    private String category = ALL;
    private String query = "";
    private List<Item> items = List.of();
    private List<Side> sides = List.of();
    private int contentH;
    private int scroll;
    private final DragScrollbar bar = new DragScrollbar(6);

    private Map<String, State> states = Map.of();
    private final Map<String, String> neededBy = new HashMap<>();
    private int adds;
    private int removes;
    private String status = "";
    private boolean busy;
    private long shownMegabytes;

    private String countText = "";
    private boolean anyChange;
    private List<FormattedCharSequence> statusLines = List.of();
    private boolean statusCut;
    private int statusColor;

    private ThemedEditBox search;
    private SettingsButtonWidget apply;
    private SettingsButtonWidget back;
    private int panelX;
    private int panelY;
    private int panelW;
    private int panelH;
    private int listX;
    private int listY;
    private int listW;
    private int listH;
    private int sideY;
    private int sideRow;

    private Feature hovered;
    private long hoveredSince;
    private List<FormattedCharSequence> tip;

    private ChangeFeaturesScreen(Screen parent, boolean offer) {
        super(Component.literal(offer ? "New features" : "Add More Modules"));
        this.parent = parent;
        this.offer = offer;
        if (!offer) {
            picked.addAll(FeaturePicks.wanted());
        }
    }

    /** Add or remove features of this picked jar. */
    public static ChangeFeaturesScreen open(Screen parent) {
        return new ChangeFeaturesScreen(parent, false);
    }

    /** The new features an update offered. */
    static ChangeFeaturesScreen offer(Screen parent) {
        return new ChangeFeaturesScreen(parent, true);
    }

    private static FormattedCharSequence seq(String s) {
        return Component.literal(s).getVisualOrderText();
    }

    // ---- data --------------------------------------------------------------------------------------------------

    private void loaded(FeatureList l) {
        list = l;
        features = new ArrayList<>();
        if (offer) {
            FeaturePicks.offered().forEach((id, name) -> {
                Feature known = l.get(id);
                features.add(known != null ? known : FeatureList.unknown(id, name));
            });
        } else {
            features.addAll(l.listed());
            if (features.isEmpty()) {
                status = "This jar carries no feature list: build it again on the website.";
            }
        }
        index = new MenuSearch.TextIndex();
        for (Feature f : features) {
            index.add(f.name(), f.blurb() + " " + String.join(" ", f.parts()) + " " + String.join(" ", f.cheatParts()) + " " + f.id());
        }
        refresh();
        if (search != null) {
            layout();
        }
    }

    /** The features the next jar will hold and use: the pick, what it needs, and no cheat feature in a legit jar. */
    private Set<String> next() {
        Set<String> out = list.closure(offer ? withWanted() : picked);
        if (!cheat) {
            features.stream().filter(Feature::cheatOnly).forEach(f -> out.remove(f.id()));
        }
        return out;
    }

    private List<String> withWanted() {
        Set<String> ids = new LinkedHashSet<>(FeaturePicks.wanted());
        ids.addAll(picked);
        return new ArrayList<>(ids);
    }

    /** Works out every row's state and the counts after a click. */
    private void refresh() {
        Set<String> next = next();
        neededBy.clear();
        for (Feature f : features) {
            if (picked.contains(f.id()) && next.contains(f.id())) {
                for (String dep : list.closure(List.of(f.id()))) {
                    if (!dep.equals(f.id())) {
                        neededBy.putIfAbsent(dep, f.name());
                    }
                }
            }
        }
        Map<String, State> now = new HashMap<>();
        adds = 0;
        removes = 0;
        for (Feature f : features) {
            boolean in = next.contains(f.id());
            State s;
            if (f.always()) {
                s = State.ALWAYS;
            } else if (f.cheatOnly() && !cheat) {
                s = State.CHEAT;
            } else if (in && !f.installed()) {
                s = State.ADD;
                adds++;
            } else if (!in && f.installed()) {
                s = State.REMOVE;
                removes++;
            } else {
                s = !in ? State.NONE : picked.contains(f.id()) ? State.INSTALLED : State.NEEDED;
            }
            now.put(f.id(), s);
        }
        states = now;
        tip = null;
        relabel();
        buildSides();
    }

    /** The bottom bar's texts and buttons. */
    private void relabel() {
        boolean switching = legitJar && cheat;
        anyChange = adds + removes > 0 || switching;
        List<String> parts = new ArrayList<>();
        if (adds > 0) {
            parts.add(adds + " to add");
        }
        if (removes > 0) {
            parts.add(removes + " to remove");
        }
        if (switching) {
            parts.add("Cheat Build");
        }
        countText = parts.isEmpty() ? "No changes" : String.join(", ", parts);
        if (search == null && !offer || panelW == 0) {
            return;
        }
        boolean waiting = !offer && list != null && AutoUpdateFeature.applied() != null && !differsFromStaged();
        String line = !status.isEmpty() ? status : offer ? "Pick the ones to add; the rest are not offered again."
                : waiting ? anyChange ? READY : KEPT : "Changes take effect after a restart.";
        List<FormattedCharSequence> all = this.font.split(Component.literal(line), panelW - 2 * PAD - 4);
        // a long message takes the count's line too
        statusCut = all.size() > 2;
        statusLines = statusCut ? all.subList(0, 2) : all;
        statusColor = line.startsWith("Ready") ? ScreenChrome.good() : status.startsWith("Could not") ? ScreenChrome.bad() : MenuStyle.DIM;
        if (apply != null) {
            apply.active = !busy && list != null && (offer ? adds > 0 : !features.isEmpty() && differsFromStaged());
        }
        if (back != null) {
            back.setMessage(Component.literal(offer ? "Skip" : anyChange && differsFromStaged() ? "Cancel" : "Back"));
        }
    }

    /** Whether Apply would do anything: against the jar already waiting for the restart, else against the running one. */
    private boolean differsFromStaged() {
        AutoUpdateFeature.Applied waiting = AutoUpdateFeature.applied();
        if (waiting == null) {
            return anyChange;
        }
        boolean waitingCheat = "cheat".equals(waiting.variant());
        Set<String> then = list.closure(waiting.ids());
        Set<String> now = next();
        return waitingCheat != cheat || features.stream().anyMatch(f -> (waitingCheat || !f.cheatOnly())
                && then.contains(f.id()) != now.contains(f.id()));
    }

    private void buildSides() {
        if (offer) {
            return;
        }
        List<Side> out = new ArrayList<>();
        out.add(side(ALL, (int) features.stream().filter(Feature::installed).count(), features.size()));
        out.add(side(INSTALLED, (int) features.stream().filter(Feature::installed).count(), -1));
        out.add(side(CHANGES, adds + removes, -1));
        for (String c : ModuleSet.CATEGORIES) {
            List<Feature> in = features.stream().filter(f -> f.category().equals(c)).toList();
            if (!in.isEmpty()) {
                out.add(side(c, (int) in.stream().filter(Feature::installed).count(), in.size()));
            }
        }
        sides = out;
    }

    private static Side side(String key, int have, int of) {
        String count = of < 0 ? String.valueOf(have) : have + "/" + of;
        return new Side(key, seq(key), seq(count), MenuStyle.font().width(count));
    }

    private boolean shows(Feature f) {
        return switch (category) {
            case ALL -> true;
            case INSTALLED -> f.installed();
            case CHANGES -> states.get(f.id()) == State.ADD || states.get(f.id()) == State.REMOVE;
            default -> f.category().equals(category);
        };
    }

    // ---- layout ------------------------------------------------------------------------------------------------

    @Override
    protected void init() {
        panelW = Math.min(this.width - 8, 660);
        panelH = Math.min(this.height - 12, 450);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        int top = panelY + 32;
        int bottom = panelY + panelH - BOTTOM_H;
        listX = panelX + PAD + (offer ? 0 : SIDE_W + 6);
        listW = panelX + panelW - PAD - listX;
        listY = top + (offer ? 0 : 22);
        listH = bottom - 4 - listY;
        sideY = top;
        if (!offer) {
            search = new ThemedEditBox(this.font, listX, top, listW, 18, Component.literal("Search features")).hint("Search all features").hintWhileFocused();
            search.setMaxLength(64);
            search.setValue(query);
            search.setResponder(s -> {
                if (!s.trim().equals(query)) {
                    query = s.trim();
                    scroll = 0;
                    layout();
                }
            });
            addRenderableWidget(search);
            setInitialFocus(search);
        }
        buttons(panelY + panelH - 24);
        FeatureList.load().thenAccept(l -> {
            if (list == null) {
                // done already: this runs here and now; else on the client thread once read
                if (Minecraft.getInstance().isSameThread()) {
                    loaded(l);
                } else {
                    Minecraft.getInstance().execute(() -> loaded(l));
                }
            }
        });
        if (list != null) {
            relabel();
            layout();
        }
    }

    private void buttons(int y) {
        int gap = 6;
        boolean withCheat = legitJar && !offer;
        int bw = Math.min(120, (panelW - 2 * PAD - 2 * gap) / 3);
        int right = panelX + panelW - PAD;
        apply = addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(offer ? "Add Picked" : "Apply"),
                b -> {
                    if (offer) {
                        answer(true);
                    } else {
                        apply(new ArrayList<>(picked));
                    }
                }).bounds(right - bw, y, bw, 18).build(), offer ? "Adds the picked features. They are there after a restart."
                : "Gets a jar with exactly these features. It replaces the running one when you close the game."));
        back = addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(offer ? "Skip" : "Back"), b -> onClose())
                .bounds(right - 2 * bw - gap, y, bw, 18).build(), offer ? "Adds none of them and does not ask again."
                : "Goes back. Changes you did not apply are dropped."));
        if (withCheat) {
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(cheatLabel(), b -> {
                cheat = !cheat;
                b.setMessage(cheatLabel());
                changed();
                layout();
            }).bounds(panelX + PAD, y, bw, 18).build(),
                    "ON gets you the cheat build of the mod, with the same features plus the red ones here. They can get you banned."));
        }
    }

    private Component cheatLabel() {
        return Component.literal("Cheat Build: " + (cheat ? "§aON" : "§cOFF"));
    }

    /** Lays the list out for the category or the search, keeping the scroll position where it fits. */
    private void layout() {
        if (list == null) {
            return;
        }
        List<Item> out = new ArrayList<>();
        int y = 0;
        if (!query.isEmpty()) {
            for (int i : index.search(query)) {
                y = addRow(out, features.get(i), y, true);
            }
        } else {
            String section = null;
            for (Feature f : features) {
                if (!shows(f)) {
                    continue;
                }
                boolean oneCategory = f.category().equals(category);
                String key = f.category() + f.cheatOnly();
                if (!key.equals(section) && !offer) {
                    if (f.cheatOnly()) {
                        y = addHeader(out, oneCategory ? "Cheat" : f.category() + " Cheat", true, y);
                    } else if (!oneCategory) {
                        y = addHeader(out, f.category(), false, y);
                    }
                }
                section = key;
                y = addRow(out, f, y, false);
            }
        }
        items = out;
        contentH = y;
        sideRow = sides.isEmpty() ? 0 : Math.min(20, (panelY + panelH - BOTTOM_H - 4 - sideY) / sides.size());
        scrollTo(scroll);
    }

    private static int addHeader(List<Item> out, String label, boolean red, int y) {
        out.add(new Item(null, label, red, y, 18, List.of(), List.of()));
        return y + 18;
    }

    private int addRow(List<Item> out, Feature f, int y, boolean found) {
        int w = listW - TEXT_X - 14;
        int stateW = MenuStyle.font().width(State.CHEAT.label) + 6;
        Component name = Component.literal(f.name());
        if (found) {
            name = Component.empty().append(name).append(Component.literal("  " + f.category() + (f.cheatOnly() ? " Cheat" : ""))
                    .withColor((f.cheatOnly() ? MenuStyle.RED : ScreenChrome.readable(MenuStyle.DIM2)) & 0xFFFFFF));
        }
        List<FormattedCharSequence> names = this.font.split(name, w - stateW);
        List<FormattedCharSequence> text = f.blurb().isEmpty() ? List.of() : this.font.split(Component.literal(f.blurb()), w);
        int h = 9 + 10 * (names.size() + text.size());
        out.add(new Item(f, null, f.cheatOnly(), y, h, names, text));
        return y + h;
    }

    private void scrollTo(int to) {
        scroll = Math.max(0, Math.min(to, contentH - listH));
    }

    // ---- actions -----------------------------------------------------------------------------------------------

    private void toggle(Feature f) {
        State s = states.get(f.id());
        if (busy) {
            return;
        }
        ModScreen.clickSound();
        if (s == State.ALWAYS) {
            say(f.name() + " is part of every jar.");
        } else if (s == State.CHEAT) {
            say("Turn on Cheat Build below to add " + f.name() + ".");
        } else if (picked.contains(f.id())) {
            picked.remove(f.id());
            changed();
            if (neededBy.containsKey(f.id())) {
                say(f.name() + " stays: " + neededBy.get(f.id()) + " needs it.");
            }
        } else if (neededBy.containsKey(f.id())) {
            say(neededBy.get(f.id()) + " needs " + f.name() + ". Take that one out first.");
        } else {
            picked.add(f.id());
            changed();
        }
    }

    private void say(String text) {
        status = text;
        relabel();
    }

    private void changed() {
        status = "";
        refresh();
    }

    private void answer(boolean add) {
        Set<String> taken = add ? Set.copyOf(picked) : Set.of();
        List<String> ids = withWanted();
        FeaturePicks.answered(taken);
        if (taken.isEmpty()) {
            onClose();
            return;
        }
        apply(ids);
    }

    private void apply(List<String> ids) {
        String variant = cheat ? "cheat" : BuildInfo.variant();
        if (!cheat) {
            // a legit jar has no such module; the ones this jar already carries stay in its pick
            ids.removeIf(id -> list.get(id) != null && list.get(id).cheatOnly() && !Modules.installed(id));
        }
        busy = true;
        shownMegabytes = 0;
        status = "Building your jar...";
        if (!AutoUpdateFeature.applyPicks(ids, variant, this::done)) {
            busy = false;
            status = "Could not start: Auto Update is busy. Try again in a moment.";
        }
        relabel();
    }

    private void done(AutoUpdater.Outcome o) {
        busy = false;
        String problem = null;
        status = switch (o.status()) {
            case STAGED, ALREADY_STAGED -> (problem = AutoUpdateFeature.installProblem()) != null
                    ? "Could not install it: " + problem
                    : anyChange ? READY
                    : KEPT;
            case UP_TO_DATE -> "Nothing to change.";
            default -> "Could not change features: " + AutoUpdater.plain(o) + ". Nothing was changed; Apply tries again.";
        };
        relabel();
    }

    @Override
    public void onClose() {
        if (offer && !FeaturePicks.offered().isEmpty()) {
            FeaturePicks.answered(Set.of());
        }
        McCompat.setScreen(this.minecraft, parent);
    }

    // ---- input -------------------------------------------------------------------------------------------------

    private Item itemAt(double mx, double my) {
        if (mx < listX || mx >= listX + listW - 8 || my < listY + 1 || my >= listY + listH - 1) {
            return null;
        }
        int y = (int) my - listY + scroll;
        for (Item i : items) {
            if (y >= i.y() && y < i.y() + i.h()) {
                return i.feature() == null ? null : i;
            }
        }
        return null;
    }

    private Side sideAt(double mx, double my) {
        if (sides.isEmpty() || mx < panelX + PAD || mx >= panelX + PAD + SIDE_W || my < sideY) {
            return null;
        }
        int i = (int) (my - sideY) / Math.max(1, sideRow);
        return i < sides.size() ? sides.get(i) : null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
            if (bar.press(event.x(), event.y())) {
                scrollTo(bar.value());
                return true;
            }
            Item row = itemAt(event.x(), event.y());
            if (row != null) {
                toggle(row.feature());
                return true;
            }
            Side side = sideAt(event.x(), event.y());
            if (side != null) {
                ModScreen.clickSound();
                category = side.key();
                query = "";
                search.setValue("");
                scroll = 0;
                layout();
                return true;
            }
        }
        boolean hit = super.mouseClicked(event, doubleClick);
        if (search != null) {
            setFocused(search); // typing goes on searching after any click
        }
        return hit;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (bar.drag(event.y())) {
            scrollTo(bar.value());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        return bar.release() || super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scrollTo(scroll - (int) Math.round(scrollY * 28));
        return true;
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    @Override
    public String themeId() {
        return UpdatedScreen.THEME_ID;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(g, this.width, this.height);
        ScreenChrome.frame(g, panelX, panelY, panelW, panelH);
        ScreenChrome.header(g, panelX, panelY, panelW, offer ? "New features in this update" : "Add More Modules");
        if (busy) {
            long mb = AutoUpdater.downloaded >> 20;
            if (mb != shownMegabytes) {
                shownMegabytes = mb;
                status = mb == 0 ? "Building your jar..." : "Building your jar... " + mb + " MB downloaded";
                relabel();
            }
        }
        drawSides(g, mouseX, mouseY);
        drawList(g, mouseX, mouseY);
        int y = panelY + panelH - BOTTOM_H;
        ScreenChrome.separator(g, panelX + PAD, panelX + panelW - PAD, y);
        int ty = y + 4;
        if (statusLines.size() < 2) {
            ScreenChrome.text(g, countText, panelX + PAD + 2, ty, anyChange ? MenuStyle.OR : MenuStyle.TXT_SOFT);
            ty += 10;
        }
        for (FormattedCharSequence line : statusLines) {
            ScreenChrome.text(g, line, panelX + PAD + 2, ty, statusColor);
            ty += 10;
        }
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        if (statusCut && mouseY >= y && mouseY < y + 24 && mouseX >= panelX && mouseX < panelX + panelW) {
            ScreenTip.draw(g, this.font, status, mouseX, mouseY, this.width, this.height);
        }
        drawTip(g, mouseX, mouseY);
    }

    private void drawSides(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (sides.isEmpty()) {
            return;
        }
        int x = panelX + PAD;
        Side over = sideAt(mouseX, mouseY);
        GuiRects r = GuiRects.begin(g);
        MenuStyle.well(r, x, sideY, SIDE_W, panelY + panelH - BOTTOM_H - 4 - sideY, MenuStyle.WELL);
        for (int i = 0; i < sides.size(); i++) {
            Side s = sides.get(i);
            ScreenChrome.row(r, x + 1, sideY + 1 + i * sideRow, SIDE_W - 2, sideRow, s == over, lit(s), false);
        }
        r.submit();
        for (int i = 0; i < sides.size(); i++) {
            Side s = sides.get(i);
            int ty = sideY + 1 + i * sideRow + (sideRow - 8) / 2;
            ScreenChrome.text(g, s.name(), x + 7, ty, lit(s) ? MenuStyle.OR : MenuStyle.TXT);
            ScreenChrome.text(g, s.count(), x + SIDE_W - 6 - s.countW(), ty,
                    s.key().equals(CHANGES) && adds + removes > 0 ? MenuStyle.OR : MenuStyle.DIM);
        }
    }

    /** A search looks through everything, so it lights All. */
    private boolean lit(Side s) {
        return s.key().equals(query.isEmpty() ? category : ALL);
    }

    private void drawList(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        ScreenChrome.well(g, listX, listY, listW, listH);
        bar.frame(mouseX, mouseY);
        if (items.isEmpty()) {
            String empty = list == null ? "Reading the feature list..." : features.isEmpty() ? "No feature list."
                    : !query.isEmpty() ? "No feature matches that." : category.equals(CHANGES) ? "No changes yet."
                    : "Nothing here.";
            ScreenChrome.centered(g, empty, listX + listW / 2, listY + listH / 2 - 4, MenuStyle.DIM);
            return;
        }
        Item over = bar.dragging() ? null : itemAt(mouseX, mouseY);
        hover(over == null ? null : over.feature());
        int right = listX + listW - 8;
        g.enableScissor(listX + 1, listY + 1, listX + listW - 1, listY + listH - 1);
        GuiRects r = GuiRects.begin(g);
        for (Item i : items) {
            int y = listY + 1 + i.y() - scroll;
            if (y + i.h() < listY || y > listY + listH || i.feature() == null) {
                continue;
            }
            State s = states.get(i.feature().id());
            boolean on = on(s);
            ScreenChrome.row(r, listX + 1, y, right - listX - 1, i.h(), i == over, false, false);
            if (s == State.ADD || s == State.REMOVE) {
                r.fill(listX + 1, y, listX + 3, y + i.h() - 1, s == State.ADD ? ScreenChrome.good() : ScreenChrome.bad());
            }
            MenuStyle.toggle(r, listX + 6, y + 5, on, i == over && s != State.CHEAT && s != State.ALWAYS);
        }
        r.submit();
        for (Item i : items) {
            int y = listY + 1 + i.y() - scroll;
            if (y + i.h() < listY || y > listY + listH) {
                continue;
            }
            if (i.feature() == null) {
                ScreenChrome.section(g, i.label(), listX + 6, y + 6, right - 4, i.red());
                continue;
            }
            State s = states.get(i.feature().id());
            int ty = y + 5;
            ScreenChrome.text(g, s.text, right - 4 - MenuStyle.font().width(s.text), ty, color(s));
            for (FormattedCharSequence line : i.name()) {
                ScreenChrome.text(g, line, listX + TEXT_X, ty, on(s) ? MenuStyle.TXT_HOVER : MenuStyle.TXT);
                ty += 10;
            }
            for (FormattedCharSequence line : i.text()) {
                ScreenChrome.text(g, line, listX + TEXT_X, ty, MenuStyle.DIM);
                ty += 10;
            }
        }
        g.disableScissor();
        bar.draw(g, 0, listX + listW - 1, listY + 1, listH - 2, scroll, contentH, listH);
    }

    private static boolean on(State s) {
        return s == State.INSTALLED || s == State.ADD || s == State.ALWAYS || s == State.NEEDED;
    }

    private static int color(State s) {
        return switch (s) {
            case ADD, INSTALLED -> ScreenChrome.good();
            case REMOVE -> ScreenChrome.bad();
            case CHEAT -> MenuStyle.RED;
            default -> MenuStyle.DIM;
        };
    }

    // ---- hover text: only for a feature with more to say than its row -------------------------------------------

    private void hover(Feature f) {
        if (f != hovered) {
            hovered = f;
            hoveredSince = System.currentTimeMillis();
            tip = null;
        }
    }

    private void drawTip(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (hovered == null || System.currentTimeMillis() - hoveredSince < TIP_DELAY_MS) {
            return;
        }
        if (tip == null) {
            tip = tipLines(hovered);
        }
        if (!tip.isEmpty()) {
            ScreenChrome.tooltipNear(g, tip, mouseX, mouseY, this.width, this.height);
        }
    }

    private List<FormattedCharSequence> tipLines(Feature f) {
        List<String> say = new ArrayList<>();
        if (f.parts().size() > 1 || f.parts().size() == 1 && !f.parts().get(0).equals(f.name())) {
            say.add("Includes: " + String.join(", ", f.parts()));
        }
        if (!f.cheatParts().isEmpty() && !(f.cheatParts().size() == 1 && f.cheatParts().get(0).equals(f.name()))) {
            say.add((f.cheatOnly() ? "Includes: " : "In the Cheat Build also: ") + String.join(", ", f.cheatParts()));
        }
        List<String> needs = list.closure(List.of(f.id())).stream().map(list::get)
                .filter(d -> d != null && d.listed() && !d.always() && !d.id().equals(f.id())).map(Feature::name).toList();
        if (!needs.isEmpty()) {
            say.add("Comes with: " + String.join(", ", needs));
        }
        if (neededBy.containsKey(f.id())) {
            say.add("Needed by " + neededBy.get(f.id()) + ".");
        }
        List<FormattedCharSequence> out = new ArrayList<>();
        say.forEach(s -> out.addAll(this.font.split(Component.literal(s), 200)));
        return out;
    }

    // ---- testkit -----------------------------------------------------------------------------------------------

    /** Every listed id in order, picked ones marked with "+". */
    public String rowsForTest() {
        ready();
        StringBuilder sb = new StringBuilder();
        for (Feature f : features) {
            sb.append(sb.length() == 0 ? "" : ",").append(picked.contains(f.id()) || f.always() ? "+" : "").append(f.id());
        }
        return sb.toString();
    }

    private void ready() {
        FeatureList l = FeatureList.load().join();
        if (list == null) {
            loaded(l);
        }
    }

    /** The rows the list shows now, in order. */
    public List<String> shownForTest() {
        ready();
        return items.stream().filter(i -> i.feature() != null).map(i -> i.feature().id()).toList();
    }

    /** What row {@code id} says at its right, "" for a feature that is not in the jar. */
    public String stateForTest(String id) {
        ready();
        return states.containsKey(id) ? states.get(id).label : null;
    }

    /** The middle of row {@code id} scrolled into view, for a real click; null when it is not listed. */
    public int[] rowForTest(String id) {
        ready();
        for (Item i : items) {
            if (i.feature() != null && i.feature().id().equals(id)) {
                scrollTo(i.y() - (listH - i.h()) / 2);
                return new int[]{listX + 60, listY + 1 + i.y() - scroll + i.h() / 2};
            }
        }
        return null;
    }

    public int scrollForTest() {
        return scroll;
    }

    public String countForTest() {
        return countText;
    }

    public boolean canApplyForTest() {
        return apply != null && apply.active;
    }

    /** Picks or drops one id, whatever its row says. */
    public void setForTest(String id, boolean on) {
        ready();
        if (on) {
            picked.add(id);
        } else {
            picked.remove(id);
        }
        changed();
    }

    public void applyForTest() {
        ready();
        apply(new ArrayList<>(picked));
    }

    public String statusForTest() {
        return status;
    }
}
