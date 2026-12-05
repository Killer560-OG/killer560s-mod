package com.killer560.hub.supporters;

import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Supporter names in the tab list's text rows. Skyblock tab rows are Hypixel's fake entries whose text carries the
 * real name ("[400] Name (Mage 50)"), so the UUID lookup in {@code SupportersTabListMixin} never matches; this splices
 * the display text over a supporter's exact IGN found as a whole word.
 * <p>
 * Case-sensitive on purpose (keeps a supporter called "Mage" off "(Mage 50)"). Results are cached per
 * {@link PlayerInfo} against the display-name object and index; the index rebuilds at most once a second.
 * Render thread only.
 */
public final class SupportersTabText {

    private static final long INDEX_MS = 1000L;

    private static Map<String, String> index = Map.of();
    private static long indexAt = 0L;

    private record Row(Component source, Map<String, String> index, Component result) {
    }

    private static final Map<PlayerInfo, Row> ROWS = new WeakHashMap<>();

    private SupportersTabText() {
    }

    /** {@code shown} with every supporter IGN in it replaced, or {@code null} to leave the row alone. */
    public static Component replace(PlayerInfo info, Component shown) {
        if (info == null || shown == null || !SupportersFeature.cosmeticsActive()) {
            return null; // per row per frame: this is the common case
        }
        Component source = info.getTabListDisplayName();
        if (source == null) {
            return null; // the UUID path covers it
        }
        Map<String, String> idx = index();
        if (idx.isEmpty()) return null;
        Row row = ROWS.get(info);
        if (row != null && row.source() == source && row.index() == idx) return row.result();
        Component result;
        try {
            result = compute(shown, idx);
        } catch (RuntimeException e) {
            result = null;
        }
        ROWS.put(info, new Row(source, idx, result));
        return result;
    }

    private static Map<String, String> index() {
        long now = System.currentTimeMillis();
        if (now - indexAt >= INDEX_MS) {
            indexAt = now;
            Map<String, String> fresh = SupportersFeature.shownByIgn();
            if (!fresh.equals(index)) {
                index = fresh.isEmpty() ? Map.of() : fresh;
                ROWS.clear();
            }
        }
        return index;
    }

    static Component compute(Component shown, Map<String, String> idx) {
        String plain = NameSplice.plain(shown, null);
        List<int[]> spans = new ArrayList<>();
        List<String> repl = new ArrayList<>();
        int n = plain.length();
        int i = 0;
        while (i < n) {
            if (!isNameChar(plain.charAt(i))) {
                i++;
                continue;
            }
            int j = i;
            while (j < n && isNameChar(plain.charAt(j))) {
                j++;
            }
            if (j - i <= 16) {
                String display = idx.get(plain.substring(i, j));
                if (display != null) {
                    spans.add(new int[]{i, j});
                    repl.add(display);
                }
            }
            i = j;
        }
        if (spans.isEmpty()) return null;
        int[] starts = new int[spans.size()];
        int[] ends = new int[spans.size()];
        for (int k = 0; k < starts.length; k++) {
            starts[k] = spans.get(k)[0];
            ends[k] = spans.get(k)[1];
        }
        return NameSplice.splice(shown, starts, ends, repl.toArray(new String[0]));
    }

    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }
}
