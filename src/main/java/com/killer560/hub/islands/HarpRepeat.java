package com.killer560.hub.islands;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLevelEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What Auto Melody's Harp does when a song is over (cheat build only). Repeat Song plays the song he started again until its
 * number is reached; Perfect All Songs plays each song of Melody's list that is not at 100% yet, a missed one again until it is.
 * Restart on Miss leaves a song at its first missed note and starts it again, however often it takes until a run is at 100%;
 * Hypixel counts a song left for nothing.
 *
 * <p>Hypixel closes the harp and says the score. Then the harp he used is used again with one press of his use key, only
 * while his crosshair is on it (nothing here turns or moves him), and where the harp opens the song list (a Personal Harp)
 * the song is clicked in it. One action a tick through {@link ActionGate}, at the pace of a player. Escape, the Emergency
 * Cancel Key, a click of his in the harp, another menu or another entity used stop it until he starts a song himself.
 */
final class HarpRepeat {

    private enum Step {
        /** Nothing until he uses a harp (or Melody) himself. */
        OFF,
        /** He did: the song or the song list that opens next is his. */
        READY,
        PLAYING,
        /** The score came, or the song was left at a miss: the harp is used again once the window is closed. */
        OVER,
        /** It was used: the song list, or at a public harp the song, opens next. */
        OPENING,
        LIST,
        /** A song was clicked in the list. */
        STARTING
    }

    private static final IslandConfig CFG = AutoHarpFeature.CFG;
    private static final Pattern SCORE = Pattern.compile("\\[Harp] You scored (\\d{1,3})% on (.+)!");
    /** A best score of 100% in a song's lore. A reward's "(100%)" and a "Score 100% on ..." are none. */
    private static final Pattern PERFECT = Pattern.compile("(?i)^(?!.*score 100%).*(?<![\\d(])100%(?!\\))");
    private static final Pattern COMPLETIONS = Pattern.compile("(?i)(perfect )?completions?:? ([\\d,]+)(?![\\d,%])");
    /** Slots of the list's songs; below them are its buttons. */
    private static final int SONG_SLOTS = 36;
    /** Ticks a window may take to open or to fill, and the score to come after the song closed. */
    private static final int WINDOW_TICKS = 100;
    /** Ticks his crosshair may be off the harp before the repeat is given up. */
    private static final int LOOK_TICKS = 200;
    private static final int MAX_PRESSES = 3;

    private static Step step = Step.OFF;
    /** Ticks left of the current wait; below 0 the ticks since it ended. */
    private static int wait;
    private static int presses;
    /** The list or song the current step is about. */
    private static Screen window;
    /** The last song list he saw, kept until the song starts: its lore holds the completions. */
    private static AbstractContainerMenu list;
    /** The harp he used last, and whether a song list opened since. A Personal Harp is several armor stands. */
    private static EntityType<?> harpType;
    private static Vec3 harpAt = Vec3.ZERO;
    private static boolean listSeen;
    /** His harp opens the song list, so another song can be picked. */
    private static boolean picksSongs;
    /** The song that plays or played last, and the one to start (null: the first that is not at 100%). */
    private static String song = "";
    private static String next;
    /** The song was picked by Perfect All Songs, not by him. */
    private static boolean picked;
    /** Songs this played at 100% in this world, for a list whose lore cannot be read. */
    private static final Set<String> PERFECTED = new HashSet<>();
    /** Counted runs of {@link #song}, and those since {@link #base} (its completions by its lore, -1 for none) was read. */
    private static int runs;
    private static int since;
    private static int base = -1;

    private HarpRepeat() {
    }

