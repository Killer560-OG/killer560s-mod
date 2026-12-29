package com.killer560.hub.autoupdate;

import com.killer560.hub.autoupdate.FeatureList.Feature;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.MenuSearch;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ModScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.hud.GuiRects;
import com.killer560.hub.modules.Modules;
import com.killer560.hub.modules.pack.ModuleSet;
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
public class ChangeFeaturesScreen extends WindowScreen {

    private static final String ALL = "All";
    private static final String INSTALLED = "Installed";
    private static final String CHANGES = "Changes";
    private static final String READY = "Ready: restart the game to get your features.";
    private static final String KEPT = "Ready: you keep the features you have now.";
    private static final String SEARCH = "Search features";
    private static final int SIDE_W = 106;
    /** From a row's left to its texts, past its switch. */
    private static final int TEXT_X = 32;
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

    private Map<String, State> states = Map.of();
    private final Map<String, String> neededBy = new HashMap<>();
    private int adds;
    private int removes;
    /** What a click or the download has to say; empty for the footer's usual text. */
    private String told = "";
    private boolean busy;
    private long shownMegabytes;

    private String countText = "";
    private boolean anyChange;

    private ThemedEditBox search;
    private SettingsButtonWidget apply;
    private int listX;
    private int listY;
    private int listW;
    private int listH;

    private Feature hovered;
    private long hoveredSince;
    private List<FormattedCharSequence> tip;

    private final RowList categories = new RowList(TEXT_ROW_H) {
        @Override
        protected int size() {
            return sides.size();
        }

        @Override
        protected String empty() {
            return "";
        }

        @Override
        protected boolean selected(int i) {
            return lit(sides.get(i));
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            Side s = sides.get(i);
            ScreenChrome.text(g, s.name(), x + 5, y + 5, lit(s) ? MenuStyle.OR : MenuStyle.TXT);
            ScreenChrome.text(g, s.count(), x + w - 4 - s.countW(), y + 5,
                    s.key().equals(CHANGES) && adds + removes > 0 ? MenuStyle.OR : MenuStyle.DIM);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            if (McInput.button(event) != 0) {
                return false;
            }
            ModScreen.clickSound();
            category = sides.get(i).key();
            query = "";
            fill(SEARCH, "");
            rows.scrollTo(0);
            layout();
            return true;
        }
    };

    private final Page rows = new Page(2) {
        @Override
        protected int drawPage(GuiGraphicsExtractor g, int x, int y, int w) {
            Item over = inside(mouseX, mouseY) ? itemAt(mouseY - y) : null;
            hover(over == null ? null : over.feature());
            if (items.isEmpty()) {
                ScreenChrome.centered(g, nothing(), listX + listW / 2, listY + listH / 2 - 4, MenuStyle.DIM);
                return 0;
            }
            GuiRects r = GuiRects.begin(g);
            for (int n = 0; n < items.size(); n++) {
                Item i = items.get(n);
                int iy = y + i.y();
                if (i.feature() == null || !inView(iy, i.h())) {
                    continue;
                }
                State s = states.get(i.feature().id());
                ScreenChrome.row(r, x, iy, w, i.h(), i == over, false, n % 2 == 1);
                if (s == State.ADD || s == State.REMOVE) {
                    r.fill(x, iy, x + 2, iy + i.h() - 1, s == State.ADD ? ScreenChrome.good() : ScreenChrome.bad());
                }
                MenuStyle.toggle(r, x + 4, iy + 4, on(s), i == over && s != State.CHEAT && s != State.ALWAYS);
            }
            r.submit();
            for (Item i : items) {
                int ty = y + i.y() + 5;
                if (!inView(y + i.y(), i.h())) {
                    continue;
                }
                if (i.feature() == null) {
                    ScreenChrome.section(g, i.label(), x + 4, ty, x + w - 4, i.red());
                    continue;
                }
                State s = states.get(i.feature().id());
                ScreenChrome.text(g, s.text, x + w - 4 - font.width(s.text), ty, color(s));
                for (FormattedCharSequence line : i.name()) {
                    ScreenChrome.text(g, line, x + TEXT_X, ty, on(s) ? MenuStyle.TXT_HOVER : MenuStyle.TXT);
                    ty += 10;
                }
                for (FormattedCharSequence line : i.text()) {
                    ScreenChrome.text(g, line, x + TEXT_X, ty, MenuStyle.DIM);
                    ty += 10;
                }
            }
            return contentH;
        }

        @Override
        protected boolean clickPage(MouseButtonEvent event, int y) {
            Item row = McInput.button(event) == 0 ? itemAt(y) : null;
            if (row != null) {
                toggle(row.feature());
            }
            return row != null;
        }
    };

