package com.killer560.hub.islands;

import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PingTracker;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;

import java.util.Arrays;

/**
 * Auto Melody's Harp (cheat build only; brought over from staging-islands): while a
 * "Harp - &lt;song&gt;" menu is the open screen, plays its notes. Notes fall down seven columns; a note is played by
 * middle-clicking its column's slot in the click row (slots 37-43) while that slot shows a Block of Quartz.
 * One click a tick at most, through {@link ActionGate} ({@code ISLAND_HARP}), container clicks only. It never
 * moves or turns you, and a server correction changes nothing here.
 *
 * <p>Timing: a click lands on the server one ping after it is sent, and a note stays in the click row for one step of
 * the falling rows. When the lead is over {@link #LATEST_AT_ONCE_MS} the click goes {@code k} rows early, from the wool note
 * {@code k} rows above the click row; the lead is the measured ping (Auto Detect Ping; capped by the clicks' own
 * click-to-pling round trips) plus the manual offset. Auto
 * Detect Lag measures the step from how the note rows actually advance (the mean of the last few, a stalled step left
 * out), so a laggy server's slower steps are followed; with it off the step is assumed {@link #NOMINAL_STEP_MS}. An
 * early click is timed from when the step's slot packets reached the network thread, to land {@link #AIM_MS} into its
 * note's step (or at once when that is already past, up to {@link #LATEST_AT_ONCE_MS}), on the first frame it falls
 * due, never by client ticks: a tick-timed click landed anywhere from the step before to the very end of the note's
 * step, as the client's ticks fell (harpmiss-1122). {@link HarpBoard} reads the board from the slot packets
 * (AutoHarpSlotMixin): a note is clicked on the first packet of the step that brings it to the click row, so one a server
 * lag leaves there for only a tick is still reached, and a clicked note stays clicked as it falls and until it is gone.
 * It writes nothing in chat: a song's start and stop go to the log, like each click. What comes after a song or a miss
 * is {@link HarpRepeat}'s.
 * Automation: can get you banned; keep it off on the main server.
 */
public final class AutoHarpFeature {

    public static final IslandConfig CFG = IslandConfig.of("island", "autoharp")
            .flag("detectLag", true).flag("detectPing", true).num("offset", 0, -300, 300)
            .flag("perfectAll", false).flag("repeat", false).num("count", 0, 0, 1).num("stopAt", 0, 0, 1_000_000)
            .flag("perfectOnly", false).flag("restartOnMiss", false);

    static final int FIRST_SLOT = 37;
    static final int COLUMNS = 7;
    /** The last slot of the marks of missed notes, one row under the click row. */
    private static final int LAST_MARK = 52;
    /** Rows above the click row that hold falling notes (slots 1-7, 10-16, 19-25, 28-34). */
    static final int MAX_EARLY = 4;
    /** Assumed ms between steps of the falling rows until (or unless) it is measured. */
    static final long NOMINAL_STEP_MS = 250;
    private static final int RING = 8;
    /** An early click aims to reach the server this far into its note's step (one server tick of room both ways). */
    static final long AIM_MS = 50;
    /** The latest into its step a click sent the moment its board arrives may land; past it the click goes a row earlier
     *  and waits instead, so a wait never runs within a few frames of the next board (which moves its note on). */
    private static final long LATEST_AT_ONCE_MS = 140;
    /** Ms of lead change the early-row count ignores, so a jittering ping does not flip it note to note. */
    private static final long ROWS_HYSTERESIS_MS = 20;
    /** Send times (ms) of clicks whose pling (Hypixel answers every harp click with one, hit or not) has not come back,
     *  oldest first. */
    private static final long[] SENT = new long[8];
    private static int sentHead;
    private static int sentCount;
    /** Click-to-pling round trips of the last few clicks and when each came: the time a click really takes to be
     *  handled. The lead never goes above the shortest fresh one, so a click never goes so early that a normal trip lands
     *  it before its note (autoharp-misses-1124: his pong read 200 ms while his clicks were answered in 91-114 ms, and
     *  notes 42-43 were handled a server tick before they reached the click row). A trip that just got longer is not
     *  followed: his were single clicks, never the next one, and following them sent later clicks early. Sixteen (about
     *  the 3 s freshness at harp speed): each trip carries up to a server tick of wait, and after a spiked click and the
     *  clicks queued behind it only half of eight were normal, so the shortest read 65 ms long and an early click landed
     *  a row early (testkit 1124-autoharp-spike-own). */
    private static final long[] RTT = new long[16];
    private static final long[] RTT_AT = new long[16];
    private static int rttNext;
    private static int plings;
    private static final long RTT_FRESH_MS = 3000;

