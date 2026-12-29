package com.killer560.hub.lfg;

import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.partyfinder.PartyFinderStatsApi;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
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
public class LfgScreen extends WindowScreen {

    private static final int LISTING_H = 24;
    private static final int INBOX_ROWS = 3;

    /** null: the start screen. */
    private LfgCategory tab;
    private boolean creating = false;
    private int seenVersion = -1;
    private String message = "";

    /** The listings after search, filters and sort. */
    private List<LfgListing> shown = List.of();
    private List<LfgFeature.InboxRow> inbox = List.of();
    private EditBox searchBox;

    /** The Create page's boxes, read when List Party is pressed. */
    private final Map<String, EditBox> reqBoxes = new LinkedHashMap<>();
    private ThemedEditBox noteBox;
    private ThemedEditBox activityBox;
    /** The player's own stats, which fill the Create form's requirements; statsPending while they have not arrived yet. */
    private PartyFinderStatsApi.PlayerStats ownStats;
    private boolean statsPending = false;

    private final RowList list = new RowList(LISTING_H) {
        @Override
        protected int size() {
            return shown.size();
        }

        @Override
        protected String empty() {
            return LfgFeature.listings(tab).isEmpty() ? "No " + tab.label + " listings right now. Create one, or check back soon."
                    : "No " + tab.label + " listings match your search or filters.";
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            addJoin(shown.get(i), x + w - 63, y);
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            LfgListing l = shown.get(i);
            String head = (l.verified() ? "§e" : "§7") + l.leader() + " §f" + l.activity() + " §7"
                    + l.size() + "/" + l.max() + (l.source().equals("hypixel") ? " §8(Hypixel PF)" : "");
            ScreenChrome.text(g, MenuStyle.ellipsize(head, w - 74), x + 5, y + 3, MenuStyle.TXT);
            StringBuilder sub = new StringBuilder();
            LfgRequirements.check(l.category(), l.activity(), l.reqs(), selfName()).forEach(c -> sub.append(c.describe()).append("  "));
            if (!l.note().isEmpty()) {
                sub.append("§7").append(l.note());
            }
            if (sub.length() > 0) {
                ScreenChrome.text(g, MenuStyle.ellipsize(sub.toString(), w - 74), x + 5, y + 13, MenuStyle.DIM);
            }
        }
    };

    private final RowList requests = new RowList(ROW_H) {
        @Override
        protected int size() {
            return inbox.size();
        }

        @Override
        protected String empty() {
            return "Nobody has asked to join yet.";
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            LfgFeature.InboxRow row = inbox.get(i);
            LfgListing.Request r = row.request();
            if (row.verdict() == LfgFeature.Verdict.REJECTED) {
                return; // already turned away: nothing to click
            }
            if (row.verdict() == LfgFeature.Verdict.OK) {
                primary("Accept", "Invites this player to your party.", x + w - 122, y, 58, () -> {
                    String refused = LfgFeature.accept(r.id());
                    message = refused == null ? "Invited " + r.joiner() + "." : refused;
                    rebuildWidgets();
                });
            }
            danger("Decline", "Turns down this player's request to join.", x + w - 60, y, 58, () -> {
                LfgFeature.decline(r.id());
                rebuildWidgets();
            });
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            LfgFeature.InboxRow row = inbox.get(i);
            LfgListing.Request r = row.request();
            LfgListing mine = LfgFeature.myListing();
            StringBuilder line = new StringBuilder((r.verified() ? "§e" : "§7") + r.joiner() + "  ");
            if (row.verdict() == LfgFeature.Verdict.REJECTED) {
                line.append("§cRejected - ").append(row.why());
            } else if (mine != null) {
                LfgRequirements.check(mine.category(), mine.activity(), mine.reqs(), r.joiner()).forEach(c -> line.append(c.describe()).append(' '));
            }
            ScreenChrome.text(g, MenuStyle.ellipsize(line.toString(), w - 132), x + 5, y + 7, MenuStyle.TXT);
        }
    };

    /** The start screen. */
    public LfgScreen(Screen parent) {
        this(parent, null);
    }

    /** Straight into one activity (null: the start screen). */
    public LfgScreen(Screen parent, LfgCategory tab) {
        super("Custom Party Finder", parent, 0, 0);
        this.tab = tab;
    }

    @Override
    protected void fit() {
        maxW = Math.max(340, Math.min((int) (this.width * 0.75), 560));
        maxH = Math.max(220, Math.min((int) (this.height * 0.85), 420));
    }

    @Override
    protected String heading() {
        return tab == null ? "Custom Party Finder" : "Custom Party Finder - " + tab.label;
    }

    @Override
    protected String headerNote() {
        LfgListing mine = LfgFeature.myListing();
        return mine != null ? "Listed: " + mine.category().label + " " + mine.activity() + " " + mine.size() + "/" + mine.max()
                : LfgFeature.isListed() ? "Listing..." : "";
    }

    /** One page back: from the form to the listings, from them to the categories, and out. */
    @Override
    protected void back() {
        if (tab == null) {
            onClose();
            return;
        }
        if (!creating) {
            tab = null;
        }
        creating = false;
        message = "";
        rebuildWidgets();
    }