    private ChangeFeaturesScreen(Screen parent, boolean offer) {
        super(offer ? "New features in this update" : "Add More Modules", parent, 660, 450);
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
                told = "This jar carries no feature list: build it again on the website.";
            }
        }
        index = new MenuSearch.TextIndex();
        for (Feature f : features) {
            index.add(f.name(), f.blurb() + " " + String.join(" ", f.parts()) + " " + String.join(" ", f.cheatParts()) + " " + f.id());
        }
        refresh();
        if (listW > 0) {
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

    /** The header's count, the footer's text and whether Apply would do anything. */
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
        if (apply == null) {
            return;
        }
        boolean waiting = !offer && list != null && AutoUpdateFeature.applied() != null && !differsFromStaged();
        String line = !told.isEmpty() ? told : offer ? "Pick the ones to add; the rest are not offered again."
                : waiting ? anyChange ? READY : KEPT : "Changes take effect after a restart.";
        say(line, line.startsWith("Ready") ? ScreenChrome.good() : told.startsWith("Could not") ? ScreenChrome.bad() : MenuStyle.DIM);
        apply.active = !busy && list != null && (offer ? adds > 0 : !features.isEmpty() && differsFromStaged());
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
    protected String headerNote() {
        return countText;
    }

    @Override
    protected int noteColor() {
        return anyChange ? MenuStyle.OR : MenuStyle.DIM;
    }

    @Override
    protected String backTip() {
        return offer ? "Adds none of them and does not ask again." : "Goes back. Changes you did not apply are dropped.";
    }

    @Override
    protected void build() {
        int foot = footer(CONTROL_H);
        if (inner < 400) {
            footer(8); // beside the buttons the status would have no room
        }
        apply = offer ? primary("Add Picked", "Adds the picked features. They are there after a restart.",
                right - 84, foot, 84, this::addPicked)
                : primary("Apply", "Gets a jar with exactly these features. It replaces the running one when you close the game.",
                right - 84, foot, 84, () -> apply(new ArrayList<>(picked)));
        listX = left;
        listY = top;
        if (offer) {
            button("Skip", backTip(), right - 84 - GAP - 64, foot, 64, this::onClose);
        } else {
            if (legitJar) {
                onOff("Cheat Build", cheat, "ON gets you the cheat build of the mod, with the same features plus the red ones here. They can get you banned.",
                        right - 84 - GAP - 110, foot, 110, () -> {
                            cheat = !cheat;
                            changed();
                            rebuildWidgets();
                        });
            }
            categories.place(left, top, SIDE_W, bottom - top);
            listX += SIDE_W + GAP;
            listY += CONTROL_H + GAP;
            search = bareBox(SEARCH, "Search all features", 64, listX, top, right - listX).hintWhileFocused();
            search.setResponder(s -> {
                if (!s.trim().equals(query)) {
                    query = s.trim();
                    rows.scrollTo(0);
                    layout();
                }
            });
            focus(search);
        }
        listW = right - listX;
        listH = bottom - listY;
        rows.place(listX, listY, listW, listH);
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
        relabel();
        layout();
    }

    /** Lays the list out for the category or the search. */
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
    }

    private static int addHeader(List<Item> out, String label, boolean red, int y) {
        out.add(new Item(null, label, red, y, 18, List.of(), List.of()));
        return y + 18;
    }

    private int addRow(List<Item> out, Feature f, int y, boolean found) {
        int w = listW - TEXT_X - 16;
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

    // ---- actions -----------------------------------------------------------------------------------------------

    private void toggle(Feature f) {
        State s = states.get(f.id());
        if (busy) {
            return;
        }
        ModScreen.clickSound();
        if (s == State.ALWAYS) {
            tell(f.name() + " is part of every jar.");
        } else if (s == State.CHEAT) {
            tell("Turn on Cheat Build below to add " + f.name() + ".");
        } else if (picked.contains(f.id())) {
            picked.remove(f.id());
            changed();
            if (neededBy.containsKey(f.id())) {
                tell(f.name() + " stays: " + neededBy.get(f.id()) + " needs it.");
            }
        } else if (neededBy.containsKey(f.id())) {
            tell(neededBy.get(f.id()) + " needs " + f.name() + ". Take that one out first.");
        } else {
            picked.add(f.id());
            changed();
        }
    }

    private void tell(String text) {
        told = text;
        relabel();
    }

    private void changed() {
        told = "";
        refresh();
    }

    private void addPicked() {
        Set<String> taken = Set.copyOf(picked);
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
        told = "Building your jar...";
        if (!AutoUpdateFeature.applyPicks(ids, variant, this::done)) {
            busy = false;
            told = "Could not start: Auto Update is busy. Try again in a moment.";
        }
        relabel();
    }

    private void done(AutoUpdater.Outcome o) {
        busy = false;
        String problem = null;
        told = switch (o.status()) {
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
        super.onClose();
    }

    // ---- input -------------------------------------------------------------------------------------------------

    /** The feature row {@code y} under the list's top, or null. */
    private Item itemAt(int y) {
        for (Item i : items) {
            if (y >= i.y() && y < i.y() + i.h()) {
                return i.feature() == null ? null : i;
            }
        }
        return null;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        boolean hit = super.mouseClicked(event, doubleClick);
        if (search != null) {
            focus(search); // typing goes on searching after any click
        }
        return hit;
    }

    // ---- drawing -----------------------------------------------------------------------------------------------

    @Override
    public String themeId() {
        return UpdatedScreen.THEME_ID;
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        long mb = AutoUpdater.downloaded >> 20;
        if (busy && mb != shownMegabytes) {
            shownMegabytes = mb;
            tell(mb == 0 ? "Building your jar..." : "Building your jar... " + mb + " MB downloaded");
        }
    }

    /** A search looks through everything, so it lights All. */
    private boolean lit(Side s) {
        return s.key().equals(query.isEmpty() ? category : ALL);
    }

    private String nothing() {
        return list == null ? "Reading the feature list..." : features.isEmpty() ? "No feature list."
                : !query.isEmpty() ? "No feature matches that." : category.equals(CHANGES) ? "No changes yet." : "Nothing here.";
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

    @Override
    protected void drawOver(GuiGraphicsExtractor g, int mouseX, int mouseY) {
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
                rows.scrollTo(i.y() - (listH - i.h()) / 2);
                return new int[]{listX + 60, listY + 2 + i.y() - rows.scrolled() + i.h() / 2};
            }
        }
        return null;
    }

    public int scrollForTest() {
        return rows.scrolled();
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
        return told;
    }
}
