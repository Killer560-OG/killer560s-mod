package com.killer560.hub.social;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.gui.DropdownWidget;
import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.ScreenChrome;
import com.killer560.hub.gui.ScreenTip;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.gui.ThemedEditBox;
import com.killer560.hub.gui.WindowScreen;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.List;

/**
 * The Friends List menu, opened by {@code /fl} when {@link FriendsListConfig#isEnabled()} is on, or always via
 * {@code /flcustom}.
 * <p>
 * Every row is a real Hypixel friend mirrored by {@link FriendsListSync}. "Add" and "Remove" send the real
 * {@code /f add} / {@code /f remove} and wait for the next {@code /fl} sync to confirm, so the screen cannot diverge
 * from Hypixel. "Refresh" re-syncs on demand, rate-limited.
 * <p>
 * <b>Online status.</b> When the last {@code /fl} could tell Online from Offline that is shown; otherwise it falls back
 * to the tab-list "Nearby now" / "Unknown" guess.
 */
public class FriendsListScreen extends WindowScreen {
    private static final int HEAD_SIZE = 16;
    private static final int INVITE_W = 40;
    private static final int PV_W = 26;
    static final String ALL_AREAS = "All";
    /** The area the list is narrowed to ("All" = everyone), kept for the whole game session. */
    private static String areaFilter = ALL_AREAS;

    /** The areas the drop-down was built with; a change rebuilds it. */
    private List<String> shownAreas = List.of();
    private ThemedEditBox addBox;
    /** The search text; the search box is {@link #addBox}. */
    private String searchQuery = "";
    private List<FriendsListConfig.Friend> visible = List.of();
    private FriendsListConfig.Friend selected;
    private String statusMessage = "";
    private int statusColor = ModChat.DIM;
    private boolean synced;

    private final RowList list = new RowList(ROW_H) {
        @Override
        protected int size() {
            return visible.size();
        }

        @Override
        protected String empty() {
            FriendsListConfig cfg = FriendsListConfig.getInstance();
            return !searchQuery.isBlank() && !cfg.friends().isEmpty() ? "No friends match \"" + searchQuery.trim() + "\"."
                    : !ALL_AREAS.equals(areaFilter) && !cfg.friends().isEmpty() ? "No friends in " + areaFilter + "."
                    : cfg.isEverSynced() ? "No friends on your real Hypixel list." : "Not synced yet - press Refresh above.";
        }

        @Override
        protected boolean isHeading(int i) {
            return isHeader(visible.get(i));
        }

        @Override
        protected void buildRow(int i, int x, int y, int w) {
            FriendsListConfig.Friend f = visible.get(i);
            if (!isHeader(f)) {
                button("/pv", "Opens this player's profile in the Profile Viewer.", x + w - 3 - INVITE_W - GAP - PV_W, y, PV_W,
                        () -> profileView(f));
                button("Invite", "Invites this player to your party.", x + w - 3 - INVITE_W, y, INVITE_W, () -> invite(f));
            }
        }

        @Override
        protected void drawRow(GuiGraphicsExtractor g, int i, int x, int y, int w, boolean hover) {
            FriendsListConfig.Friend f = visible.get(i);
            if (isHeader(f)) {
                if (f == REST_HEADER) {
                    g.fill(x, y + 1, x + w, y + 2, ThemeAccent.dim(0xFF553311));
                }
                ScreenChrome.text(g, f.name, x + 4, y + (ROW_H - 8) / 2 + 1,
                        f == PARTY_HEADER ? ThemeAccent.light(0xFFFFAA00) : MenuStyle.DIM);
                return;
            }
            if (f.uuid == null) {
                f.uuid = PlayerHeadRenderer.resolveId(null, f.name); // not persisted - see Friend#uuid
            }
            PlayerHeadRenderer.draw(g, f.uuid, f.name, x + 3, y + (ROW_H - HEAD_SIZE) / 2, HEAD_SIZE);
            int right = x + w - 3 - INVITE_W - GAP - PV_W - 6;
            String online = onlineStatusText(f);
            int onlineX = right - font.width(online);
            ScreenChrome.text(g, online, onlineX, y + (ROW_H - 8) / 2, MenuStyle.TXT);
            int nameX = x + 3 + HEAD_SIZE + 6;
            String name = nameOf(f) + (f.note != null && !f.note.isBlank() ? "  §7- " + f.note : "");
            int nameW = Math.max(10, onlineX - 4 - nameX);
            ScreenChrome.text(g, MenuStyle.ellipsize(name, nameW), nameX, y + 2, MenuStyle.TXT);
            ScreenChrome.text(g, MenuStyle.ellipsize(activityText(f), nameW), nameX, y + 12, MenuStyle.TXT);
        }

        @Override
        protected boolean clickRow(int i, MouseButtonEvent event) {
            if (McInput.button(event) != 0) {
                return false;
            }
            selected = visible.get(i);
            rebuildWidgets();
            return true;
        }
    };