    @Override
    protected String backTip() {
        return tab == null ? null : creating ? "Goes back to the parties listed in this category."
                : "Goes back to the list of categories.";
    }

    @Override
    protected void build() {
        LfgFeature.setScreen(true, tab);
        seenVersion = LfgFeature.version();
        searchBox = null;
        int foot = footer(CONTROL_H);
        boolean listed = LfgFeature.isListed();
        if (listed) {
            creating = false; // Create comes back only once the listing is taken down
            danger("Unlist", "Takes your party listing down, so nobody else sees it or can ask to join.", right - 64, foot, 64, () -> {
                LfgFeature.unlist("unlisted");
                rebuildWidgets();
            });
            inbox = LfgFeature.inboxRows();
            int h = 4 + INBOX_ROWS * ROW_H;
            requests.place(left, bottom - h, inner, h);
            bottom -= h + LABEL_H;
            label("Join requests (" + inbox.size() + ")", left, bottom);
            bottom -= GAP;
        } else if (creating) {
            primary("List Party", "Lists your party with these settings so other mod users can ask to join.", right - 84, foot, 84,
                    this::listParty);
        } else if (tab != null) {
            primary("Create", "Opens the form to list your own party in this category.", right - 64, foot, 64, () -> {
                creating = true;
                message = "New " + tab.label + " listing - it starts from what you used last.";
                rebuildWidgets();
            });
        }
        showStatus();
        if (tab == null) {
            buildStart();
        } else if (creating) {
            buildCreate();
        } else {
            button("Refresh", "Loads the newest party listings now instead of waiting for the next update.", right - 64 - GAP - 58,
                    foot, 58, LfgFeature::refreshNow);
            buildListings();
        }
    }

    private void showStatus() {
        say(message.isEmpty() ? LfgFeature.status() : message, MenuStyle.DIM);
    }

    private void buildStart() {
        LfgCategory[] cats = LfgCategory.values();
        int bw = Math.min(180, (inner - PAD) / 2);
        int bh = 28;
        int x = left + (inner - 2 * bw - PAD) / 2;
        int y = top + Math.max(LABEL_H + 2, (bottom - top - (cats.length + 1) / 2 * (bh + PAD)) / 2);
        label("Pick an activity to see its parties.", x, y - LABEL_H - 2);
        for (int i = 0; i < cats.length; i++) {
            LfgCategory c = cats[i];
            addRenderableWidget(ScreenTip.tip(SettingsButtonWidget.builder(Component.literal(c.label), btn -> openTab(c))
                    .bounds(x + i % 2 * (bw + PAD), y + i / 2 * (bh + PAD), bw, bh).build(),
                    "Shows the parties other mod users listed for " + c.label + ", and lets you list your own."));
        }
    }

    private void openTab(LfgCategory c) {
        tab = c;
        typed.put("Search", "");
        message = "";
        LfgConfig cfg = LfgConfig.getInstance();
        cfg.setLastTab(c);
        cfg.save();
        rebuildWidgets();
    }

    private void buildListings() {
        LfgConfig cfg = LfgConfig.getInstance();
        int searchW = Math.max(90, inner / 3);
        ThemedEditBox search = ScreenTip.tip(bareBox("Search", "Search name, activity, note", 40, left, top, searchW),
                "Filters the listings to those whose leader, activity or note contains what you type.");
        search.setResponder(text -> filtersChanged());
        searchBox = search;
        boolean floors = tab.activities.size() > 1;
        int n = floors ? 3 : 2;
        int x = left + searchW + GAP;
        int w = (right - x - (n - 1) * GAP) / n;
        if (floors) {
            List<DropdownWidget.Option<String>> options = new ArrayList<>();
            options.add(new DropdownWidget.Option<>("", "Any floor", "Floor: any"));
            for (String a : tab.activities) {
                options.add(new DropdownWidget.Option<>(a, a, "Floor: " + a));
            }
            dropdown(options, cfg.getActivityFilter(tab), "Shows only parties for the floor you pick, or every floor.", x, top, w,
                    next -> {
                        cfg.setActivityFilter(tab, next);
                        cfg.save();
                        filtersChanged();
                    });
            x += w + GAP;
        }
        dropdown(List.of(new DropdownWidget.Option<>(false, "Show: all parties", "All parties"),
                new DropdownWidget.Option<>(true, "Show: only parties that meet my requirements", "Reqs I meet")), cfg.isMeetsOnly(),
                "Shows every party, or only parties whose requirements your stats meet.", x, top, w, next -> {
                    cfg.setMeetsOnly(next);
                    cfg.save();
                    filtersChanged();
                });
        x += w + GAP;
        List<DropdownWidget.Option<LfgFilter.Sort>> sorts = java.util.Arrays.stream(LfgFilter.Sort.values())
                .map(s -> new DropdownWidget.Option<>(s, "Sort: " + s.label, "Sort: " + s.label)).toList();
        dropdown(sorts, cfg.getSort(), "The order the listings are shown in.", x, top, right - x, next -> {
            cfg.setSort(next);
            cfg.save();
            filtersChanged();
        });
        shown = filtered();
        int y = top + CONTROL_H + GAP;
        list.place(left, y, inner, bottom - y);
    }

