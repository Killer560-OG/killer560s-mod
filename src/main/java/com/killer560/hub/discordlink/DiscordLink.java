package com.killer560.hub.discordlink;

import com.google.gson.JsonObject;
import com.killer560.hub.relay.RelayCalls;
import com.killer560.hub.shared.SharedRecords;
import net.minecraft.client.Minecraft;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Discord Link: a verified link between this Minecraft account and the player's Discord, held by the relay (killer560s-mod-relay
 * src/discordlink.ts), never in a file here. {@link #start} asks for a one-time code (10 minutes) the player types as
 * {@code /link code:<code>}; while it is live the relay is polled every {@value #POLL_S} s. Calls run on {@link RelayCalls}'
 * pool, never the render thread; changes reach the watching screen through {@link #watch} on the client thread.
 * Service key {@code discordlink-relay} (read on every call) points it at a fake.
 */
public final class DiscordLink {

    public enum State { UNKNOWN, WORKING, NOT_LINKED, CODE, LINKED, ERROR }

    public static final String SERVICE = "discordlink-relay";
    static final int POLL_S = 8;

    private static volatile State state = State.UNKNOWN;
    private static volatile String code = "";
    private static volatile long codeExpiresAt;
    private static volatile String discordName = "";
    private static volatile String error = "";
    /** Bumped by every start, refresh, unlink and account switch, so an older reply is dropped and an older poll loop stops. */
    private static volatile int generation;
    private static volatile Runnable watcher;

    static {
        SharedRecords.onAccountChange(DiscordLink::forget); // the link, the code and the name belong to one account
    }

    private DiscordLink() {
    }

    public static State state() {
        return state;
    }

    public static String code() {
        return code;
    }

    /** Minutes left on the live code, at least 1 while it lives. */
    public static long codeMinutesLeft() {
        return Math.max(1, (codeExpiresAt - System.currentTimeMillis() + 59_999) / 60_000);
    }

    public static String discordName() {
        return discordName;
    }

    public static String error() {
        return error;
    }

    /** What the player types in Discord. */
    public static String command() {
        return "/link code:" + code;
    }

    /** The one screen to tell about changes (the card or the tour); it checks it is still open itself. */
    public static void watch(Runnable onChange) {
        watcher = onChange;
    }

    /** A new one-time code (replacing a live one); also learns whether the account is already linked. */
    public static void start() {
        int gen = ++generation;
        set(State.WORKING);
        RelayCalls.call(SERVICE, "POST", "/discord-link/start", new JsonObject()).thenAccept(r -> {
            if (gen != generation) {
                return;
            }
            if (!r.ok() || !r.body().has("code")) {
                fail(r);
                return;
            }
            code = r.body().get("code").getAsString();
            codeExpiresAt = r.body().get("expiresAt").getAsLong();
            readLinked(r.body());
            set(State.CODE);
            poll(gen);
        });
    }

    /** Asks the relay whether this account is linked (the Check Status button). */
    public static void refresh() {
        int gen = ++generation; // the newest press wins; an older poll loop stops
        State before = state;
        set(State.WORKING);
        RelayCalls.call(SERVICE, "GET", "/discord-link/status", null).thenAccept(r -> {
            if (gen != generation) {
                return;
            }
            if (!r.ok()) {
                fail(r);
                return;
            }
            boolean linked = readLinked(r.body());
            boolean stillCode = !linked && before == State.CODE && codeLive();
            set(linked ? State.LINKED : stillCode ? State.CODE : State.NOT_LINKED);
            if (stillCode) {
                poll(gen); // the old loop stopped with the generation bump
            }
        });
    }

    /** Deletes the link (and any live code) on the relay. */
    public static void unlink() {
        int gen = ++generation;
        set(State.WORKING);
        RelayCalls.call(SERVICE, "POST", "/discord-link/unlink", new JsonObject()).thenAccept(r -> {
            if (gen != generation) {
                return;
            }
            if (!r.ok()) {
                fail(r);
                return;
            }
            discordName = "";
            code = "";
            set(State.NOT_LINKED);
        });
    }

    private static boolean codeLive() {
        return !code.isEmpty() && System.currentTimeMillis() < codeExpiresAt;
    }

    /** Status polls while the code lives; stops once linked, expired, or a newer start/unlink began. */
    private static void poll(int gen) {
        CompletableFuture.delayedExecutor(POLL_S, TimeUnit.SECONDS).execute(() -> {
            if (gen != generation || state != State.CODE) {
                return;
            }
            if (!codeLive()) {
                code = "";
                set(State.NOT_LINKED);
                return;
            }
            RelayCalls.call(SERVICE, "GET", "/discord-link/status", null).thenAccept(r -> {
                if (gen != generation || state != State.CODE) {
                    return;
                }
                if (r.ok() && readLinked(r.body())) {
                    code = "";
                    set(State.LINKED);
                } else {
                    poll(gen); // a failed poll just tries again; the code's own expiry ends the loop
                }
            });
        });
    }

    /** Reads {@code linked} from a reply: true (and the name kept) when the account is linked. */
    private static boolean readLinked(JsonObject body) {
        if (body.has("linked") && body.get("linked").isJsonObject()) {
            JsonObject l = body.getAsJsonObject("linked");
            discordName = l.has("discordName") ? l.get("discordName").getAsString() : "";
            return true;
        }
        discordName = "";
        return false;
    }

    /** No HTTP answer reads "couldn't reach the relay", not a socket message; a relay answer keeps its own reason. */
    private static void fail(RelayCalls.Reply r) {
        String why = r.error();
        error = r.status() < 0 || why == null || why.isBlank() ? "couldn't reach the relay" : why;
        set(State.ERROR);
    }

    private static void set(State s) {
        state = s;
        Runnable w = watcher;
        if (w != null) { // with no card open there is nobody to tell, and a reset off the game thread must not ask for the client
            Minecraft.getInstance().execute(w);
        }
    }

    /** Back to "not checked yet": no code, no name, and any reply or poll loop on its way stopped. */
    private static void forget() {
        generation++;
        code = "";
        codeExpiresAt = 0;
        discordName = "";
        error = "";
        set(State.UNKNOWN);
    }

    /** Test hook: {@link #forget}, and no watcher. */
    public static void resetForTest() {
        watcher = null;
        forget();
    }
}