    private static ClientTickEvents.EndTick guardedTick;
    /** Network-thread arrival of the last harp slot packets and plings, looked up by the packet when the render thread
     *  handles it. A pling timed on the render thread read its trip a frame or more long against a board timed on the
     *  network thread, and that surplus sent clicks a row early (autoharp-misses-1124 fix10). */
    private static final NetStamps SLOT_NET = new NetStamps();
    private static final NetStamps SOUND_NET = new NetStamps();
    /** Harness: the longest a pling waited between the network thread and the render thread since the harp opened. */
    private static long plingWaitMax;
    /** When the next early click falls due (ms), for the frame check; 1 when a changed board has to be timed, 0 for none. */
    private static long frameDueMs;
    private static final HarpBoard BOARD = new HarpBoard();
    private static volatile int lastContainer = -1;
    private static volatile boolean active;
    private static int lastSteps;
    private static long lastStepMs;
    private static final long[] gaps = new long[RING];
    private static int gapCount;
    private static final long[] SORTED = new long[RING];
    private static long measuredStep = NOMINAL_STEP_MS;
    private static int gapNext;
    private static int clicks;
    private static int earlyClicks;
    /** {@link #clicks} and {@link #earlyClicks} when this song started. */
    private static int songClicks;
    private static int songEarly;
    private static int lastEarlyRows;

    private AutoHarpFeature() {
    }

