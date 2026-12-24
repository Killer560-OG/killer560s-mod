package com.killer560.hub.lowball;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.pathfinding.IslandDetector;
import com.killer560.hub.relay.HypixelLocation;
import com.killer560.hub.util.AutoHooks;
import com.killer560.hub.util.JoinDefer;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.OutgoingChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Lowball Ads' Auto In New Hub (cheat build only): the next saved line goes out once on each SkyBlock hub server he
 * arrives on, 2 to 4 seconds after its world is up. Everything is decided in that world: a line that cannot go out there
 * is dropped, never kept for the next one. It goes as {@code /ac}, so a party or guild chat channel never gets it.
 */
final class AutoLowballAds {

    /** From the world being up: how long the purse, a closed menu and a moment of standing still are waited for. */
    private static final long GIVE_UP_MS = 15_000;
    /** A hub server that got a line this recently gets no other. */
    private static final long SAME_HUB_MS = 600_000;
    /** His own line is back within a ping when Hypixel took it. */
    private static final long ANSWER_MS = 10_000;
    /** Refused, but the next hub may go: his line was the same as the last one, or too soon. */
    private static final String[] SKIPS = {"You cannot say the same message twice!", "You are sending commands too fast!", LowballAds.REFUSAL};
    private static final String[] REFUSALS = {"You are currently muted", "Blocked excessive spam!", "Advertising is against the rules.",
            "We blocked your comment"};

    private static Object level;
    /** This world's line is still to be decided. */
    private static boolean waiting;
    /** When it is due, 0 until the world is up; and when it is dropped. */
    private static long dueMs, dropMs;
    /** This world's server once known, and the last world's. */
    private static String server, lastServer;
    /** Server to when it got an ad, by itself or by his own press. Ads are seconds apart, so 10 minutes hold few. */
    private static final Map<String, Long> SENT = new HashMap<>();
    /** The line Hypixel has not answered yet. */
    private static String unanswered;
    private static long sentMs;
    private static boolean stopped;

    private AutoLowballAds() {
    }

    static void tick(Minecraft client, LowballConfig cfg) {
        if (client.level != level) {
            level = client.level;
            lastServer = server == null ? lastServer : server;
            server = unanswered = null;
            dueMs = 0;
            waiting = !stopped;
        }
        if (!cfg.isAds() || !cfg.isAutoSend() || AutoHooks.cheatsDisabled.getAsBoolean()) {
            waiting = stopped = false;
            unanswered = null;
            return;
        }
        long now = System.currentTimeMillis();
        if (unanswered != null && now - sentMs > ANSWER_MS) {
            stop("your last ad never showed up in chat");
        }
        if (!waiting || !JoinDefer.settled()) {
            return;
        }
        if (dueMs == 0) {
            dueMs = now + ThreadLocalRandom.current().nextInt(2001);
            dropMs = now + GIVE_UP_MS - JoinDefer.SETTLE_MS;
        }
        if (now >= dueMs) {
            waiting = now < dropMs && !(McCompat.screen(client) instanceof ChatScreen) && !decide(client, cfg, now);
        }
    }

    /** True once this world is done with: its line is out, or it gets none. False to look again next tick. */
    private static boolean decide(Minecraft client, LowballConfig cfg, long now) {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return true;
        }
        if (server == null) {
            HypixelLocation.tick(client, true);
            String id = HypixelLocation.lobbyKey();
            if (id == null || id.equals(lastServer)) {
                return false;
            }
            server = id;
        }
        IslandDetector.tick(client); // only Pathfinding ticks it, and a custom jar may leave that out
        String island = IslandDetector.islandName();
        if (island.isEmpty()) {
            return false;
        }
        if (!island.equalsIgnoreCase("Hub") || now - SENT.getOrDefault(server, 0L) < SAME_HUB_MS) {
            return true;
        }
        // A line out of an open menu can close it, and one mid-walk draws experimental Grim's ChatC.
        if (McCompat.screen(client) != null || !OutgoingChat.standingStill()) {
            return false;
        }
        int at = LowballAds.turn(cfg);
        String line = at < 0 ? null : LowballAds.fill(cfg.adLines().get(at));
        if (line == null) {
            return false;
        }
        if (LowballAds.cooldownLeft() <= 0 && OutgoingChat.command("ac " + line)) {
            LowballAds.sent(cfg, at);
            sentHere();
            sentMs = now;
            unanswered = line;
        }
        return true;
    }

    /** An ad went out on this server, so it gets no other for a while. */
    static void sentHere() {
        long now = System.currentTimeMillis();
        SENT.values().removeIf(t -> now - t >= SAME_HUB_MS);
        HypixelLocation.tick(Minecraft.getInstance(), true);
        String id = HypixelLocation.lobbyKey();
        if (id != null) {
            SENT.put(id, now);
        }
    }

    /** What Hypixel says to the line just sent: his own line back, or a refusal. */
    static void onChat(String plain) {
        if (unanswered == null) {
            return;
        }
        boolean refused = Arrays.stream(REFUSALS).anyMatch(plain::startsWith);
        if (refused || Arrays.stream(SKIPS).anyMatch(plain::startsWith)) {
            unanswered = null;
            SENT.remove(server);
            if (refused) {
                stop("Hypixel refused your ad");
            }
        } else if (plain.contains(Minecraft.getInstance().getUser().getName() + ": ") || plain.endsWith(unanswered)) {
            unanswered = null;
        }
    }

    private static void stop(String why) {
        unanswered = null;
        stopped = true;
        ModChat.send(LowballAds.FEATURE, ModChat.bad("Auto send stopped: " + why + ". Switch Lowball Ads off and on to start it again."));
    }

    /** Testkit: forgets every hub and the stop; the world he is in gets no line. */
    static void resetForTest() {
        waiting = stopped = false;
        server = lastServer = unanswered = null;
        SENT.clear();
    }
}
