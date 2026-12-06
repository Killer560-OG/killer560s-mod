package com.killer560.hub.partycommands;

import com.killer560.hub.partycommands.PartyCommandsConfig.Command;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.witherdragons.ServerTickClock;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text answers of the informational commands (!coords, !ping, !fps, ...); where and when they are sent is {@link PartyCommandsFeature}'s job. */
final class InfoReplies {

    /** Same tab-list "Area:"/"Dungeon:" line as {@code routes.SkyblockArea}. */
    private static final Pattern AREA_PATTERN = Pattern.compile("^(?:Area|Dungeon):\\s*(.{1,64})$");

    /** This mod's own Discord invite CODE (no URL: Hypixel's chat filter turns a link into "****"), for "!odin"/"!od"/"!killer560"/"!k560" (same one README.md and HomeMainTab carry). */
    private static final String DISCORD_INVITE_CODE = "hkQMF5fE84";

    private static final String[] CAT_FACTS = {
            "A group of cats is called a clowder.",
            "Cats sleep for about 12 to 16 hours a day.",
            "A cat's nose print is unique, like a human fingerprint.",
            "Cats have 32 muscles in each ear, so they can rotate their ears 180 degrees.",
            "A house cat can run about 30 miles per hour in short bursts.",
            "Cats can't taste sweetness because they lack the receptor for it.",
            "A cat's purr vibrates at 25 to 150 hertz, a range linked to bone and tissue healing.",
            "Cats have a third eyelid called the nictitating membrane.",
            "Adult cats meow almost only at humans; they rarely meow at each other.",
            "A cat can jump about six times its own body length in a single leap.",
            "Cats have about 230 bones, while humans have 206.",
            "A cat's whiskers are roughly as wide as its body and help it judge gaps.",
            "Cats see in light about six times dimmer than what humans need.",
            "Lions are the only big cats that live in groups, called prides.",
            "A tiger's stripes are on its skin as well as its fur.",
            "Cheetahs are the fastest land animal, reaching about 60 miles per hour.",
            "Cheetahs cannot fully retract their claws, unlike most other cats.",
            "Snow leopards can't roar, but they make a sound called a chuff.",
            "A lion's roar can be heard from about five miles away.",
            "Jaguars have the strongest bite of any big cat for their size.",
            "Ancient Egyptians held cats sacred, and harming one was a serious crime.",
            "Cats groom themselves for up to a third of their waking hours.",
            "A cat's rough tongue is covered in tiny hooks called papillae.",
            "Most cats are lactose intolerant, so cow's milk can upset their stomachs.",
            "Kittens are born blind and deaf, and open their eyes after about a week.",
            "A cat's heart beats about 140 to 220 times per minute.",
            "Cats walk by moving both legs on one side, then both on the other, like camels and giraffes.",
            "A cat's collarbone is not attached to other bones, so it can squeeze through tight gaps.",
            "Calico cats are almost always female because of how the color genes sit on the X chromosome.",
            "Cats can make over 100 different vocal sounds; dogs make about 10.",
            "Slow blinking at a cat is often read as a sign of trust, like a cat kiss.",
            "Black panthers are leopards or jaguars with extra dark pigment.",
            "The Maine Coon is one of the largest domestic cat breeds.",
            "A cat's sense of smell is about 14 times stronger than a human's.",
            "Cats use their whiskers to sense tiny changes in air currents.",
            "The oldest known pet cat burial, found in Cyprus, is about 9,500 years old.",
            "Pumas, also called cougars, can leap up to 18 feet straight up.",
            "Servals can jump nearly ten feet into the air to catch birds.",
            "Sand cats can live in deserts without drinking water for long stretches.",
            "Fishing cats are strong swimmers and hunt fish in wetlands.",
            "The smallest wild cat, the rusty-spotted cat, weighs around two to four pounds.",
            "Cats can rotate their ears independently to pinpoint where a sound comes from.",
            "A cat's eyes glow in the dark because of a reflective layer called the tapetum lucidum.",
            "Kneading with their paws is a habit kittens keep from nursing.",
            "Cats spend a lot of time scratching to shed old claw sheaths and mark territory.",
            "Tigers are strong swimmers and often cool off in rivers and lakes.",
            "Leopards often carry prey up into trees to keep it from scavengers.",
            "Domestic cats are descended from the African wildcat.",
            "A cat can usually land on its feet thanks to its righting reflex.",
            "Most house cats have a normal body temperature of about 101 degrees Fahrenheit.",
    };