    public static void register() {
        int bit = FeatureBits.register("Auto Melody's Harp", CFG::isEnabledRaw);
        PingTracker.addDemand(() -> CFG.isEnabledRaw() && CFG.on("detectPing") && active);
        guardedTick = FeatureGuard.end("AutoHarpFeature.tick", bit, AutoHarpFeature::tick);
        ClientTickEvents.END_CLIENT_TICK.register(guardedTick);
        // An early click goes on the first frame after it falls due, not up to a client tick later.
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (isHarpTitle(screen.getTitle().getString())) {
                ScreenEvents.afterExtract(screen).register((x, g, mx, my, delta) -> {
                    if (frameDueMs != 0 && System.nanoTime() / 1_000_000L >= frameDueMs) {
                        frameDueMs = 0;
                        guardedTick.onEndTick(client);
                    }
                });
            }
        });
    }

    static boolean isHarpTitle(String title) {
        return title != null && title.startsWith("Harp - ") && title.length() < 64;
    }

    private static String path(ItemStack s) {
        return s.isEmpty() ? "" : BuiltInRegistries.ITEM.getKey(s.getItem()).getPath();
    }

    /** The slots {@link HarpBoard} reads: columns 1-7 of the four falling rows, the click row and the marks under it. */
    private static boolean isBoard(int slot) {
        return slot > 0 && slot <= LAST_MARK && slot % 9 >= 1 && slot % 9 <= COLUMNS;
    }

    private static void read(int slot, ItemStack item, long at) {
        BOARD.slot(slot, path(item).endsWith(slot / 9 == FIRST_SLOT / 9 ? "quartz_block" : "_wool"), at);
    }

    private static void readAll(AbstractContainerMenu menu, long at) {
        for (int slot = 1; slot <= Math.min(LAST_MARK, menu.slots.size() - 1); slot++) {
            if (isBoard(slot)) {
                read(slot, menu.slots.get(slot).getItem(), at);
            }
        }
    }

    /** From AutoHarpSlotMixin at the HEAD of every slot packet: the network-thread call records when it arrived. */
    public static void onSlotHead(Object packet, int containerId, int slot) {
        if (active && containerId == lastContainer && isBoard(slot) && !Minecraft.getInstance().isSameThread()) {
            SLOT_NET.put(packet, System.nanoTime() / 1_000_000L);
        }
    }

    /** From AutoHarpSlotMixin on the render thread, the packet handled: a note it brought to the click row is clicked at
     *  once, up to a client tick sooner than the tick's end would. With more slot packets here already the last of them
     *  decides: a server catching up may have moved the note on, and a click on a note that is gone is a wrong one. */
    public static void onSlot(Object packet, int containerId, int slot, ItemStack item) {
        if (active && containerId == lastContainer && isBoard(slot)) {
            read(slot, item, SLOT_NET.take(packet, System.nanoTime() / 1_000_000L));
            if (SLOT_NET.drained()) {
                look();
            }
        }
    }

    /** From AutoHarpSlotMixin on the render thread: a contents packet set every slot. */
    public static void onContent(int containerId) {
        Minecraft client = Minecraft.getInstance();
        if (active && containerId == lastContainer && client.player != null
                && client.player.containerMenu.containerId == containerId) {
            readAll(client.player.containerMenu, System.nanoTime() / 1_000_000L);
            look();
        }
    }

    /** Whether the song it plays has a missed note, by the harp's own mark. */
    static boolean missed() {
        return active && BOARD.missed(System.nanoTime() / 1_000_000L);
    }

    private static void look() {
        if (BOARD.waiting(0) != 0) {
            guardedTick.onEndTick(Minecraft.getInstance());
        } else {
            frameDueMs = 1;
        }
    }

    /** From AutoHarpSlotMixin at the HEAD of every sound packet: the network-thread call records when a pling arrived. */
    public static void onSoundHead(ClientboundSoundPacket packet) {
        if (active && !Minecraft.getInstance().isSameThread() && isPling(packet)) {
            SOUND_NET.put(packet, System.nanoTime() / 1_000_000L);
        }
    }

    private static boolean isPling(ClientboundSoundPacket packet) {
        return "block.note_block.pling".equals(packet.getSound().value().location().getPath());
    }

    /** Packets with their network-thread arrival (ms), several steps' worth; the render thread takes a packet's time back. */
    private static final class NetStamps {
        private final Object[] packets = new Object[64];
        private final long[] ms = new long[64];
        private int next;

        synchronized void put(Object packet, long now) {
            packets[next] = packet;
            ms[next] = now;
            next = (next + 1) % ms.length;
        }

        synchronized long take(Object packet, long fallback) {
            for (int i = 0; i < ms.length; i++) {
                if (packets[i] == packet) {
                    packets[i] = null;
                    return ms[i];
                }
            }
            return fallback;
        }

        /** Whether the newest packet was taken. */
        synchronized boolean drained() {
            return packets[(next + ms.length - 1) % ms.length] == null;
        }
    }

    private static void tick(Minecraft client) {
        if (!CFG.isEnabled() || client.player == null || client.gameMode == null
                || !(com.killer560.hub.compat.McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)
                || !isHarpTitle(screen.getTitle().getString())) {
            if (active) {
                active = false;
                lastContainer = -1;
                ModChat.log("Auto Harp", ModChat.text("Stopped: " + (clicks - songClicks) + " notes clicked, "
                        + (earlyClicks - songEarly) + " of them early."));
            }
            return;
        }
        AbstractContainerMenu menu = screen.getMenu();
        long now = System.nanoTime() / 1_000_000L;
        if (!active || menu.containerId != lastContainer) {
            active = true;
            lastContainer = menu.containerId;
            BOARD.start(now);
            readAll(menu, now);
            lastSteps = 0;
            lastStepMs = now;
            gapCount = 0;
            sentCount = 0;
            Arrays.fill(RTT_AT, 0);
            plingWaitMax = 0;
            lastEarlyRows = rowsFor(lead(), NOMINAL_STEP_MS);
            songClicks = clicks;
            songEarly = earlyClicks;
            ModChat.log("Auto Harp", ModChat.text("Started."));
        }
        int d = BOARD.steps() - lastSteps;
        if (d > 0) {
            long gap = BOARD.stepAt() - lastStepMs;
            lastSteps += d;
            lastStepMs = BOARD.stepAt();
            if (gap >= HarpBoard.MIN_STEP_MS && gap <= 3000) {
                gaps[gapNext] = gap / d;
                gapNext = (gapNext + 1) % RING;
                gapCount = Math.min(RING, gapCount + 1);
                measureStep();
            }
        }
        // An early click k rows up goes when it will reach the server AIM_MS into its note's step: k steps after this
        // board arrived, less the lead, plus AIM_MS. Past that by more than the rest of the step less a tick of room it
        // would land in the next step, so it is not sent (the note is then clicked late from the click row, as before).
        // A note already in the click row goes at once.
        int rows = earlyRows();
        long step = stepMs();
        long due = lastStepMs + rows * step - lead() + AIM_MS;
        int late = BOARD.waiting(0);
        int early = rows == 0 || now >= due + step - 2 * AIM_MS ? 0 : BOARD.waiting(rows);
        if (late == 0 && (early == 0 || now < due)) {
            frameDueMs = early == 0 ? 0 : due;
            return;
        }
        frameDueMs = 0; // the next tick end looks again
        if (!ActionGate.tryAct(ActionGate.Actor.ISLAND_HARP, screen)) {
            return;
        }
        int up = late != 0 ? 0 : rows;
        int col = Integer.numberOfTrailingZeros(late != 0 ? late : early);
        client.gameMode.handleContainerInput(menu.containerId, FIRST_SLOT + col, 2, ContainerInput.CLONE, client.player);
        // Without input the game drops to 30 frames after a minute and 10 after ten, and each frame handles the packets.
        client.getFramerateLimitTracker().onInputReceived();
        BOARD.clicked(up, col);
        if (sentCount == SENT.length) {
            sentHead = (sentHead + 1) % SENT.length;
            sentCount--;
        }
        SENT[(sentHead + sentCount++) % SENT.length] = now;
        HarpHelperFeature.noteClick(menu, FIRST_SLOT + col);
        clicks++;
        if (up > 0) {
            earlyClicks++;
        }
    }

    /** Ms between observed steps of the note rows, or the nominal step before one is measured / with Auto Detect Lag off. */
    static long stepMs() {
        return !CFG.on("detectLag") || gapCount == 0 ? NOMINAL_STEP_MS : measuredStep;
    }

    /** The mean of the last gaps less any over 1.5x their median (a stalled step). A median alone swung by a whole
     *  tick of arrival jitter from one step to the next and moved early clicks with it (harpmiss-1122). */
    private static void measureStep() {
        System.arraycopy(gaps, 0, SORTED, 0, gapCount);
        Arrays.sort(SORTED, 0, gapCount);
        long cap = SORTED[gapCount / 2] * 3 / 2;
        long sum = 0;
        int n = 0;
        for (int i = 0; i < gapCount; i++) {
            if (SORTED[i] <= cap) {
                sum += SORTED[i];
                n++;
            }
        }
        measuredStep = sum / n;
    }

    /** From the sound-packet bridge: the pling that answers the oldest unanswered click gives that click's round trip. */
    public static void onSound(ClientboundSoundPacket packet) {
        if (!active || sentCount == 0 || !isPling(packet)) {
            return;
        }
        long handled = System.nanoTime() / 1_000_000L;
        long now = SOUND_NET.take(packet, handled);
        plingWaitMax = Math.max(plingWaitMax, handled - now);
        while (sentCount > 1 && now - SENT[sentHead] > 1500) { // a click that never got its pling
            sentHead = (sentHead + 1) % SENT.length;
            sentCount--;
        }
        RTT[rttNext] = now - SENT[sentHead];
        RTT_AT[rttNext] = now;
        plings++;
        rttNext = (rttNext + 1) % RTT.length;
        sentHead = (sentHead + 1) % SENT.length;
        sentCount--;
    }

    /** The lead in ms: the measured round trip (Auto Detect Ping) plus Click Offset, or the offset alone. With Auto Detect
     *  Ping the round trip is the lower of the ping and the shortest click-to-pling trip of the last few clicks (3 s
     *  fresh): the ping (1 Hz, server-tick steps) read 50-100 ms over the clicks' own trips in his run. */
    static long lead() {
        long ping = !CFG.on("detectPing") ? 0
                : CFG.on("detectLag") ? PingTracker.automationMsLagFree() : PingTracker.automationMs();
        if (CFG.on("detectPing") && active) {
            long now = System.nanoTime() / 1_000_000L;
            for (int i = 0; i < RTT.length; i++) {
                if (RTT_AT[i] != 0 && now - RTT_AT[i] < RTT_FRESH_MS) {
                    ping = Math.min(ping, RTT[i]);
                }
            }
        }
        return Math.max(0, ping + CFG.num("offset"));
    }

    /** Rows early for a lead: the fewest with which a click sent the moment its board arrives lands no later than
     *  LATEST_AT_ONCE_MS into its note's step ({@code lead - k * step}); it waits until AIM_MS when that would be sooner. */
    static int rowsFor(long lead, long step) {
        return (int) Math.min(MAX_EARLY, Math.max(0, Math.ceilDiv(lead - LATEST_AT_ONCE_MS, step)));
    }

    /** How many rows above the click row a note is clicked; kept while it still fits the lead within the hysteresis. */
    static int earlyRows() {
        long lead = lead();
        long step = stepMs();
        if (lastEarlyRows < rowsFor(lead - ROWS_HYSTERESIS_MS, step) || lastEarlyRows > rowsFor(lead + ROWS_HYSTERESIS_MS, step)) {
            lastEarlyRows = rowsFor(lead, step);
        }
        return lastEarlyRows;
    }

    /** Harness: notes clicked, how many of them early, and the early-row count of the last tick. */
    public static int clickCount() {
        return clicks;
    }

    public static int earlyClickCount() {
        return earlyClicks;
    }

    /** Harness: plings matched to this jar's clicks. */
    public static int plingCount() {
        return plings;
    }

    public static long plingWaitMax() {
        return plingWaitMax;
    }

    public static int lastEarlyRows() {
        return lastEarlyRows;
    }
}