    public FriendsListScreen(Screen parent) {
        super("Friends List", parent, 0, 0);
    }

    @Override
    protected void fit() {
        maxW = Math.max(340, Math.min((int) (this.width * 0.7), 520));
        maxH = Math.max(220, Math.min((int) (this.height * 0.82), 420));
    }

    @Override
    protected void build() {
        // typing with no box focused goes into the search box; 26.3 sends characters only with text input on
        McInput.textInputWhileOpen(this);
        // Quiet refresh once per open: build also runs on every rebuild (a row click, Back, a new area).
        if (!synced) {
            synced = true;
            FriendsListSync.requestSync(true);
        }
        // The one search bar: typing filters the friends list, and Add sends /f add with whatever is typed.
        int boxW = inner - 70 - 62 - 2 * GAP;
        addBox = ScreenTip.tip(bareBox("Search", "Search friends, or type a name and press Add...", 16, left, top, boxW),
                "Filters your friends by name as you type. Add (or Enter) sends a friend request to the name typed.");
        addBox.setResponder(text -> {
            searchQuery = text;
            refresh();
            list.reset();
        });
        addBox.onEnter(this::addByName);
        primary("Add", "Sends a friend request (/f add) to the name typed in the box.", left + boxW + GAP, top, 70, this::addByName);
        button("Refresh", "Reads your friends list from the server again, page by page, to update who is online and where.",
                right - 62, top, 62, () -> {
                    // While it syncs the live "Syncing... page X/Y" line already says it; a fixed message would hide it.
                    statusMessage = FriendsListSync.isSyncing() || FriendsListSync.requestSync(false) ? ""
                            : "Already just synced - give it a moment.";
                    statusColor = ModChat.DIM;
                });
        int y = top + CONTROL_H + GAP;
        refresh();
        if (selected != null) {
            buildDetail(y);
            return;
        }
        shownAreas = areasOf(FriendsListConfig.getInstance().friends());
        if (!ALL_AREAS.equals(areaFilter) && !shownAreas.contains(areaFilter)) {
            areaFilter = ALL_AREAS; // nobody is there any more
            refresh();
        }
        List<DropdownWidget.Option<String>> areas = new java.util.ArrayList<>();
        areas.add(DropdownWidget.Option.of(ALL_AREAS, ALL_AREAS));
        for (String a : shownAreas) {
            areas.add(DropdownWidget.Option.of(a, a));
        }
        label("Filter by", left, y);
        dropdown(areas, areaFilter, "Shows only friends who are in the area you pick, or everyone.",
                left, y + LABEL_H, Math.min(inner, 200), a -> {
                    areaFilter = a;
                    refresh();
                    list.reset();
                });
        y += LABEL_H + CONTROL_H + GAP;
        footer(8);
        list.place(left, y, inner, bottom - y);
    }

    /** One friend's page: what is known in a well, the note under its line, and Remove and Invite at the bottom. */
    private void buildDetail(int y) {
        int by = footer(CONTROL_H);
        danger("Remove", "Removes this player from your friends list (/f remove).", right - 56 - GAP - 70, by, 70, () -> {
            if (!FriendsListSync.requestRemove(selected.name)) {
                // Rate-limited: nothing was sent, so keep the friend selected instead of looking removed.
                statusMessage = "Please wait a moment before sending another request.";
                statusColor = ModChat.BAD;
                return;
            }
            selected = null;
            rebuildWidgets();
        });
        primary("Invite", "Invites this player to your party.", right - 56, by, 56, () -> invite(selected));
        typed.put("Note", selected.note == null ? "" : selected.note);
        ThemedEditBox note = ScreenTip.tip(bareBox("Note", "Note...", 64, left + PAD, y + PAD + 66, inner - 2 * PAD),
                "Your own note about this player, kept on this PC and shown only to you.");
        note.setResponder(text -> {
            FriendsListConfig.getInstance().setNote(selected.name, text);
            selected.note = text;
        });
        note.enterRunsResponder();
    }