    static void register() {
        int bit = FeatureBits.register("Harp Repeat", () -> CFG.isEnabledRaw() || running());
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("HarpRepeat.tick", bit, HarpRepeat::tick));
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (screen instanceof AbstractContainerScreen<?> s && step != Step.OFF && on()) {
                onScreen(s);
            }
        });
        UseEntityCallback.EVENT.register((player, level, hand, entity, hit) -> {
            if (level.isClientSide() && on()) {
                onUse(entity);
            }
            return InteractionResult.PASS;
        });
        ChatObserver.subscribe(HarpRepeat::onChat);
        ClientLevelEvents.AFTER_CLIENT_LEVEL_CHANGE.register((client, level) -> {
            stop("the world changed");
            list = null;
            PERFECTED.clear();
        });
        MacroStop.register("Auto Melody's Harp", MacroStop.Kind.CLICK, HarpRepeat::running, HarpRepeat::stop);
    }

    private static boolean on() {
        return CFG.isEnabled() && (CFG.on("repeat") || CFG.on("perfectAll") || CFG.on("restartOnMiss"));
    }

    private static boolean running() {
        return step.compareTo(Step.READY) > 0;
    }

    private static void stop(String why) {
        if (running()) {
            ModChat.log("Auto Harp", ModChat.text("Repeat stopped: " + why + "."));
        }
        step = Step.OFF;
        window = null;
    }

    private static void fail(String why) {
        stop(why);
        ModChat.send("Auto Harp", ModChat.bad("Stopped: " + why + "."));
    }

    private static void go(Step to, int ticks) {
        step = to;
        wait = ticks;
    }

    private static int roll(int from, int to) {
        return ThreadLocalRandom.current().nextInt(from, to + 1);
    }

    /** An entity used, by his click or by {@link #press}. */
    private static void onUse(Entity entity) {
        if ((step == Step.OVER || step == Step.OPENING) && isHarp(entity)) {
            go(Step.OPENING, WINDOW_TICKS);
        } else {
            stop("you used something yourself");
            step = Step.READY;
            picked = false;
            harpType = entity.getType();
            harpAt = entity.position();
        }
        listSeen = false;
    }

    private static boolean isHarp(Entity e) {
        return e.getType() == harpType && e.position().distanceToSqr(harpAt) < 4;
    }

    private static void onScreen(AbstractContainerScreen<?> screen) {
        String title = ChatObserver.stripCodes(screen.getTitle().getString());
        boolean harp = AutoHarpFeature.isHarpTitle(title);
        if (!harp && !HarpHelperFeature.isListTitle(title)) {
            return;
        }
        ScreenMouseEvents.allowMouseClick(screen).register((x, event) -> {
            if (((AbstractContainerScreenAccessor) screen).killer560smod$getHoveredSlot() != null) {
                stop("your click");
                step = harp ? Step.OFF : Step.READY; // in the list he picks the song himself
                picked = false;
            }
            return true;
        });
        if (screen == window) { // resized
            return;
        }
        window = screen;
        if (harp) {
            onSong(title.substring("Harp - ".length()));
        } else {
            list = screen.getMenu();
            listSeen = true;
            if (step == Step.READY) {
                if (!CFG.on("perfectAll")) {
                    return;
                }
                next = null;
            }
            go(Step.LIST, roll(10, 20));
        }
    }

    private static void onSong(String name) {
        if (!name.equals(song)) {
            song = name;
            runs = 0;
            base = -1;
        }
        if (list != null) {
            for (Slot s : list.slots) {
                if (s.index < SONG_SLOTS && name.equals(ItemNbt.plainName(s.getItem()))) {
                    base = completions(ItemNbt.lore(s.getItem()));
                    since = 0;
                }
            }
            list = null;
        }
        picksSongs = listSeen;
        presses = 0;
        go(Step.PLAYING, WINDOW_TICKS);
    }

    private static void onChat(Component message) {
        if (step != Step.PLAYING) {
            return;
        }
        String text = ChatObserver.strip(message);
        Matcher score = SCORE.matcher(text);
        if (text.startsWith("[Harp] Song cancelled!")) {
            stop("you left the song");
        } else if (score.matches()) {
            onScore(score.group(1).equals("100"));
        }
    }

    private static void onScore(boolean perfect) {
        if (perfect) {
            PERFECTED.add(song);
        }
        if (CFG.on("repeat") && !(picked && CFG.on("perfectAll"))) {
            if (perfect || !CFG.on("perfectOnly")) {
                runs++;
                since++;
            }
            int have = CFG.num("count") == 1 && base >= 0 ? base + since : runs;
            if (CFG.num("stopAt") > 0 && have >= CFG.num("stopAt")) {
                runs = 0;
                stop(have + " of " + CFG.num("stopAt") + " done");
                return;
            }
            next = song;
        } else if (perfect && !(CFG.on("perfectAll") && picksSongs)) {
            stop("100%, and no other song to play here");
            return;
        } else {
            next = perfect ? null : song;
        }
        go(Step.OVER, roll(4, 10));
    }

    private static void tick(Minecraft mc) {
        if (!running()) {
            return;
        }
        if (!on() || mc.player == null) {
            stop("switched off");
            return;
        }
        Screen screen = McCompat.screen(mc);
        switch (step) {
            case PLAYING -> {
                if (screen != window) {
                    if (--wait <= 0) {
                        stop("no score came");
                    }
                } else if (CFG.on("restartOnMiss") && AutoHarpFeature.missed()) {
                    ModChat.log("Auto Harp", ModChat.text("A note was missed: left the song to start it again."));
                    next = song;
                    go(Step.OVER, roll(4, 10));
                    mc.player.closeContainer();
                }
            }
            case OVER -> press(mc, screen);
            case OPENING -> {
                if (--wait <= 0) {
                    go(Step.OVER, 0);
                }
            }
            case LIST -> pick(mc, screen);
            case STARTING -> {
                if (--wait <= 0) {
                    if (picksSongs) {
                        fail("the song did not open");
                    } else {
                        stop("the song waits at a harp");
                    }
                }
            }
            default -> {
            }
        }
    }

    /** One press of his use key once the song's window is gone and his crosshair is on the harp. */
    private static void press(Minecraft mc, Screen screen) {
        // Out of focus, the game opens its pause menu as soon as the harp closes. The server knows of none of its own menus.
        boolean away = screen instanceof PauseScreen && !mc.isWindowActive();
        if (screen != null && !away) {
            if (screen != window && screen instanceof AbstractContainerScreen<?>) {
                stop("another menu opened");
            }
            return;
        }
        if (--wait > 0) {
            return;
        }
        if (!(mc.hitResult instanceof EntityHitResult hit) || !isHarp(hit.getEntity())) {
            if (wait < -LOOK_TICKS) {
                fail("your crosshair is not on the harp");
            }
            return;
        }
        if (presses == MAX_PRESSES) {
            fail("the harp does not open");
            return;
        }
        if (ActionGate.hisClickQueued(mc.options.keyUse) || !ActionGate.tryAct(ActionGate.Actor.HARP_OPEN)) {
            return;
        }
        if (away) {
            McCompat.setScreen(mc, null);
        }
        presses++;
        wait = WINDOW_TICKS / 5; // onUse moves on; a press that reached nothing goes again
        Islands.tap(mc.options.keyUse);
    }

    /** Clicks the song in the list, once its items are there. */
    private static void pick(Minecraft mc, Screen screen) {
        if (screen != window) {
            stop("the song list closed");
            return;
        }
        if (--wait > 0) {
            return;
        }
        Slot found = null;
        List<String> foundLore = List.of();
        boolean filled = false;
        for (Slot s : list.slots) {
            List<String> lore = s.index < SONG_SLOTS ? ItemNbt.lore(s.getItem()) : List.of();
            if (found == null && isSong(lore)) {
                filled = true;
                String name = ItemNbt.plainName(s.getItem());
                if (next == null ? !isPerfect(lore) && !PERFECTED.contains(name) : next.equals(name)) {
                    found = s;
                    foundLore = lore;
                }
            }
        }
        if (found != null) {
            picked |= next == null;
            if (foundLore.contains("(Click the harp to play)")) {
                stop("the song waits at a harp");
            } else if (ActionGate.tryAct(ActionGate.Actor.ISLAND_HARP, screen)) {
                mc.gameMode.handleContainerInput(list.containerId, found.index, 0, ContainerInput.PICKUP, mc.player);
                go(Step.STARTING, WINDOW_TICKS);
            }
        } else if (filled && next == null) {
            stop("every song is at 100%");
        } else if (wait < -WINDOW_TICKS) {
            fail(next == null ? "the song list is empty" : next + " is not in the song list");
        }
    }

    private static boolean isSong(List<String> lore) {
        return lore.contains("Click to select song!") || lore.contains("Click for your first attempt!")
                || lore.contains("Song is selected!");
    }

    private static boolean isPerfect(List<String> lore) {
        for (String line : lore) {
            if (PERFECT.matcher(line).find()) {
                return true;
            }
        }
        return false;
    }

    /** The song's completions, or its 100% ones with Count Only 100% Runs, by its lore; -1 when that shows none. */
    private static int completions(List<String> lore) {
        for (String line : lore) {
            Matcher m = COMPLETIONS.matcher(line);
            if (m.find() && m.group(1) != null == CFG.on("perfectOnly")) {
                return Integer.parseInt(m.group(2).replace(",", ""));
            }
        }
        return -1;
    }
}
