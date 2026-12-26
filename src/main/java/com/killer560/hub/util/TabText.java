package com.killer560.hub.util;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * The text of a tab-list entry's display name, flattened once per change instead of once per reader.
 *
 * <p>About a dozen features walk the tab list, and each used to flatten and regex-strip all ~80 entries on its own
 * schedule although the entries change a few times a second at most.
 *
 * <p>An entry's display name is replaced, not mutated, when the server updates it, so the memo is keyed on the
 * {@link Component} instance the entry holds now (and the language): a new component is a miss. Off the client thread
 * nothing is memoized and the text is computed directly.
 */
public final class TabText {

    private record Memo(Component display, Language language, String raw, String plain) {
    }

    /** PlayerInfo does not override equals/hashCode, so this is an identity map that forgets departed entries. */
    private static final Map<PlayerInfo, Memo> MEMO = new WeakHashMap<>();

    /** Grows each time a row's text is set ({@code util.mixin.TabRowMixin}, client thread). */
    private static int changes;

    private TabText() {
    }

    public static void rowSet() {
        changes++;
    }

    /** One feature's place in the tab list's changes: ask once a tick, and read the list when it answers true. */
    public static final class Watch {
        /** A row can also come or go without its text being set, so the list is read this often whatever happened. */
        private static final int FALLBACK_TICKS = 40;
        private int seen = -1;
        private int idle;

        public boolean changed() {
            if (seen == changes && ++idle < FALLBACK_TICKS) {
                return false;
            }
            seen = changes;
            idle = 0;
            return true;
        }
    }

    /** {@code getTabListDisplayName().getString()}, or null when the entry has no display name. */
    public static String raw(PlayerInfo info) {
        Memo m = memo(info);
        return m == null ? null : m.raw;
    }

    /**
     * {@link ChatObserver#stripCodes} of {@link #raw} - the same text {@code ChatFormatting.stripFormatting} gives -
     * or null when the entry has no display name.
     */
    public static String plain(PlayerInfo info) {
        Memo m = memo(info);
        return m == null ? null : m.plain;
    }

    private static Memo memo(PlayerInfo info) {
        Component display = info == null ? null : info.getTabListDisplayName();
        if (display == null) return null;
        Language language = Language.getInstance();
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread()) {
            String raw = display.getString();
            return new Memo(display, language, raw, ChatObserver.stripCodes(raw));
        }
        Memo m = MEMO.get(info);
        if (m == null || m.display != display || m.language != language) {
            String raw = display.getString();
            m = new Memo(display, language, raw, ChatObserver.stripCodes(raw));
            MEMO.put(info, m);
        }
        return m;
    }

    /** Whether {@code s.trim()} starts with '[' and ends with ')', without trimming (the shape of a dungeon party
     *  line, "[lvl] name ... (Class lvl)"): a cheap filter before a regex that needs both. Same rule as trim(). */
    public static boolean bracketedLine(String s) {
        int a = 0;
        int b = s.length() - 1;
        while (a <= b && s.charAt(a) <= ' ') {
            a++;
        }
        while (b >= a && s.charAt(b) <= ' ') {
            b--;
        }
        return a < b && s.charAt(a) == '[' && s.charAt(b) == ')';
    }
}