    @Override
    protected void back() {
        if (selected == null) {
            onClose();
            return;
        }
        FriendsListConfig.getInstance().save();
        selected = null;
        rebuildWidgets();
    }

    @Override
    protected String backTip() {
        return selected == null ? null : "Saves the note and goes back to the full list.";
    }

    @Override
    protected String headerNote() {
        return FriendsListConfig.getInstance().isEnabled() ? "/fl opens this menu" : "/fl passes through to Hypixel";
    }

    /** Filters again when the list, the search text or the area changed; true when it did.
     *  {@link FriendsListConfig#applyRealSync} reuses the same {@link FriendsListConfig.Friend} object by name, so
     *  {@link #selected} keeps reflecting live updates; a removed friend just keeps showing what it last knew. */
    private boolean refresh() {
        List<FriendsListConfig.Friend> all = FriendsListConfig.getInstance().friends();
        if (all == filteredFrom && searchQuery.equals(filteredQuery) && areaFilter.equals(filteredArea)) return false;
        filteredFrom = all;
        filteredQuery = searchQuery;
        filteredArea = areaFilter;
        visible = partyFirst(onlineFirst(inArea(filter(all, searchQuery), areaFilter)), party);
        return true;
    }

    /** Online friends first, then offline, each group by name; runs only when the list or filter changed, so a sync page that
     *  lands moves a newly online friend up at once. */
    static List<FriendsListConfig.Friend> onlineFirst(List<FriendsListConfig.Friend> list) {
        List<FriendsListConfig.Friend> out = new java.util.ArrayList<>(list);
        out.sort(java.util.Comparator.<FriendsListConfig.Friend>comparingInt(f -> isOnline(f) ? 0 : 1)
                .thenComparing(f -> f.name == null ? "" : f.name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static boolean isOnline(FriendsListConfig.Friend f) {
        return f.onlineHint != null ? f.onlineHint : f.uuid != null && PlayerLookup.isOnlineNow(f.uuid);
    }

    /** Heading rows of the party grouping; never real friends. */
    private static final FriendsListConfig.Friend PARTY_HEADER = new FriendsListConfig.Friend("In Party");
    private static final FriendsListConfig.Friend REST_HEADER = new FriendsListConfig.Friend("Friends");

    /** Names of the party right now (lowercase), refreshed from tick() so a join or leave regroups the list. */
    private java.util.Set<String> party = java.util.Set.of();

    /** Friends who are in your party first under an "In Party" header, then a "Friends" header and the rest in their
     *  own order. Unchanged when the setting is off or no friend is in the party. */
    static List<FriendsListConfig.Friend> partyFirst(List<FriendsListConfig.Friend> list, java.util.Set<String> party) {
        if (party.isEmpty() || !FriendsListConfig.getInstance().isPartyFriendsOnTop()) return list;
        List<FriendsListConfig.Friend> in = new java.util.ArrayList<>();
        List<FriendsListConfig.Friend> rest = new java.util.ArrayList<>();
        for (FriendsListConfig.Friend f : list) {
            (f.name != null && party.contains(f.name.toLowerCase(java.util.Locale.US)) ? in : rest).add(f);
        }
        if (in.isEmpty()) return list;
        List<FriendsListConfig.Friend> out = new java.util.ArrayList<>(list.size() + 2);
        out.add(PARTY_HEADER);
        out.addAll(in);
        if (!rest.isEmpty()) {
            out.add(REST_HEADER);
            out.addAll(rest);
        }
        return out;
    }

    private static boolean isHeader(FriendsListConfig.Friend f) { return f == PARTY_HEADER || f == REST_HEADER; }

    private String filteredArea;

    /** What a friend is doing when they are online, else null: an offline friend (or a stale line) has no area. */
    static String areaOf(FriendsListConfig.Friend f) {
        if (f == null || f.activity == null || f.activity.isBlank() || "Offline".equalsIgnoreCase(f.activity.trim())) return null;
        if (Boolean.FALSE.equals(f.onlineHint)) return null;
        return f.activity.trim();
    }

    /** The distinct areas friends are in right now, sorted; nothing for an area nobody is in. */
    static List<String> areasOf(List<FriendsListConfig.Friend> all) {
        java.util.TreeSet<String> set = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (FriendsListConfig.Friend f : all) {
            String a = areaOf(f);
            if (a != null) {
                set.add(a);
            }
        }
        return new java.util.ArrayList<>(set);
    }

    /** Only the friends in {@code area}; everyone for "All". */
    static List<FriendsListConfig.Friend> inArea(List<FriendsListConfig.Friend> list, String area) {
        if (area == null || ALL_AREAS.equals(area)) return list;
        List<FriendsListConfig.Friend> out = new java.util.ArrayList<>();
        for (FriendsListConfig.Friend f : list) {
            if (area.equals(areaOf(f))) {
                out.add(f);
            }
        }
        return out;
    }

    /** Opens the mod's own profile viewer for a row (/pv is a client command; nothing goes to the server). */
    private void profileView(FriendsListConfig.Friend f) {
        if (f != null && f.name != null && f.name.matches("[A-Za-z0-9_]{1,16}")
                && com.killer560.hub.modules.Modules.installed("profileviewer")) {
            com.killer560.hub.profileviewer.ProfileViewerFeature.openDeferred(
                    com.killer560.hub.profileviewer.ProfileViewerFeature.targetForName(f.name));
            statusMessage = "Opening " + f.name + "'s profile";
            statusColor = ModChat.DIM;
        } else {
            statusMessage = "Could not open the profile viewer.";
            statusColor = ModChat.BAD;
        }
    }

    private List<FriendsListConfig.Friend> filteredFrom;
    private String filteredQuery;

    /** The friends whose name contains {@code query} (case-insensitive); everyone for a blank query. */
    static List<FriendsListConfig.Friend> filter(List<FriendsListConfig.Friend> all, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) return all;
        List<FriendsListConfig.Friend> out = new java.util.ArrayList<>();
        for (FriendsListConfig.Friend f : all) {
            if (f.name != null && f.name.toLowerCase(java.util.Locale.ROOT).contains(q)) {
                out.add(f);
            }
        }
        return out;
    }

    /** Typing on the list with no box focused goes into the search box (the Add box), so typing a name narrows the list. */
    @Override
    public void tick() {
        super.tick();
        java.util.Set<String> now = new java.util.HashSet<>();
        for (String n : com.killer560.hub.leapmenu.PartyTracker.teammates()) now.add(n.toLowerCase(java.util.Locale.US));
        if (!now.equals(party)) {
            party = now;
            filteredFrom = null;
        }
        // The area list follows the friends data, but never rebuilds under an open list.
        if (selected == null && DropdownWidget.openOne() == null
                && !areasOf(FriendsListConfig.getInstance().friends()).equals(shownAreas)) {
            rebuildWidgets();
        } else if (refresh() && selected == null) {
            list.refill(); // a sync landed
        }
        say(statusText(), !FriendsListSync.isSyncing() && !statusMessage.isEmpty() && statusColor == ModChat.BAD
                ? MenuStyle.RED : MenuStyle.DIM);
    }

    @Override
    public boolean charTyped(net.minecraft.client.input.CharacterEvent event) {
        if (addBox != null && selected == null && !(getFocused() instanceof EditBox)) {
            setFocused(addBox);
            addBox.setFocused(true);
        }
        return super.charTyped(event);
    }

    /** Sends the real {@code /f add <name>}; Hypixel validates the name. */
    private void addByName() {
        String name = addBox == null ? "" : addBox.getValue().trim();
        if (name.isEmpty()) return;
        addBox.setValue("");
        if (FriendsListSync.requestAdd(name)) {
            statusMessage = "Sent /f add " + name + " - syncing shortly...";
            statusColor = ModChat.DIM;
        } else {
            statusMessage = "Please wait a moment before sending another request.";
            statusColor = ModChat.BAD;
        }
    }

    /** Sends the real {@code /party invite <name>} (rate-limited in {@link FriendsListSync}). */
    private void invite(FriendsListConfig.Friend f) {
        if (f == null) return;
        String refused = FriendsListSync.requestPartyInvite(f.name);
        if (refused == null) {
            statusMessage = "Sent /party invite " + f.name;
            statusColor = ModChat.DIM;
        } else {
            statusMessage = refused;
            statusColor = ModChat.BAD;
        }
    }


    /** A running sync's page progress first, then the last button's message, then the list's sync state. */
    private String statusText() {
        if (FriendsListSync.isSyncing()) return "§6" + FriendsListSync.syncProgress();
        if (!statusMessage.isEmpty()) return statusMessage;
        return selected == null ? syncStatusLine() : "";
    }

    /** Sync status: never claims the list is complete or current when it might not be. */
    private String syncStatusLine() {
        FriendsListConfig cfg = FriendsListConfig.getInstance();
        if (!cfg.isEverSynced()) {
            return "§cNever synced with your real /fl yet - press Refresh, or Hypixel's wording may differ from what this mod expects.";
        }
        if (cfg.isLastSyncTruncated()) return "§6Hypixel's /fl may show more than this - the last sync looked cut short.";
        return "§7" + cfg.friends().size() + " real friend(s), last synced " + secondsAgo(cfg.getLastSyncedAtMs()) + " ago.";
    }

    private static String secondsAgo(long epochMs) {
        if (epochMs <= 0) return "a while";
        long seconds = Math.max(0, (System.currentTimeMillis() - epochMs) / 1000L);
        return seconds < 60 ? seconds + "s" : (seconds / 60) + "m";
    }

    private static String nameOf(FriendsListConfig.Friend f) {
        return f.name == null || f.name.isBlank() ? "?" : f.name;
    }

    /** What the last real {@code /fl} said this friend was doing, aged if it is not fresh. */
    private static String activityText(FriendsListConfig.Friend f) {
        if (f.activity == null || f.activity.isBlank()) return "§8No activity read yet - press Refresh";
        long age = f.activityAtMs <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() - f.activityAtMs;
        String when = age > 2 * 60_000L ? " §8(" + agoText(f.activityAtMs) + " ago)" : "";
        String colour = "Offline".equals(f.activity) ? "§8" : "§b";
        return colour + f.activity + when;
    }

    private static String agoText(long epochMs) {
        if (epochMs <= 0) return "a while";
        long minutes = Math.max(0, (System.currentTimeMillis() - epochMs) / 60_000L);
        if (minutes < 60) return minutes + "m";
        long hours = minutes / 60;
        return hours < 48 ? hours + "h" : (hours / 24) + "d";
    }

    /** Hypixel's Online/Offline when the last sync could tell, else the same-tab-list guess. */
    private static String onlineStatusText(FriendsListConfig.Friend f) {
        if (f.onlineHint != null) return f.onlineHint ? "§aOnline" : "§8Offline";
        return PlayerLookup.isOnlineNow(f.uuid) ? "§aNearby now" : "§8Unknown";
    }

    /** Same status, spelled out for the detail page rather than a short list-row tag. */
    private static String detailStatusText(FriendsListConfig.Friend f) {
        if (f.onlineHint != null) {
            return f.onlineHint ? "§aOnline right now (from your real /fl)" : "§8Offline (from your real /fl)";
        }
        return PlayerLookup.isOnlineNow(f.uuid)
                ? "§aNearby now (on your tab list) - the last /fl sync didn't say Online/Offline"
                : "§8Unknown - not on your tab list, and the last /fl sync didn't say Online/Offline";
    }

    @Override
    protected void draw(GuiGraphicsExtractor g, int mouseX, int mouseY) {
        if (selected == null) {
            return;
        }
        FriendsListConfig.Friend f = selected;
        int y = top + CONTROL_H + GAP;
        ScreenChrome.well(g, left, y, inner, bottom - y);
        int x = left + PAD;
        y += PAD;
        PlayerHeadRenderer.draw(g, f.uuid, f.name, x, y, 32);
        ScreenChrome.text(g, "§l" + nameOf(f), x + 42, y, MenuStyle.TXT);
        ScreenChrome.text(g, detailStatusText(f), x + 42, y + 12, MenuStyle.TXT);
        ScreenChrome.text(g, "§7Doing: " + activityText(f), x + 42, y + 24, MenuStyle.TXT);
        ScreenChrome.text(g, "§7Known since " + formatDate(f.firstSeenAtMs), x, y + 40, MenuStyle.TXT);
        ScreenChrome.text(g, "§7Edit the note below (local only, never sent anywhere):", x, y + 54, MenuStyle.TXT);
    }

    private static String formatDate(long epochMs) {
        if (epochMs <= 0) return "-";
        return java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd", java.util.Locale.US)
                .withZone(java.time.ZoneId.systemDefault())
                .format(java.time.Instant.ofEpochMilli(epochMs));
    }

    /** This screen's own Theme setting (Theme Default follows the menu). */
    public static final String THEME_ID = "friendslist";

    @Override
    public String themeId() { return THEME_ID; }

    @Override
    public void onClose() {
        FriendsListConfig.getInstance().save();
        super.onClose();
    }
}
