package com.killer560.hub.util;

import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Sees every chat line that actually lands in chat, once.
 * <p>
 * Another installed mod can cancel a line via {@code ALLOW_GAME} (skipping {@code MODIFY_GAME}/{@code GAME} for
 * everyone else) and add its own copy straight to {@code ChatComponent}, so Fabric's events never see it. Two sources
 * therefore feed one de-duplicated dispatch: Fabric's CHAT/GAME (non-overlay) events, and {@code ChatComponentMixin}'s
 * hook on {@code ChatComponent}'s private {@code addMessage} (every public add path goes through it). A normal line
 * fires Fabric first, then reaches ChatComponent and is dropped as a duplicate; a canceled-and-re-added line arrives
 * only via ChatComponent. De-dup: identical stripped text (or a prefix of the other, covering suffix rewrites) within
 * {@link #DEDUPE_WINDOW_MS}. A line on a Fabric event is never a duplicate, and its ChatComponent copy uses it up: the
 * server saying the same line twice in a row ("You sold ... x64 for ... Coins!" per stack) is two lines.
 * <p>
 * The mod's own client-side messages also reach subscribers through the ChatComponent path, so subscribers must match
 * anchored, server-format-specific patterns.
 */
public final class ChatObserver {

    private static final Logger LOGGER = ModLog.get("killer560smod-chatobserver");

    private static final long DEDUPE_WINDOW_MS = 250L;
    // Prefix-based de-dup only for reasonably long lines, so a short line can't swallow an unrelated one.
    private static final int MIN_PREFIX_DEDUPE_LENGTH = 12;

    /** Rewrites a line right before it is added to chat - runs exactly once per real ChatComponent add. */
    @FunctionalInterface
    public interface Rewriter {
        Component rewrite(Component message, String plain);
    }

    /** A listener or rewriter, and how many lines in a row it has thrown on. */
    private static final class Reader<T> {
        final T target;
        int inRow;

        Reader(T target) { this.target = target; }
    }

    /** A reader that threw on this many lines in a row is dropped: one /pl or /gl answer is a dozen lines of one shape. */
    private static final int MAX_IN_ROW = 20;

    private static final List<Reader<Consumer<Component>>> LISTENERS = new CopyOnWriteArrayList<>();
    private static final List<Reader<Rewriter>> REWRITERS = new CopyOnWriteArrayList<>();
    private static final ArrayDeque<Recent> RECENT = new ArrayDeque<>();
    private static boolean fabricSourcesRegistered = false;

    /**
     * The line being delivered right now, and its text, computed at most once: every subscriber starts with
     * {@code message.getString()} (a full component-tree walk) and usually a strip. While a line is being delivered
     * (one {@link #dispatch}, or one of Fabric's CHAT / GAME / MODIFY_GAME events between the phases
     * {@link #registerScopes} adds) {@link #raw} and {@link #strip(Component)} hand back the text already made for that
     * very object. Identity only, for that one delivery on that thread, so a changed component is never served stale.
     */
    private static Component scopeMsg;
    private static Thread scopeThread;
    private static String scopeRaw;
    private static String scopePlain;
    private static final net.minecraft.resources.Identifier SCOPE_OPEN =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "chat_text_scope_open");
    private static final net.minecraft.resources.Identifier SCOPE_CLOSE =
            net.minecraft.resources.Identifier.fromNamespaceAndPath("killer560smod", "chat_text_scope_close");
    private static boolean scopesRegistered;

    /** {@code fabric}: seen on a Fabric event, its ChatComponent copy still to come. */
    private record Recent(String plain, long atMs, boolean fabric) {
    }

    /** Test hook: every listener or rewriter throw caught here, so a harness can assert none happened. */
    private static final java.util.concurrent.atomic.AtomicLong FAILURES = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> FAILURES_BY_LISTENER =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile String lastFailure = null;

    private ChatObserver() {
    }

    /** "[123] * [MVP+] Name: ", "Party > Name [Rank]: ", "From Name: ": how every line a player typed starts. */
    private static final java.util.regex.Pattern PLAYER_CHAT = java.util.regex.Pattern.compile(
            "^(?:(?:Party|Guild|Officer|Co-op) > |From |To )?(?:\\[\\d{1,4}] )?(?:[^\\x00-\\x7F]{1,3} )?(?:\\[[^\\]]{1,24}] )?"
                    + "[A-Za-z0-9_]{1,16}(?: [^\\x00-\\x7F]{1,2})?(?: \\[[^\\]]{1,24}])?: ");

    /** Whether a color-stripped line was typed by a player: a trigger for a server line must refuse these. */
    public static boolean isPlayerChat(String plain) {
        return PLAYER_CHAT.matcher(plain).find();
    }

    /** {@code listener} gets every real (non-overlay) chat line once, whichever path it arrived by. */
    public static synchronized void subscribe(Consumer<Component> listener) {
        LISTENERS.add(new Reader<>(listener));
        registerScopes();
        if (!fabricSourcesRegistered) {
            fabricSourcesRegistered = true;
            ClientReceiveMessageEvents.CHAT.register(
                    (message, signedMessage, sender, params, receptionTimestamp) -> dispatch(message, "fabric-chat"));
            ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
                if (!overlay) {
                    dispatch(message, "fabric-game");
                }
            });
        }
    }

    public static void addRewriter(Rewriter rewriter) { REWRITERS.add(new Reader<>(rewriter)); }

    /**
     * Opens the text scope (see {@link #scopeMsg}) at the start of Fabric's CHAT, GAME and MODIFY_GAME events and
     * closes it at their end, so every listener of one event shares one {@code getString()}. Their invokers have no
     * early exit, so the closing phase always runs; ALLOW_* events can stop early and are left alone. Idempotent.
     */
    public static synchronized void registerScopes() {
        if (scopesRegistered) return;
        scopesRegistered = true;
        net.fabricmc.fabric.api.event.Event<?>[] events = {ClientReceiveMessageEvents.CHAT,
                ClientReceiveMessageEvents.GAME, ClientReceiveMessageEvents.MODIFY_GAME};
        for (net.fabricmc.fabric.api.event.Event<?> e : events) {
            e.addPhaseOrdering(SCOPE_OPEN, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
            e.addPhaseOrdering(net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE, SCOPE_CLOSE);
        }
        ClientReceiveMessageEvents.CHAT.register(SCOPE_OPEN, (message, signed, sender, params, at) -> openScope(message));
        ClientReceiveMessageEvents.CHAT.register(SCOPE_CLOSE, (message, signed, sender, params, at) -> closeScope());
        ClientReceiveMessageEvents.GAME.register(SCOPE_OPEN, (message, overlay) -> openScope(message));
        ClientReceiveMessageEvents.GAME.register(SCOPE_CLOSE, (message, overlay) -> closeScope());
        ClientReceiveMessageEvents.MODIFY_GAME.register(SCOPE_OPEN, (message, overlay) -> {
            openScope(message);
            return message;
        });
        ClientReceiveMessageEvents.MODIFY_GAME.register(SCOPE_CLOSE, (message, overlay) -> {
            closeScope();
            return message;
        });
    }

    private static void openScope(Component message) {
        scopeMsg = message;
        scopeThread = Thread.currentThread();
        scopeRaw = null;
        scopePlain = null;
    }

    private static void closeScope() {
        scopeMsg = null;
        scopeThread = null;
        scopeRaw = null;
        scopePlain = null;
    }

    private static boolean inScope(Component message) {
        return message != null && message == scopeMsg && Thread.currentThread() == scopeThread;
    }

    /**
     * {@code message.getString()}, made once per delivered line: inside a chat delivery (a subscriber, or a raw
     * CHAT / GAME / MODIFY_GAME listener) the text the first caller made is handed to every later one. Anywhere else
     * it is exactly {@code message.getString()}.
     */
    public static String raw(Component message) {
        if (inScope(message)) {
            String r = scopeRaw;
            if (r == null) {
                r = message.getString();
                scopeRaw = r;
            }
            return r;
        }
        return message.getString();
    }

    /** Called from {@code ChatComponentMixin} for every line added to chat. Returns the (possibly rewritten)
     *  line to display; subscribers are notified with the ORIGINAL incoming line. */
    public static Component onChatComponentAdd(Component message) {
        if (message == null) return null;
        // One text scope for the rewriters and the dispatch (which reuses it), restored after: not inside any Fabric
        // event here.
        Component outerMsg = scopeMsg;
        Thread outerThread = scopeThread;
        String outerRaw = scopeRaw;
        String outerPlain = scopePlain;
        boolean reuse = inScope(message);
        if (!reuse) {
            openScope(message);
        }
        try {
            Component result = message;
            if (!REWRITERS.isEmpty()) {
                String plain = strip(message);
                for (Reader<Rewriter> rewriter : REWRITERS) {
                    try {
                        Component rewritten = rewriter.target.rewrite(result, plain);
                        if (rewritten != null) {
                            result = rewritten;
                        }
                        rewriter.inRow = 0;
                    } catch (Throwable t) {
                        failed(REWRITERS, rewriter, plain, t);
                    }
                }
            }
            dispatch(message, "chat-component");
            return result;
        } finally {
            if (!reuse) {
                scopeMsg = outerMsg;
                scopeThread = outerThread;
                scopeRaw = outerRaw;
                scopePlain = outerPlain;
            }
        }
    }

    private static void dispatch(Component message, String source) {
        // A scope of its own (saved and restored, as a listener can add a chat line of its own): the ChatComponent
        // path is not inside a Fabric event, and the Fabric one may be inside another mod's.
        Component outerMsg = scopeMsg;
        Thread outerThread = scopeThread;
        String outerRaw = scopeRaw;
        String outerPlain = scopePlain;
        boolean reuse = inScope(message);
        if (!reuse) {
            openScope(message);
        }
        try {
            String plain = strip(message);
            if (plain.isBlank()) return;
            boolean duplicate;
            synchronized (ChatObserver.class) {
                duplicate = isRecentDuplicate(plain, System.currentTimeMillis(), source.startsWith("fabric"));
            }
            if (duplicate) return;
            for (Reader<Consumer<Component>> listener : LISTENERS) {
                try {
                    listener.target.accept(message);
                    listener.inRow = 0;
                } catch (Throwable t) {
                    failed(LISTENERS, listener, plain, t);
                }
            }
        } finally {
            if (!reuse) {
                scopeMsg = outerMsg;
                scopeThread = outerThread;
                scopeRaw = outerRaw;
                scopePlain = outerPlain;
            }
        }
    }

    /** How many listener or rewriter throws have been caught since the game started. */
    public static long failures() { return FAILURES.get(); }

    /** {@code "<listener>: <exception>"} for the most recent caught throw, or {@code null} if there has been none. */
    public static String lastFailure() { return lastFailure; }

    /** Caught throws per listener name (the class that registered the lambda, or the listener's own class). */
    public static java.util.Map<String, Long> failuresByListener() { return java.util.Map.copyOf(FAILURES_BY_LISTENER); }

    private static void failed(List<?> readers, Reader<?> reader, String plain, Throwable t) {
        String name = listenerName(reader.target);
        FAILURES.incrementAndGet();
        FAILURES_BY_LISTENER.merge(name, 1L, Long::sum);
        lastFailure = name + ": " + t;
        // Logged here, not through FeatureGuard.caught: this logger is kept out of bug reports, because the line quotes players.
        if (FeatureGuard.worthLogging(name, t)) {
            LOGGER.error("[ChatObserver] {} threw on \"{}\"", name, plain.replace('\n', ' '), t);
        }
        // Out of the list first: the notice is a chat line of its own.
        if (++reader.inRow >= MAX_IN_ROW && readers.remove(reader)) {
            FeatureGuard.switchedOff("Chat reader " + name.substring(name.lastIndexOf('.') + 1), MAX_IN_ROW);
        }
    }

    /** A lambda's class is {@code Owner$$Lambda/0x...}; the owner is the useful part. */
    static String listenerName(Object listener) {
        String n = listener == null ? "null" : listener.getClass().getName();
        int lambda = n.indexOf("$$Lambda");
        return lambda >= 0 ? n.substring(0, lambda) : n;
    }

    /** Must hold the class lock. Records {@code plain} when it is not a duplicate. */
    private static boolean isRecentDuplicate(String plain, long now, boolean fabric) {
        Iterator<Recent> it = RECENT.iterator();
        while (it.hasNext()) {
            if (now - it.next().atMs() > DEDUPE_WINDOW_MS) {
                it.remove();
            }
        }
        if (!fabric) {
            for (Iterator<Recent> rs = RECENT.iterator(); rs.hasNext(); ) {
                Recent r = rs.next();
                boolean recentIsShorter = r.plain().length() <= plain.length();
                String shorter = recentIsShorter ? r.plain() : plain;
                String longer = recentIsShorter ? plain : r.plain();
                if (r.plain().equals(plain) || (shorter.length() >= MIN_PREFIX_DEDUPE_LENGTH && longer.startsWith(shorter))) {
                    if (r.fabric()) {
                        rs.remove();
                    }
                    return true;
                }
            }
        }
        RECENT.addLast(new Recent(plain, now, fabric));
        while (RECENT.size() > 64) {
            RECENT.removeFirst();
        }
        return false;
    }

    /**
     * Exactly {@link ChatFormatting#stripFormatting} (null in, null out), without its regex when the string holds no
     * section sign, which is nearly always (tab-list and scoreboard Components carry color in Style). Tick handlers
     * strip every tab entry every tick, and the regex was most of that cost.
     */
    public static String stripCodes(String raw) {
        return raw == null || raw.indexOf('§') < 0 ? raw : ChatFormatting.stripFormatting(raw);
    }

    /** {@code message.getString()} with color codes stripped; made once per delivered line (see {@link #raw}). */
    public static String strip(Component message) {
        if (inScope(message)) {
            String p = scopePlain;
            if (p == null) {
                String raw = raw(message);
                String plain = stripCodes(raw);
                p = plain == null ? raw : plain;
                scopePlain = p;
            }
            return p;
        }
        String raw = message.getString();
        String plain = stripCodes(raw);
        return plain == null ? raw : plain;
    }

    /** The same stripping, trimmed, for a raw string that is not a chat line (item/entity names, container titles). */
    public static String strip(String raw) {
        if (raw == null) return "";
        String plain = stripCodes(raw);
        return (plain == null ? raw : plain).trim();
    }
}
