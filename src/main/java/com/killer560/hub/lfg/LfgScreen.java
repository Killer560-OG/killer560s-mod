package com.killer560.hub.lfg;

import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.MenuThemedScreen;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.partyfinder.PartyFinderStatsApi;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The Custom Party Finder menu ({@code /pf}): a start screen to pick the activity, then its listings with search, filters
 * and sort (kept in {@link LfgConfig}), Join, Back and a Create page starting from what he last used there. Join requests
 * on his own listing show on both screens; Accept only on one that meets his requirements, a rejected one says why.
 */
public class LfgScreen extends Screen implements MenuThemedScreen {

    private static final int ROW_H = 24;
    private static final int INBOX_ROW_H = 20;
    private static final int INBOX_ROWS = 3;

    private final Screen parent;
    /** null: the start screen. */
    private LfgCategory tab;
    private boolean creating = false;
    private int page = 0;
    private int seenVersion = -1;
    /** Only the rows were refreshed (he was typing or picking): the rest still needs a rebuild. */
    private boolean stale;
    private String message = "";
    private String query = "";

    private int panelX, panelY, panelW, panelH;
    private int listX, listY, listW, listH;
    private int inboxY;
    private List<LfgListing> shown = List.of();
    private List<LfgFeature.InboxRow> inboxShown = List.of();
    private final List<AbstractWidget> rowWidgets = new ArrayList<>();
    private EditBox searchBox;

    /** The Create page's boxes, read when List Party is pressed. */
    private final Map<String, EditBox> reqBoxes = new LinkedHashMap<>();
    private com.killer560.hub.gui.CommitEditBox noteBox;
    private com.killer560.hub.gui.CommitEditBox activityBox;
    /** The player's own stats, which fill the Create form's requirements; statsPending while they have not arrived yet. */
    private PartyFinderStatsApi.PlayerStats ownStats;
    private boolean statsPending = false;
    /** The header's top-right text as last drawn (null before the first frame); read by the testkit. */
    private String lastHeaderRight;

    /** The start screen. */
    public LfgScreen(Screen parent) {
        this(parent, null);
    }

    /** Straight into one activity (null: the start screen). */
    public LfgScreen(Screen parent, LfgCategory tab) {
        super(Component.literal("Custom Party Finder"));
        this.parent = parent;
        this.tab = tab;
    }