    private static final String[] EIGHT_BALL_RESPONSES = {
            "It is certain", "It is decidedly so", "Without a doubt",
            "Yes definitely", "You may rely on it", "As I see it, yes",
            "Most likely", "Outlook good", "Yes", "Signs point to yes",
            "Reply hazy try again", "Ask again later", "Better not tell you now",
            "Cannot predict now", "Concentrate and ask again", "Don't count on it",
            "My reply is no", "My sources say no", "Outlook not so good", "Very doubtful"
    };

    /** Server-tick timestamps for the last {@link #TPS_WINDOW_MS}, fed by {@link ServerTickClock}. */
    private static final Deque<Long> TICK_TIMES = new ArrayDeque<>();
    static final long TPS_WINDOW_MS = 5_000L;

    private InfoReplies() {
    }

    static void register() {
        ServerTickClock.register();
        com.killer560.hub.util.PerTickServerClock.register();
        com.killer560.hub.util.PerTickServerClock.subscribe(InfoReplies::onServerTick);
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PartyCommands.InfoReplies", client -> pruneTicks()));
    }

    /** The line to post for an informational command, or null when there is nothing honest to say. */
    static String reply(Command command) {
        Minecraft client = Minecraft.getInstance();
        return switch (command) {
            case COORDS -> client.player == null ? null : String.format(Locale.US, "%.0f, %.0f, %.0f",
                    client.player.getX(), client.player.getY(), client.player.getZ());
            case PING -> {
                // Measured round trip; the tab-list latency is always 1 on Hypixel (see util/PingTracker).
                int ping = com.killer560.hub.util.PingTracker.bestMs();
                yield ping >= 0 ? "Current Ping: " + ping + "ms" : null;
            }
            case FPS -> "Current FPS: " + client.getFps();
            case TIME -> "Current Time: " + ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z"));
            case HOLDING -> {
                if (client.player == null) {
                    yield null;
                }
                String name = client.player.getMainHandItem().getHoverName().getString();
                String stripped = ChatFormatting.stripFormatting(name);
                yield "Holding: " + (stripped != null ? stripped : name);
            }
            case COINFLIP -> Math.random() < 0.5 ? "heads" : "tails";
            case EIGHT_BALL -> EIGHT_BALL_RESPONSES[(int) (Math.random() * EIGHT_BALL_RESPONSES.length)];
            case DICE -> String.valueOf(1 + (int) (Math.random() * 6));
            case CAT_FACT -> CAT_FACTS[(int) (Math.random() * CAT_FACTS.length)];
            case TPS -> tpsReply();
            case LOCATION -> locationReply(client);
            case DISCORD -> "killer560's Mod Discord invite code: " + DISCORD_INVITE_CODE;
            default -> null;
        };
    }

    private static void onServerTick() {
        if (!com.killer560.hub.util.PerTickServerClock.trusted()) {
            return; // a client-tick fire, not the server
        }
        TICK_TIMES.addLast(System.currentTimeMillis());
        while (TICK_TIMES.size() > 200) {
            TICK_TIMES.pollFirst();
        }
    }

    private static void pruneTicks() {
        long now = System.currentTimeMillis();
        while (!TICK_TIMES.isEmpty() && now - TICK_TIMES.peekFirst() > TPS_WINDOW_MS) {
            TICK_TIMES.pollFirst();
        }
    }

    /** Only a real number while the server drives the clock with its own pings; otherwise says so. */
    private static String tpsReply() {
        if (!com.killer560.hub.util.PerTickServerClock.trusted() || TICK_TIMES.size() < 2) {
            return "TPS: Unknown (server isn't ping-driven right now)";
        }
        long spanMs = TICK_TIMES.peekLast() - TICK_TIMES.peekFirst();
        if (spanMs <= 0) return "TPS: Unknown";
        double tps = Math.min(20.0, (TICK_TIMES.size() - 1) * 1000.0 / spanMs);
        return String.format(Locale.US, "TPS: %.1f", tps);
    }

    private static String locationReply(Minecraft client) {
        if (client.getConnection() == null) return null;
        for (PlayerInfo info : client.getConnection().getListedOnlinePlayers()) {
            String plain = com.killer560.hub.util.TabText.plain(info);
            if (plain == null) continue;
            Matcher m = AREA_PATTERN.matcher(plain.trim());
            if (m.matches()) return "Location: " + m.group(1).trim();
        }
        return null;
    }
}
