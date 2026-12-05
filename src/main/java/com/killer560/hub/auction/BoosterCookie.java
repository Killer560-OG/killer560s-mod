package com.killer560.hub.auction;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.scoreboard.mixin.CustomScoreboardTabOverlayAccessor;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Is the player's Booster Cookie buff active? Read fresh from the server-only tab list: the footer's {@code Cookie
 * Buff} line then time left ("Not active!..." = off), the Cookie Buff widget ({@code INACTIVE}), else the expiry the
 * Custom Scoreboard last read. The time format is undocumented: an active line is anything short that is not "Not
 * active". Lines are matched whole, quantifiers bounded.
 */
public final class BoosterCookie {

    public enum State { ACTIVE, INACTIVE, UNKNOWN }

    static final Pattern HEADER = Pattern.compile("^Cookie Buff$");
    static final Pattern NOT_ACTIVE = Pattern.compile("^Not active!(?: .{0,120})?$");
    /** Time left: "3d 17h 2m", "3 Days, 17 Hours", "Less than an hour" - short, with a digit, or "Less than". */
    static final Pattern TIME_LEFT = Pattern.compile("^(?:.{0,40}\\d.{0,40}|Less than an? [A-Za-z]{1,10})$");
    static final Pattern WIDGET = Pattern.compile("^Cookie Buff: (.{1,64})$");

    private BoosterCookie() {
    }

    /** The tab list footer with its color codes stripped, or null when there is none. */
    public static String footer(Minecraft client) {
        if (McCompat.tabList(client) instanceof CustomScoreboardTabOverlayAccessor accessor) {
            Component f = accessor.killer560smod$getFooter();
            return f == null ? null : ChatObserver.stripCodes(f.getString());
        }
        return null;
    }

    public static State state(Minecraft client) {
        try {
            return read(client);
        } catch (RuntimeException | LinkageError e) {
            return State.UNKNOWN;
        }
    }

    private static State read(Minecraft client) {
        if (client == null || client.getConnection() == null || client.gui == null) {
            return State.UNKNOWN;
        }
        PlayerTabOverlay overlay = McCompat.tabList(client);
        String footer = footer(client);
        State fromFooter = fromFooter(footer);
        if (fromFooter != State.UNKNOWN) {
            return fromFooter;
        }
        List<String> tab = new ArrayList<>();
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            String s = ChatObserver.stripCodes(overlay.getNameForDisplay(info).getString());
            if (s != null) {
                tab.add(s);
            }
        }
        State fromTab = fromTabLines(tab);
        if (fromTab != State.UNKNOWN) {
            return fromTab;
        }
        long expires = com.killer560.hub.scoreboard.ScoreboardExtraData.cookieExpiresAtMs();
        return expires > System.currentTimeMillis() ? State.ACTIVE : State.UNKNOWN;
    }

    /** The footer's Cookie Buff block; UNKNOWN when there is none. Public for tests. */
    public static State fromFooter(String footer) {
        if (footer == null || footer.isEmpty()) {
            return State.UNKNOWN;
        }
        String[] lines = footer.split("\n", 200);
        for (int i = 0; i < lines.length; i++) {
            if (!HEADER.matcher(lines[i].trim()).matches()) {
                continue;
            }
            String next = i + 1 < lines.length ? lines[i + 1].trim() : "";
            String after = i + 2 < lines.length ? lines[i + 2].trim() : "";
            if (next.startsWith("Not") && NOT_ACTIVE.matcher((next + " " + after).trim()).matches()) {
                return State.INACTIVE;
            }
            return TIME_LEFT.matcher(next).matches() ? State.ACTIVE : State.UNKNOWN;
        }
        return State.UNKNOWN;
    }

    /** The tab widget's "Cookie Buff: ..." line; UNKNOWN when there is none. Public for tests. */
    public static State fromTabLines(List<String> lines) {
        for (String raw : lines) {
            var m = WIDGET.matcher(raw.trim());
            if (!m.matches()) {
                continue;
            }
            String v = m.group(1).trim();
            if (NOT_ACTIVE.matcher(v).matches() || v.equals("INACTIVE")) {
                return State.INACTIVE;
            }
            if (TIME_LEFT.matcher(v).matches()) {
                return State.ACTIVE;
            }
        }
        return State.UNKNOWN;
    }
}
