package com.killer560.hub.dungeonqueue;

import com.killer560.hub.leapmenu.PartyTracker;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Auto Requeue: after Requeue Delay seconds from the "{@code > EXTRA STATS <}" end-of-run line, sends {@code /instancerequeue}
 * unless requeueing was disabled meanwhile. A party leave / kick / disband message skips the next requeue (cleared on world
 * change); a "!dt" skips the next run's end, wherever it was typed. At most one requeue per world plus one retry when Hypixel
 * refuses it to a dead player, dropped on disconnect or when the feature is turned off.
 */
public final class DungeonQueueFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-dungeonqueue");
    private static final String FEATURE = "Auto Requeue";

    private static final Pattern EXTRA_STATS = Pattern.compile("(?m)^\\s*> EXTRA STATS <\\s*$");

    private static final String NAME = "(?:\\[[^]]*?] ?)?\\w{1,16}";
    /** Party removeMember + disband patterns (both post {@code PartyEvent.Leave}). */
    private static final List<Pattern> PARTY_LEAVE = List.of(
            Pattern.compile("^" + NAME + " has left the party\\.$"),
            Pattern.compile("^" + NAME + " has been removed from the party\\.$"),
            Pattern.compile("^Kicked " + NAME + " because they were offline\\.$"),
            Pattern.compile("^" + NAME + " was removed from your party because they disconnected\\.$"),
            Pattern.compile("^The party was transferred to " + NAME + " because " + NAME + " left$"),
            Pattern.compile("^" + NAME + " has disbanded the party!$"),
            Pattern.compile("^You have been kicked from the party by " + NAME + "$"),
            Pattern.compile("^The party was disbanded because all invites expired and the party was empty\\.$"),
            Pattern.compile("^The party was disbanded because the party leader disconnected\\.$"),
            Pattern.compile("^You left the party\\.$"),
            Pattern.compile("^You are not currently in a party\\.$"));

    private static final String NOT_CREATOR = "Only the instance creator can re-queue!";
    private static final Pattern YOU_JOINED_PARTY = Pattern.compile("^You have joined " + NAME + "'s? party!$");
    /** Hypixel's answer to a dead player's requeue; it works once Hypixel offers the re-queue line. */
    private static final String SPECTATOR = "You are not allowed to use that command as a spectator!";
    private static final Pattern REQUEUE_OFFER = Pattern.compile("^Click HERE to re-queue into .+!$");
    /** A refusal this long after our send is taken as its answer. */
    private static final int REPLY_TICKS = 60;
    private static boolean disableRequeue = false;
    /** A "!dt" is waiting for the next run's end; kept across world changes (it is often typed before the dungeon loads). */
    private static boolean downtimeSkip = false;
    private static boolean requeuedThisRun = false;
    /** Ticks since our /instancerequeue went out, -1 when none this world. */
    private static int sinceSend = -1;
    private static boolean retried = false;
    private static boolean waitOffer = false;
    private static boolean offerSeen = false;
    /** The server said "Only the instance creator can re-queue!": nothing is sent again until the party changes. */
    private static boolean notCreator = false;
    private static int pendingTicks = -1;
    private static Object lastLevel;

    private DungeonQueueFeature() {
    }

    public static void register() {
        ChatObserver.subscribe(DungeonQueueFeature::onChat);
        PvJoinLink.register();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("DungeonQueueFeature.tick", DungeonQueueFeature::tick));
    }

    private static void onChat(Component message) {
        DungeonQueueConfig cfg = DungeonQueueConfig.getInstance();
        if (!cfg.isEnabled()) {
            return;
        }
        String plain = ChatObserver.strip(message);

        if (SPECTATOR.equals(plain.trim())) {
            if (sinceSend >= 0 && sinceSend <= REPLY_TICKS && !retried) {
                retried = true;
                // Once Hypixel has offered the re-queue the retry goes 3 s later, else on its offer line.
                if (offerSeen) {
                    pendingTicks = 60;
                } else {
                    waitOffer = true;
                }
                ModChat.log(FEATURE, ModChat.text("Refused while dead - retrying when Hypixel offers the re-queue."));
            }
            return;
        }
        if (REQUEUE_OFFER.matcher(plain.trim()).matches()) {
            offerSeen = true;
            if (waitOffer) {
                waitOffer = false;
                pendingTicks = 0;
            }
            return;
        }
        if (NOT_CREATOR.equals(plain.trim())) {
            notCreator = true;
            return;
        }
        if (YOU_JOINED_PARTY.matcher(plain.trim()).matches()) {
            notCreator = false;
            return;
        }

        if (EXTRA_STATS.matcher(plain).find()) {
            if (requeuedThisRun) {
                return;
            }
            requeuedThisRun = true;
            if (disableRequeue || downtimeSkip) {
                String why = downtimeSkip ? "downtime was requested" : "a party member left";
                disableRequeue = false;
                downtimeSkip = false;
                ModChat.send(FEATURE, ModChat.text("Skipped - " + why + "."));
                return;
            }
            pendingTicks = cfg.getDelaySeconds() * 20;
            return;
        }

        String trimmed = plain.trim();
        if (PARTY_LEAVE.stream().anyMatch(p -> p.matcher(trimmed).matches())) {
            notCreator = false;
            if (cfg.isDisableOnLeave()) {
                disableRequeue = true;
                if (pendingTicks >= 0) {
                    pendingTicks = -1;
                    ModChat.send(FEATURE, ModChat.text("Canceled - a party member left."));
                }
            }
        }
    }

    /** Called by Party Commands' "!dt": skips the pending requeue (or its retry on Hypixel's offer), else the next run's.
     *  Safe to call at any time. */
    public static void skipRequeueForThisRun() {
        if (pendingTicks >= 0 || waitOffer) {
            pendingTicks = -1;
            waitOffer = false;
            ModChat.send(FEATURE, ModChat.text("Skipped - downtime was requested."));
        } else {
            downtimeSkip = true;
        }
    }

    /** Party Commands' "!undt" left no downtime: the next run requeues again. */
    public static void downtimeCleared() {
        downtimeSkip = false;
    }

    private static void tick(Minecraft client) {
        if (client.player == null || client.level == null) {
            pendingTicks = -1;
            lastLevel = null;
            return;
        }
        if (client.level != lastLevel) {
            lastLevel = client.level;
            disableRequeue = false;
            requeuedThisRun = false;
            sinceSend = -1;
            retried = waitOffer = offerSeen = false;
            pendingTicks = -1; // a requeue armed in the old world must not fire in the next one (e.g. left to the lobby within the delay)
        }
        if (sinceSend >= 0 && sinceSend <= REPLY_TICKS) {
            sinceSend++;
        }
        if (pendingTicks < 0) {
            return;
        }
        if (!DungeonQueueConfig.getInstance().isEnabled()) {
            pendingTicks = -1;
            return;
        }
        if (pendingTicks-- > 0) {
            return;
        }
        pendingTicks = -1;
        if (disableRequeue || notCreator || PartyTracker.knownNotLeader()) {
            return;
        }
        LOGGER.info("[AutoRequeue] Sending /instancerequeue");
        client.player.connection.sendCommand("instancerequeue");
        sinceSend = 0;
    }
}