    @Override
    protected void init() {
        panelW = Math.min(this.width - 20, Math.max(340, Math.min((int) (this.width * 0.75), 560)));
        panelH = Math.min(this.height - 20, Math.max(220, Math.min((int) (this.height * 0.85), 420)));
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        LfgFeature.setScreen(true, tab);
        seenVersion = LfgFeature.version();
        stale = false;
        DropdownWidget.closeAll(); // a rebuilt screen never keeps the old widgets' list open
        rowWidgets.clear();
        searchBox = null;

        listX = panelX + 6;
        listW = panelW - 12;
        int topY = panelY + 28;
        int rightX = panelX + panelW - 6;
        boolean listed = LfgFeature.isListed();
        if (listed) {
            creating = false; // Create comes back only once the listing is taken down
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("§cUnlist"), btn -> {
                LfgFeature.unlist("unlisted");
                rebuildWidgets();
            }).bounds(rightX - 64, topY, 64, 18).build(), "Takes your party listing down, so nobody else sees it or can ask to join."));
        }
        boolean inbox = listed && !creating;
        int bottom = panelY + panelH - 18;
        inboxY = inbox ? bottom - (14 + INBOX_ROWS * INBOX_ROW_H) : bottom;

        if (tab == null) {
            buildStart(topY);
            listY = topY + 22;
            listH = Math.max(ROW_H, inboxY - 4 - listY);
            if (inbox) {
                buildInbox();
            }
            return;
        }

        addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("< Back"), btn -> {
            tab = null;
            creating = false;
            page = 0;
            query = "";
            message = "";
            rebuildWidgets();
        }).bounds(panelX + 6, topY, 54, 18).build(), "Goes back to the list of categories."));
        if (!listed) {
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(creating ? "< Listings" : "Create"), btn -> {
                creating = !creating;
                message = creating ? "New " + tab.label + " listing - it starts from what you used last." : "";
                rebuildWidgets();
            }).bounds(rightX - 64, topY, 64, 18).build(), creating ? "Goes back to the parties listed in this category."
                    : "Opens the form to list your own party in this category."));
        }
        if (!creating) {
            // Between Back and the right-hand button, so it overlaps neither.
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Refresh"), btn -> LfgFeature.refreshNow())
                    .bounds(panelX + 64, topY, 58, 18).build(), "Loads the newest party listings now instead of waiting for the next update."));
        }

        if (creating) {
            listY = topY + 24;
            listH = Math.max(ROW_H, inboxY - 4 - listY);
            buildCreate();
            return;
        }
        int filterY = topY + 22;
        buildFilters(filterY);
        listY = filterY + 22;
        listH = Math.max(ROW_H, inboxY - 4 - listY - 20);
        buildList();
        if (inbox) {
            buildInbox();
        }
    }

    private void buildStart(int topY) {
        LfgCategory[] cats = LfgCategory.values();
        int cols = 2;
        int bw = Math.min(160, (listW - 12) / cols);
        int bh = 28;
        int gridW = cols * bw + (cols - 1) * 8;
        int x0 = panelX + (panelW - gridW) / 2;
        int y0 = topY + 30;
        for (int i = 0; i < cats.length; i++) {
            LfgCategory c = cats[i];
            int bx = x0 + (i % cols) * (bw + 8);
            int by = y0 + (i / cols) * (bh + 8);
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(c.label), btn -> openTab(c))
                    .bounds(bx, by, bw, bh).build(), "Shows the parties other mod users listed for " + c.label + ", and lets you list your own."));
        }
    }

    private void openTab(LfgCategory c) {
        tab = c;
        creating = false;
        page = 0;
        query = "";
        message = "";
        LfgConfig cfg = LfgConfig.getInstance();
        cfg.setLastTab(c);
        cfg.save();
        LfgFeature.setScreen(true, c);
        rebuildWidgets();
    }

    private void buildFilters(int y) {
        LfgConfig cfg = LfgConfig.getInstance();
        int searchW = Math.max(90, listW / 3);
        searchBox = new ThemedEditBox(this.font, listX, y, searchW, 18, Component.literal("Search")).hint("Search name, activity, note");
        searchBox.setMaxLength(40);
        searchBox.setValue(query);
        searchBox.setResponder(text -> {
            query = text;
            page = 0;
            refreshList();
        });
        addRenderableWidget(ScreenTip.tip(searchBox, "Filters the listings to those whose leader, activity or note contains what you type."));
        boolean floors = tab.activities.size() > 1;
        int n = floors ? 3 : 2;
        int x = listX + searchW + 4;
        int w = (listX + listW - x - (n - 1) * 4) / n;
        // Drop-downs he picks from, not buttons that step.
        if (floors) {
            List<DropdownWidget.Option<String>> options = new ArrayList<>();
            options.add(new DropdownWidget.Option<>("", "Any floor", "Floor: any"));
            for (String a : tab.activities) {
                options.add(new DropdownWidget.Option<>(a, a, "Floor: " + a));
            }
            addRenderableWidget(ScreenTip.tip(DropdownWidget.of(x, y, w, 18, options, cfg.getActivityFilter(tab), next -> {
                cfg.setActivityFilter(tab, next);
                cfg.save();
                filtersChanged();
            }).within(this.width, this.height), "Shows only parties for the floor you pick, or every floor."));
            x += w + 4;
        }
        addRenderableWidget(ScreenTip.tip(DropdownWidget.of(x, y, w, 18, List.of(
                new DropdownWidget.Option<>(false, "Show: all parties", "All parties"),
                new DropdownWidget.Option<>(true, "Show: only parties that meet my requirements", "Reqs I meet")),
                cfg.isMeetsOnly(), next -> {
                    cfg.setMeetsOnly(next);
                    cfg.save();
                    filtersChanged();
                }).within(this.width, this.height), "Shows every party, or only parties whose requirements your stats meet."));
        x += w + 4;
        List<DropdownWidget.Option<LfgFilter.Sort>> sorts = java.util.Arrays.stream(LfgFilter.Sort.values())
                .map(s -> new DropdownWidget.Option<>(s, "Sort: " + s.label, "Sort: " + s.label)).toList();
        addRenderableWidget(ScreenTip.tip(DropdownWidget.of(x, y, listX + listW - x, 18, sorts, cfg.getSort(), next -> {
            cfg.setSort(next);
            cfg.save();
            filtersChanged();
        }).within(this.width, this.height), "The order the listings are shown in."));
    }

    private void filtersChanged() {
        page = 0;
        refreshList();
    }

    private int rowsPerPage() {
        return Math.max(1, listH / ROW_H);
    }

    /** The listings this page shows after search, filters and sort. */
    private List<LfgListing> filtered() {
        LfgConfig cfg = LfgConfig.getInstance();
        return LfgFilter.apply(LfgFeature.listings(tab), query, cfg.getActivityFilter(tab), cfg.isMeetsOnly(),
                cfg.getSort(), selfName());
    }

    /** Rebuilds only the rows (so the search box keeps its focus while he types). */
    private void refreshList() {
        rowWidgets.forEach(this::removeWidget);
        rowWidgets.clear();
        buildList();
    }

    private <T extends AbstractWidget> T addRow(T w) {
        rowWidgets.add(w);
        return addRenderableWidget(w);
    }

    private void buildList() {
        List<LfgListing> all = filtered();
        int per = rowsPerPage();
        int pages = Math.max(1, (all.size() + per - 1) / per);
        page = Math.max(0, Math.min(page, pages - 1));
        shown = all.subList(Math.min(all.size(), page * per), Math.min(all.size(), (page + 1) * per));
        String self = selfName() == null ? "" : selfName();
        for (int i = 0; i < shown.size(); i++) {
            LfgListing l = shown.get(i);
            int rowY = listY + i * ROW_H;
            String state = LfgFeature.myRequestStateFor(l.id());
            String label;
            boolean active = false;
            if (l.leader().equalsIgnoreCase(self)) {
                label = "§7You";
            } else if ("accepted".equals(state)) {
                label = "§aAccepted";
            } else if ("declined".equals(state)) {
                label = "§cDeclined";
            } else if (state != null) {
                label = "§7Asked";
            } else {
                label = "Join";
                active = true;
            }
            boolean clickable = active;
            addRow(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(label), btn -> {
                if (!clickable) {
                    return;
                }
                String refused = LfgFeature.requestJoin(l);
                message = refused == null ? "Asked " + l.leader() + " to join." : refused;
                rebuildWidgets();
            }).bounds(listX + listW - 66, rowY + 3, 60, 18).build(), clickable ? "Asks this party's leader to invite you."
                    : "Your request to this party: Asked is waiting, Accepted or Declined is the leader's answer."));
        }
        int barY = listY + listH + 2;
        if (page > 0) {
            addRow(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("< Prev"), btn -> {
                page--;
                refreshList();
            }).bounds(listX, barY, 54, 16).build(), "Shows the previous page of listings."));
        }
        if (page < pages - 1) {
            addRow(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("Next >"), btn -> {
                page++;
                refreshList();
            }).bounds(listX + listW - 54, barY, 54, 16).build(), "Shows the next page of listings."));
        }
    }

    private void buildInbox() {
        List<LfgFeature.InboxRow> all = LfgFeature.inboxRows();
        inboxShown = all.subList(0, Math.min(INBOX_ROWS, all.size()));
        for (int i = 0; i < inboxShown.size(); i++) {
            LfgFeature.InboxRow row = inboxShown.get(i);
            LfgListing.Request r = row.request();
            int rowY = inboxY + 14 + i * INBOX_ROW_H;
            if (row.verdict() == LfgFeature.Verdict.REJECTED) {
                continue; // already turned away: nothing to click
            }
            if (row.verdict() == LfgFeature.Verdict.OK) {
                addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("§aAccept"), btn -> {
                    String refused = LfgFeature.accept(r.id());
                    message = refused == null ? "Invited " + r.joiner() + "." : refused;
                    rebuildWidgets();
                }).bounds(listX + listW - 124, rowY + 1, 58, 18).build(), "Invites this player to your party."));
            }
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("§cDecline"), btn -> {
                LfgFeature.decline(r.id());
                rebuildWidgets();
            }).bounds(listX + listW - 62, rowY + 1, 58, 18).build(), "Turns down this player's request to join."));
        }
    }

    private void buildCreate() {
        LfgConfig cfg = LfgConfig.getInstance();
        LfgConfig.Draft d = cfg.draft(tab);
        int colW = (listW - 8) / 2;
        String self = selfName();
        ownStats = self == null ? null : PartyFinderStatsApi.get(self);
        statsPending = self != null && ownStats == null;
        if (statsPending) {
            PartyFinderStatsApi.requestHot(List.of(self)); // the form fills itself in tick() once they arrive
        }
        int y = listY + 4;
        activityBox = null;
        if (tab == LfgCategory.MISC) {
            activityBox = new ThemedEditBox(this.font, listX, y, colW, 18, Component.literal("Activity")).hint("Activity, e.g. Slayer");
            activityBox.setMaxLength(24);
            activityBox.setValue(d.activity);
            activityBox.appliesOnFinish(this::saveDraft);
            addRenderableWidget(ScreenTip.tip(activityBox, "What your party is doing, shown on your listing. Up to 24 characters."));
        } else {
            List<DropdownWidget.Option<String>> acts = tab.activities.stream().map(a -> new DropdownWidget.Option<>(a, a, "Activity: " + a)).toList();
            addRenderableWidget(ScreenTip.tip(DropdownWidget.of(listX, y, colW, 18, acts, d.activity, next -> {
                d.activity = next;
                cfg.save();
                refillPb();
            }).within(this.width, this.height), "The floor or activity your party is for."));
        }
        List<DropdownWidget.Option<Integer>> sizes = java.util.stream.IntStream.rangeClosed(2, tab.maxParty)
                .mapToObj(n -> new DropdownWidget.Option<>(n, n + " players", "Party Size: " + n)).toList();
        addRenderableWidget(ScreenTip.tip(DropdownWidget.of(listX + colW + 8, y, colW, 18, sizes, d.max, next -> {
            d.max = next;
            cfg.save();
        }).within(this.width, this.height), "How many players the party holds, you included."));
        y += 30;
        reqBoxes.clear();
        int i = 0;
        for (LfgCategory.Field f : tab.fields) {
            int bx = listX + (i % 2) * (colW + 8);
            int by = y + (i / 2) * 30;
            boolean pb = f.key().equals(LfgCategory.PB);
            ThemedEditBox box = new ThemedEditBox(this.font, bx, by, colW, 18, Component.literal(f.label()))
                    .hint(pb ? f.label() + " m:ss, at most (blank = none)" : f.label() + " (0 = none)");
            box.setMaxLength(7);
            Integer v = LfgRequirements.ownValue(f.key(), ownStats, d.activity, f.max());
            box.setValue(v == null || v <= 0 ? "" : pb ? LfgRequirements.mmSs(v) : String.valueOf(v));
            addRenderableWidget(ScreenTip.tip(box, pb ? "The slowest personal best a joiner may have on this floor, as m:ss. Blank asks for none."
                    : "The lowest " + f.label() + " a joiner needs. 0 asks for none."));
            box.appliesOnFinish(this::saveDraft);
            reqBoxes.put(f.key(), box);
            i++;
        }
        y += ((tab.fields.size() + 1) / 2) * 30;
        noteBox = new ThemedEditBox(this.font, listX, y, listW, 18, Component.literal("Note"))
                .hint("Note, e.g. requirements in words (80 characters)");
        noteBox.setMaxLength(80);
        noteBox.setValue(d.note);
        noteBox.appliesOnFinish(this::saveDraft);
        addRenderableWidget(ScreenTip.tip(noteBox, "A short note shown on your listing, such as requirements in words. Up to 80 characters."));
        y += 30;
        addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal("§aList Party"), btn -> listParty())
                .bounds(listX, y, colW, 20).build(), "Lists your party with these settings so other mod users can ask to join."));
    }

    /** The PB box follows the floor he picks: his S+ PB on that floor, or blank when he has none. */
    private void refillPb() {
        EditBox pb = reqBoxes.get(LfgCategory.PB);
        if (pb == null) {
            return;
        }
        LfgConfig.Draft d = LfgConfig.getInstance().draft(tab);
        for (LfgCategory.Field f : tab.fields) {
            if (f.key().equals(LfgCategory.PB)) {
                Integer v = LfgRequirements.ownValue(f.key(), ownStats, d.activity, f.max());
                pb.setValue(v == null ? "" : LfgRequirements.mmSs(v));
            }
        }
    }

    /** Enter in a form box: keeps what is typed in the draft (saved to disk), without listing the party. */
    private void saveDraft() {
        if (storeDraft() != null) {
            message = "Saved. Press List Party to list it.";
        }
    }

    private void listParty() {
        Map<String, Integer> reqs = storeDraft();
        if (reqs == null) {
            return;
        }
        LfgConfig.Draft d = LfgConfig.getInstance().draft(tab);
        LfgFeature.list(LfgFeature.spec(tab, d.activity, d.note, reqs, d.max, false));
        creating = false;
        message = "Listing " + tab.label + " " + d.activity + "...";
        rebuildWidgets();
    }

    /** The form into the draft (saved); the requirements that are set, or null when the activity is not valid. */
    private Map<String, Integer> storeDraft() {
        LfgConfig cfg = LfgConfig.getInstance();
        LfgConfig.Draft d = cfg.draft(tab);
        if (activityBox != null) {
            String a = activityBox.getValue().trim();
            if (!LfgCategory.ACTIVITY.matcher(a).matches()) {
                message = "Type what the party is for (letters, numbers, spaces, + and -).";
                return null;
            }
            d.activity = a;
        }
        Map<String, Integer> reqs = new LinkedHashMap<>();
        for (LfgCategory.Field f : tab.fields) {
            EditBox box = reqBoxes.get(f.key());
            String text = box == null ? "" : box.getValue();
            int v;
            if (f.key().equals(LfgCategory.PB)) {
                v = LfgRequirements.parsePb(text);
            } else {
                String digits = text.replaceAll("[^0-9]", "");
                v = digits.isEmpty() ? 0 : Integer.parseInt(digits); // at most 7 characters, so it cannot overflow
            }
            v = Math.max(0, Math.min(f.max(), v));
            d.reqs.put(f.key(), v);
            if (v > 0) {
                reqs.put(f.key(), v);
            }
        }
        d.note = LfgConfig.clampNote(noteBox == null ? "" : noteBox.getValue());
        cfg.save();
        return reqs;
    }

    @Override
    public void tick() {
        super.tick();
        boolean listOpen = DropdownWidget.openOne() != null; // a rebuild would shut the list he is picking from
        if (creating && statsPending && !listOpen && selfName() != null && PartyFinderStatsApi.get(selfName()) != null) {
            rebuildWidgets(); // his stats arrived after the form opened: fill it now
        }
        boolean changed = !creating && LfgFeature.version() != seenVersion;
        if (listOpen || (searchBox != null && searchBox.isFocused())) {
            if (changed) {
                seenVersion = LfgFeature.version();
                stale = true;
                refreshList(); // keep his typing; the rest catches up when he leaves the box
            }
        } else if (changed || stale && !creating) {
            rebuildWidgets();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        ScreenChrome.backdrop(graphics, this.width, this.height);
        ScreenChrome.frame(graphics, panelX, panelY, panelW, panelH);
        ScreenChrome.header(graphics, panelX, panelY, panelW, tab == null ? "Custom Party Finder" : "Custom Party Finder - " + tab.label);
        LfgListing mine = LfgFeature.myListing();
        String right = mine != null ? "Listed: " + mine.category().label + " " + mine.activity() + " " + mine.size() + "/" + mine.max()
                : LfgFeature.isListed() ? "Listing..." : "";
        if (!right.isEmpty()) {
            ScreenChrome.headerRight(graphics, panelX, panelY, panelW, right, MenuStyle.DIM);
        }
        lastHeaderRight = right;

        if (tab == null) {
            ScreenChrome.text(graphics, "Pick an activity to see its parties.", listX + 4, panelY + 34, MenuStyle.DIM);
        } else {
            ScreenChrome.well(graphics, listX - 1, listY - 1, listW + 2, listH + 2);
            if (!creating) {
                drawList(graphics);
            }
        }
        if (LfgFeature.isListed() && !creating) {
            drawInbox(graphics);
        }
        String status = !message.isEmpty() ? message : LfgFeature.status();
        if (!status.isEmpty()) {
            ScreenChrome.text(graphics, this.font.plainSubstrByWidth(status, listW), listX, panelY + panelH - 13, MenuStyle.DIM);
        }
        // Under an open drop-down list nothing else shows as hovered; the list itself draws last, over everything.
        boolean covered = DropdownWidget.coversMouse(mouseX, mouseY);
        super.extractRenderState(graphics, covered ? -1 : mouseX, covered ? -1 : mouseY, partialTick);
        DropdownWidget.extractOpen(graphics, mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return DropdownWidget.clickOpen(event) ? true : super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        return DropdownWidget.keyOpen(event) ? true : super.keyPressed(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return DropdownWidget.scrollOpen(mouseX, mouseY, scrollY) || super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private void drawList(GuiGraphicsExtractor g) {
        if (shown.isEmpty()) {
            boolean any = !LfgFeature.listings(tab).isEmpty();
            ScreenChrome.text(g, any ? "No " + tab.label + " listings match your search or filters."
                    : "No " + tab.label + " listings right now. Create one, or check back soon.", listX + 4, listY + 6, MenuStyle.DIM);
            return;
        }
        int textW = listW - 76;
        for (int i = 0; i < shown.size(); i++) {
            LfgListing l = shown.get(i);
            int y = listY + i * ROW_H;
            String head = (l.verified() ? "§e" : "§7") + l.leader() + " §f" + l.activity() + " §7"
                    + l.size() + "/" + l.max() + (l.source().equals("hypixel") ? " §8(Hypixel PF)" : "");
            ScreenChrome.text(g, this.font.plainSubstrByWidth(head, textW + 40), listX + 4, y + 3, MenuStyle.TXT);
            StringBuilder sub = new StringBuilder();
            LfgRequirements.check(l.category(), l.activity(), l.reqs(), selfName()).forEach(c -> sub.append(c.describe()).append("  "));
            if (!l.note().isEmpty()) {
                sub.append("§7").append(l.note());
            }
            if (sub.length() > 0) {
                ScreenChrome.text(g, this.font.plainSubstrByWidth(sub.toString(), textW + 40), listX + 4, y + 13, MenuStyle.DIM);
            }
        }
    }

    private void drawInbox(GuiGraphicsExtractor g) {
        List<LfgFeature.InboxRow> all = LfgFeature.inboxRows();
        ScreenChrome.text(g, "Join requests (" + all.size() + ")", listX, inboxY + 2, MenuStyle.OR);
        LfgListing mine = LfgFeature.myListing();
        for (int i = 0; i < inboxShown.size(); i++) {
            LfgFeature.InboxRow row = inboxShown.get(i);
            LfgListing.Request r = row.request();
            int y = inboxY + 14 + i * INBOX_ROW_H;
            StringBuilder line = new StringBuilder((r.verified() ? "§e" : "§7") + r.joiner() + "  ");
            if (row.verdict() == LfgFeature.Verdict.REJECTED) {
                line.append("§cRejected - ").append(row.why());
            } else if (mine != null) {
                LfgRequirements.check(mine.category(), mine.activity(), mine.reqs(), r.joiner()).forEach(c -> line.append(c.describe()).append(' '));
            }
            ScreenChrome.text(g, this.font.plainSubstrByWidth(line.toString(), listW - 132), listX + 2, y + 6, MenuStyle.TXT);
        }
    }

    private String selfName() {
        return this.minecraft != null && this.minecraft.player != null ? this.minecraft.player.getGameProfile().name() : null;
    }

    @Override
    public int[] themedPanelBounds() {
        return new int[]{panelX, panelY, panelW, panelH};
    }

    @Override
    public void removed() {
        DropdownWidget.closeAll();
        LfgFeature.setScreen(false, tab);
        super.removed();
    }

    @Override
    public void onClose() {
        LfgFeature.setScreen(false, tab);
        McCompat.setScreen(this.minecraft, parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    /** Test hook: the rows the list shows on this page. */
    public List<LfgListing> shownForTest() {
        return new ArrayList<>(shown);
    }

    /** Test hook: the activity shown, or null on the start screen. */
    public LfgCategory tabForTest() {
        return tab;
    }

    /** Test hook: the text the header's top-right drew last frame ("" when it drew nothing). */
    public String headerRightForTest() {
        return lastHeaderRight;
    }
}