    private void filtersChanged() {
        shown = filtered();
        list.reset();
    }

    /** The listings after search, filters and sort. */
    private List<LfgListing> filtered() {
        LfgConfig cfg = LfgConfig.getInstance();
        return LfgFilter.apply(LfgFeature.listings(tab), searchBox.getValue(), cfg.getActivityFilter(tab), cfg.isMeetsOnly(),
                cfg.getSort(), selfName());
    }

    /** A listing's button: Join, or where the player's own request to it stands. */
    private void addJoin(LfgListing l, int x, int y) {
        String state = LfgFeature.myRequestStateFor(l.id());
        String label = l.leader().equalsIgnoreCase(selfName()) ? "§7You" : state == null ? "Join"
                : state.equals("accepted") ? "§aAccepted" : state.equals("declined") ? "§cDeclined" : "§7Asked";
        boolean join = label.equals("Join");
        button(label, join ? "Asks this party's leader to invite you."
                : "Your request to this party: Asked is waiting, Accepted or Declined is the leader's answer.", x, y, 60, () -> {
            if (join) {
                String refused = LfgFeature.requestJoin(l);
                message = refused == null ? "Asked " + l.leader() + " to join." : refused;
                rebuildWidgets();
            }
        });
    }

    private void buildCreate() {
        LfgConfig cfg = LfgConfig.getInstance();
        LfgConfig.Draft d = cfg.draft(tab);
        int colW = (inner - PAD) / 2;
        int second = left + colW + PAD;
        String self = selfName();
        ownStats = self == null ? null : PartyFinderStatsApi.get(self);
        statsPending = self != null && ownStats == null;
        if (statsPending) {
            PartyFinderStatsApi.requestHot(List.of(self)); // the form fills itself in tick() once they arrive
        }
        int y = top;
        activityBox = null;
        if (tab == LfgCategory.MISC) {
            activityBox = ScreenTip.tip(box("Activity", "Activity, e.g. Slayer", 24, left, y, colW),
                    "What your party is doing, shown on your listing. Up to 24 characters.");
            activityBox.setValue(d.activity);
            activityBox.appliesOnFinish(this::saveDraft);
            y += LABEL_H; // the party size stands beside the box, not beside its label
        } else {
            List<DropdownWidget.Option<String>> acts = tab.activities.stream().map(a -> new DropdownWidget.Option<>(a, a, "Activity: " + a)).toList();
            dropdown(acts, d.activity, "The floor or activity your party is for.", left, y, colW, next -> {
                d.activity = next;
                cfg.save();
                refillPb();
            });
        }
        List<DropdownWidget.Option<Integer>> sizes = java.util.stream.IntStream.rangeClosed(2, tab.maxParty)
                .mapToObj(n -> new DropdownWidget.Option<>(n, n + " players", "Party Size: " + n)).toList();
        dropdown(sizes, d.max, "How many players the party holds, you included.", second, y, colW, next -> {
            d.max = next;
            cfg.save();
        });
        y += CONTROL_H + PAD;
        reqBoxes.clear();
        int row = LABEL_H + CONTROL_H + PAD;
        int i = 0;
        for (LfgCategory.Field f : tab.fields) {
            boolean pb = f.key().equals(LfgCategory.PB);
            ThemedEditBox box = ScreenTip.tip(box(f.label(), pb ? "m:ss, at most (blank = none)" : "0 = none", 7,
                    i % 2 == 0 ? left : second, y + i / 2 * row, colW),
                    pb ? "The slowest personal best a joiner may have on this floor, as m:ss. Blank asks for none."
                            : "The lowest " + f.label() + " a joiner needs. 0 asks for none.");
            Integer v = LfgRequirements.ownValue(f.key(), ownStats, d.activity, f.max());
            box.setValue(v == null || v <= 0 ? "" : pb ? LfgRequirements.mmSs(v) : String.valueOf(v));
            box.appliesOnFinish(this::saveDraft);
            reqBoxes.put(f.key(), box);
            i++;
        }
        y += (tab.fields.size() + 1) / 2 * row;
        noteBox = ScreenTip.tip(box("Note", "Note, e.g. requirements in words (80 characters)", 80, left, y, inner),
                "A short note shown on your listing, such as requirements in words. Up to 80 characters.");
        noteBox.setValue(d.note);
        noteBox.appliesOnFinish(this::saveDraft);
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
        showStatus();
        if (DropdownWidget.openOne() != null) {
            return; // a rebuild would shut the list he is picking from
        }
        boolean statsArrived = creating && statsPending && selfName() != null && PartyFinderStatsApi.get(selfName()) != null;
        if (statsArrived || !creating && LfgFeature.version() != seenVersion) {
            rebuildWidgets();
        }
    }

    private String selfName() {
        return this.minecraft != null && this.minecraft.player != null ? this.minecraft.player.getGameProfile().name() : null;
    }

    @Override
    public void removed() {
        LfgFeature.setScreen(false, tab);
        super.removed();
    }
}
