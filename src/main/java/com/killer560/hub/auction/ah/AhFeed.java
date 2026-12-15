package com.killer560.hub.auction.ah;

import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Auctions Browser as one long list: each Hypixel page loaded by scrolling past the end goes under the ones before.
 * Clicks are never made here: {@link AhReskin} sends one Previous/Next click per press or scroll at the end, and only once
 * the last one was answered. Only the page Hypixel has open is clickable; a listing on another loaded page is reached
 * one page per press and marked, and opened only by a press on the open page's own slot.
 */
final class AhFeed {

    /** One loaded Hypixel page as it settled. */
    record Loaded(AhPages.Page page, List<ItemStack> stacks) {
    }

    /** A page turn not answered within this long no longer blocks the next. */
    static final long PENDING_MS = 4000L;
    /** Coming back to the browser after this long starts a new list. */
    private static final long STALE_MS = 120_000L;
    private static final int MAX_PAGES = 40;
    private static final long NOTE_MS = 6000L;

    private static String sig = "";
    private static final List<Loaded> PAGES = new ArrayList<>();
    private static int live = -1;
    private static int pendingDir;
    private static long pendingMs;
    private static String targetKey;
    private static int targetPage = -1;
    /** The listing he asked to go back to, found on the open page: marked until it is pressed or the page changes. */
    static int markSlot = -1;
    private static String markKey;
    /** Set when {@link #markSlot} was just found, so the grid scrolls it into view once. */
    static boolean scrollToMark;
    static int scroll;
    static int maxScroll;
    private static long seenMs;
    private static String note = "";
    private static long noteMs;

    private AhFeed() {
    }

    static List<Loaded> pages() {
        return PAGES;
    }

    static int live() {
        return live;
    }

    static boolean turning() {
        return pendingDir != 0 && System.currentTimeMillis() - pendingMs < PENDING_MS;
    }

    static int turnDir() {
        return turning() ? pendingDir : 0;
    }

    static String note() {
        return System.currentTimeMillis() - noteMs < NOTE_MS ? note : "";
    }

    static void say(String s) {
        note = s;
        noteMs = System.currentTimeMillis();
    }

    /** A settled Auctions Browser page: replaces the loaded page it is, goes under the last, or starts a new list. */
    static void onSettle(AhPages.Page p, List<ItemStack> stacks) {
        long now = System.currentTimeMillis();
        String s = signature(p);
        int idx = -1;
        if (s.equals(sig) && now - seenMs < STALE_MS && !PAGES.isEmpty()) {
            int same = matchLoaded(p);
            // The open page read again (Hypixel resends it after a click) is not the answer to a page turn.
            if (turning() && same == live) {
                PAGES.set(live, new Loaded(p, stacks));
                seenMs = now;
                return;
            }
            idx = turning() ? live + pendingDir : same;
        }
        boolean reread = !turning() && idx == live;
        pendingDir = 0;
        if (!reread || markSlot < 0 || !markKey.equals(keyAt(p, markSlot))) {
            markSlot = -1;
        }
        Loaded l = new Loaded(p, stacks);
        if (idx >= 0 && idx < PAGES.size()) {
            PAGES.set(idx, l);
        } else if (idx == PAGES.size() && idx < MAX_PAGES) {
            PAGES.add(l);
        } else {
            PAGES.clear();
            PAGES.add(l);
            idx = 0;
            scroll = 0;
            targetKey = null;
        }
        sig = s;
        live = idx;
        seenMs = now;
        resolveTarget(p);
    }

    /** The browser is still on screen (keeps the list from going stale while he reads it). */
    static void touch() {
        seenMs = System.currentTimeMillis();
    }

    /** A Previous or Next click went out ({@code dir} -1 or +1). */
    static void turned(int dir) {
        pendingDir = dir;
        pendingMs = System.currentTimeMillis();
        markSlot = -1;
    }

    /** He pressed a listing on loaded page {@code page}, which Hypixel does not have open: remember it. */
    static void aim(int page, AhPages.Item listing) {
        targetKey = key(listing);
        targetPage = page;
    }

    private static void resolveTarget(AhPages.Page p) {
        if (targetKey == null) {
            return;
        }
        if (live != targetPage) {
            say("Page " + (live + 1) + " - press the listing again to keep going");
            return;
        }
        String k = targetKey;
        targetKey = null;
        for (AhPages.Item it : p.listings()) {
            if (k.equals(key(it))) {
                markSlot = it.slot();
                markKey = k;
                scrollToMark = true;
                say("Found it - press it to open");
                return;
            }
        }
        say("That listing is no longer on this page");
    }

    /** Index of the loaded page most of {@code p}'s listings come from, or -1. */
    private static int matchLoaded(AhPages.Page p) {
        int best = -1;
        int bestHits = Math.max(1, (p.listings().size() + 1) / 2) - 1;
        for (int i = 0; i < PAGES.size(); i++) {
            List<String> keys = new ArrayList<>();
            for (AhPages.Item it : PAGES.get(i).page().listings()) {
                keys.add(key(it));
            }
            int hits = 0;
            for (AhPages.Item it : p.listings()) {
                if (keys.contains(key(it))) {
                    hits++;
                }
            }
            if (hits > bestHits) {
                best = i;
                bestHits = hits;
            }
        }
        return best;
    }

    private static String keyAt(AhPages.Page p, int slot) {
        for (AhPages.Item it : p.listings()) {
            if (it.slot() == slot) {
                return key(it);
            }
        }
        return null;
    }

    /** Which list a page belongs to: the title (search), the category tab and every filter. */
    private static String signature(AhPages.Page p) {
        StringBuilder sb = new StringBuilder(p.title()).append('|').append(p.filter());
        for (AhPages.Item tab : p.tabs()) {
            for (String l : tab.lore()) {
                if (l.toLowerCase(Locale.ROOT).contains("currently")) {
                    sb.append('|').append(tab.name());
                }
            }
        }
        for (AhPages.Item f : new AhPages.Item[]{p.sort(), p.rarity(), p.type()}) {
            sb.append('|').append(f == null ? "" : AhPages.selectedOption(f));
        }
        return sb.toString();
    }

    /** A listing's identity across page loads: its name and lore without the lines that change while it is up. */
    static String key(AhPages.Item it) {
        StringBuilder sb = new StringBuilder(it.name());
        for (String l : it.lore()) {
            String t = l.trim();
            if (t.startsWith("Ends in") || t.startsWith("Bids:") || t.startsWith("Top bid") || t.startsWith("Bidder")
                    || t.startsWith("Can buy in") || t.startsWith("Status:") || t.startsWith("Click to")) {
                continue;
            }
            sb.append('\n').append(t);
        }
        return sb.toString();
    }

    static void resetForTest() {
        PAGES.clear();
        sig = "";
        live = -1;
        pendingDir = 0;
        targetKey = null;
        markSlot = -1;
        scroll = 0;
        note = "";
    }

    static String reportForTest() {
        int n = 0;
        for (Loaded l : PAGES) {
            n += l.page().listings().size();
        }
        return "pages=" + PAGES.size() + " live=" + live + " listings=" + n + " turning=" + turnDir() + " mark=" + markSlot
                + " scroll=" + scroll + " max=" + maxScroll + " note=" + note();
    }
}
