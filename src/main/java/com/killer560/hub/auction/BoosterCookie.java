package com.killer560.hub.auction;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.mixin.CustomScoreboardTabOverlayAccessor;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Is the player's Booster Cookie buff active? Read fresh from the server-only tab list: the footer's {@code Cookie
 * Buff} line then time left ("Not active!..." = off), the Cookie Buff widget ({@code INACTIVE}), else the expiry the
 * Custom Scoreboard last read. The time format is undocumented: an active line is anything short that is not "Not
 * active". Lines are matched whole, quantifiers bounded.
 *
 * <p>{@link #off} and {@link #holds} are the one check every sender of a cookie command makes before it sends. Hypixel
 * refuses /ah, /ahs, /bz and /et without the buff; /viewauction and /trades open without it.
 */
public final class BoosterCookie {

    public enum State { ACTIVE, INACTIVE, UNKNOWN }

    static final Pattern HEADER = Pattern.compile("^Cookie Buff$");
    static final Pattern NOT_ACTIVE = Pattern.compile("^Not active!(?: .{0,120})?$");
    /** Time left: "3d 17h 2m", "3 Days, 17 Hours", "Less than an hour" - short, with a digit, or "Less than". */
    static final Pattern TIME_LEFT = Pattern.compile("^(?:.{0,40}\\d.{0,40}|Less than an? [A-Za-z]{1,10})$");
    static final Pattern WIDGET = Pattern.compile("^Cookie Buff: (.{1,64})$");
    /** Hypixel's answer without the buff: "command" to /ah and /ahs, "feature" to /bz and /et. The whole line. */
    static final Pattern REFUSED = Pattern.compile("^You need the Cookie Buff to use this (?:command|feature)!$");
    private static final String EATEN = "You consumed a Booster Cookie!";
    private static final long READ_EVERY_MS = 2_000L;
    /** A refusal outlasts a tab list that still shows a buff which just ran out. */
    private static final long REFUSAL_HOLD_MS = 10_000L;

    private static State cached = State.UNKNOWN;
    private static volatile long cachedAtMs;
    /** When Hypixel last refused a cookie command; 0 once the tab list showed the buff again, a cookie was eaten or he
     *  left the server (his other account may have it). */
    private static volatile long refusedAtMs;
    private static boolean listening;
    /** Features whose held-back command was already logged this session. */
    private static final Set<String> TOLD = new HashSet<>();

    private BoosterCookie() {
    }

    /**
     * True when Hypixel would refuse a cookie command: the buff is off. An unknown state sends. {@code fresh} reads the
     * state now, for a click or key of the player; a sender asking from its tick gets one at most two seconds old.
     */
    public static boolean off(boolean fresh) {
        long now = System.currentTimeMillis();
        if (fresh || cached == State.INACTIVE || now - cachedAtMs >= READ_EVERY_MS) { // "off" is never served stale
            cachedAtMs = now;
            cached = state(Minecraft.getInstance());
        }
        return cached == State.INACTIVE;
    }

    /**
     * {@link #off}, said to the player: in chat when he asked for {@code command} by hand, else once a session in the
     * log.
     */
    public static boolean holds(String feature, String command, boolean byHand) {
        if (!off(byHand)) {
            return false;
        }
        int space = command.indexOf(' ');
        String name = "/" + (space < 0 ? command : command.substring(0, space));
        if (byHand) {
            ModChat.send(feature, ModChat.bad("No Cookie Buff: "), ModChat.text(name + " needs an active Booster Cookie."));
        } else if (TOLD.add(feature)) {
            ModChat.log(feature, ModChat.text("No Cookie Buff: " + name + " is not sent until a Booster Cookie is active."));
        }
        return true;
    }

    private static void onChat(String line) {
        if (REFUSED.matcher(line).matches()) {
            refusedAtMs = System.currentTimeMillis();
            cachedAtMs = 0L;
        } else if (line.startsWith(EATEN)) {
            refusedAtMs = 0L;
        }
    }

    /** Testkit: forgets the cached read, the refusal and what was logged. */
    public static void forgetForTest() {
        cachedAtMs = 0L;
        refusedAtMs = 0L;
        TOLD.clear();
    }

    /** The tab list footer with its color codes stripped, or null when there is none. */
    public static String footer(Minecraft client) {
        if (McCompat.tabList(client) instanceof CustomScoreboardTabOverlayAccessor accessor) {
            Component f = accessor.killer560smod$getFooter();
            return f == null ? null : ChatObserver.stripCodes(f.getString());
        }
        return null;
    }

    /** The state now. Hypixel's refusal of a cookie command counts as off until the tab list shows the buff again. */
    public static State state(Minecraft client) {
        if (!listening) { // on first use: whoever sends a cookie command asks here first
            listening = true;
            ChatObserver.subscribe(message -> onChat(ChatObserver.strip(message).trim()));
            ClientPlayConnectionEvents.DISCONNECT.register((handler, c) -> refusedAtMs = 0L);
        }
        try {
            if (client == null || client.getConnection() == null || client.gui == null) {
                return State.UNKNOWN;
            }
            State tab = tabList(client);
            if (refusedAtMs != 0L) {
                if (tab != State.ACTIVE || System.currentTimeMillis() - refusedAtMs < REFUSAL_HOLD_MS) {
                    return State.INACTIVE;
                }
                refusedAtMs = 0L;
            }
            return tab == State.UNKNOWN && com.killer560.hub.scoreboard.ScoreboardExtraData.cookieExpiresAtMs()
                    > System.currentTimeMillis() ? State.ACTIVE : tab;
        } catch (RuntimeException | LinkageError e) {
            return State.UNKNOWN;
        }
    }

    /** What the tab list says: the footer's block, else the Cookie Buff widget. */
    private static State tabList(Minecraft client) {
        State fromFooter = fromFooter(footer(client));
        if (fromFooter != State.UNKNOWN) {
            return fromFooter;
        }
        PlayerTabOverlay overlay = McCompat.tabList(client);
        List<String> tab = new ArrayList<>();
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            String s = ChatObserver.stripCodes(overlay.getNameForDisplay(info).getString());
            if (s != null) {
                tab.add(s);
            }
        }
        return fromTabLines(tab);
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
