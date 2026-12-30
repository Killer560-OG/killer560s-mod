package com.killer560.hub.util;

import com.killer560.hub.modules.Activities;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.world.inventory.MenuType;

import java.util.Set;

/**
 * Every chest window the server opened for us, counted as its packet ARRIVES, whether or not a screen ever shows.
 *
 * <p>Why a counter and not {@code client.screen}: Auto Close Chest cancels the open-screen packet and answers with a
 * close, so a chest click never shows a screen and the lid is open at most a tick. The window packet is the click's
 * answer; automation reads it with {@link #count} before the click and {@link #since} after.
 *
 * <p>Fed by {@code autoclosechest.mixin.AutoCloseChestMixin} for every open-screen packet, in every build. The hook runs
 * twice for a packet that is not canceled (network thread, then render thread) with the same packet object, so a
 * second sighting is not counted. Not deduplicated by container id: a server numbers windows per player from 1, so a
 * new world's first chest reuses the last world's id.
 */
public final class ChestWindows {

    private static final org.slf4j.Logger LOGGER = ModLog.get("killer560smod-chestwindows");

    private static final Set<MenuType<?>> CHEST_TYPES = Set.of(
            MenuType.GENERIC_9x1, MenuType.GENERIC_9x2, MenuType.GENERIC_9x3,
            MenuType.GENERIC_9x4, MenuType.GENERIC_9x5, MenuType.GENERIC_9x6,
            MenuType.GENERIC_3x3);

    /** The titles of a dungeon secret or reward chest's window. */
    public static final Set<String> SECRET_TITLES = Set.of("Chest", "Large Chest", "Trapped Chest");
    /** The way out: how long such a window may hold an automation before it is closed. */
    private static final int STUCK_TICKS = 100;

    private static volatile int count;
    private static volatile int levels;
    /** The last few packets counted, by identity: after lag, windows arrive back to back, ahead of their second sightings. */
    private static final ClientboundOpenScreenPacket[] SEEN = new ClientboundOpenScreenPacket[8];

    private ChestWindows() {
    }

    /** From the open-screen packet hook, any thread. Never throws. */
    public static void noteOpenPacket(ClientboundOpenScreenPacket packet) {
        if (packet == null || !CHEST_TYPES.contains(packet.getType())) return;
        synchronized (ChestWindows.class) {
            for (ClientboundOpenScreenPacket seen : SEEN) {
                if (packet == seen) return;
            }
            SEEN[count % SEEN.length] = packet;
            ackedAtOpen = ackedUpTo;
            count++;
        }
    }

    private static volatile int ackedUpTo = -1;
    /** The ack watermark when the newest chest window arrived: a window that came before the ack of click N answers a click up to N. */
    private static volatile int ackedAtOpen = -1;

    /** Whether the newest chest window arrived before the server's ack of the block click with this sequence. */
    public static boolean openedBeforeAck(int sequence) { return ackedAtOpen < sequence; }

    /**
     * From {@code autoclosechest.mixin.ChestClickAckMixin}: the server has handled every block click up to this
     * prediction sequence. The server sends the window a click opens BEFORE the tick's ack, so a click whose ack is in
     * with no window since is one the server took and did not open. Sequences restart with a new connection, so a lower
     * one is taken as is.
     */
    public static void noteAck(int sequence) {
        ackedUpTo = sequence;
    }

    /** {@link #ackedUpTo} is set as the packet arrives; this one once the client has handled it, and every packet before it. */
    private static int appliedUpTo = -1;

    public static void noteApplied(int sequence) { appliedUpTo = sequence; }

    /** Whether the ack of the block click with this sequence, and the block changes sent before it, are in the client's world. */
    public static boolean applied(int sequence) { return sequence >= 0 && appliedUpTo >= sequence; }

    /** A new level numbers its clicks from 1 again: the last level's watermark would read them as already acked. */
    public static void newLevel() {
        ackedUpTo = -1;
        appliedUpTo = -1;
        ackedAtOpen = -1;
        levels++;
    }

    /** Whether the server has acked the block click with this sequence. */
    public static boolean acked(int sequence) { return sequence >= 0 && ackedUpTo >= sequence; }

    /**
     * Whether the server has run the use with this sequence and all it sent before saying so has been applied here. A warp's
     * teleport is sent before the ack of its use, so a warp whose use ran with no teleport since was refused. A use taken as
     * a block click's second half, or dropped, gets no ack of its own: callers keep a time limit. Never on p3sim: what
     * answers there for a 1.8 server may ack a use before the server has run it.
     */
    public static boolean ran(int sequence) {
        return applied(sequence) && !(com.killer560.hub.modules.Modules.installed("lib-dungeon")
                && com.killer560.hub.fastleap.Floor7Tracker.isOnP3Sim());
    }

    /** Chest windows the server has opened for us so far this session. */
    public static int count() { return count; }

    /** Whether a chest window has arrived since {@code mark} (an earlier {@link #count}). */
    public static boolean since(int mark) { return count != mark; }

    /**
     * Whether the chest at {@code pos} stands open on the server, read from its block event the moment that arrives: the
     * drawn lid follows a tick later (two at partial tick 0). Hypixel opens puzzle reward and blessing chests with no
     * window, so this is the whole answer to a click on one.
     */
    public static boolean lidOpen(net.minecraft.world.level.BlockGetter level, net.minecraft.core.BlockPos pos) {
        return level.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.ChestBlockEntity chest
                && (((com.killer560.hub.util.mixin.ChestLidControllerAccessor) ((com.killer560.hub.util.mixin.ChestBlockEntityAccessor)
                chest).killer560smod$getLid()).killer560smod$shouldBeOpen() || chest.getOpenNess(1f) > 0f);
    }

    /**
     * Closes the chest window on screen the way Escape does (the normal close-container packet). For a step that opened
     * that window itself, so it never waits on it forever when Auto Close Chest is off.
     * @return whether a chest window was open and is now closed
     */
    public static boolean closeOwn(net.minecraft.client.Minecraft client) {
        if (com.killer560.hub.compat.McCompat.screen(client) instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> s
                && s.getMenu() instanceof net.minecraft.world.inventory.ChestMenu) {
            s.onClose();
            return true;
        }
        return false;
    }

    /** {@link #closeOwn} for a secret chest only: never a storage, Croesus or other menu. */
    private static boolean closeSecret(net.minecraft.client.Minecraft client) {
        return secretOnScreen(client) && closeOwn(client);
    }

    private static boolean secretOnScreen(net.minecraft.client.Minecraft client) {
        net.minecraft.client.gui.screens.Screen s = com.killer560.hub.compat.McCompat.screen(client);
        return s != null && SECRET_TITLES.contains(s.getTitle().getString().trim());
    }

    /**
     * One block click of ours on a chest, and the close of the window that click opens. The window is matched to the click,
     * however late the server answers: it is ours when it came ahead of the ack of our click, he has clicked no container
     * since, and no more windows arrived than our clicks can open. Spent once the server has answered, so a chest he opens
     * later is never closed. {@link #arm} after the click, {@link #tick} each tick.
     */
    public static final class OwnClick {
        private int mark = -1;
        private int seq = -1;
        /** Windows our clicks may open: a second own click that left before the first one's window came opens one more. */
        private int windows;
        /** {@code RightClick.containerClicks} with our click: any more is his. */
        private int clicks;
        private int level;
        /** The newest armed click of any of ours, client thread. */
        private static OwnClick newest;

        /** After the click went out; {@code markBefore} is {@link ChestWindows#count} taken just before it. */
        public void arm(int markBefore) {
            // Ours before this one (another feature's too: an aura, then a puzzle on the same chest) still owes its
            // window: this click takes its count over, else two windows read as one of his and neither is closed.
            OwnClick prev = newest;
            boolean owes = prev != null && prev.mark >= 0 && prev.level == levels && RightClick.containerClicks() == prev.clicks + 1
                    && (prev == this || prev.mark == markBefore);
            windows = (owes ? prev.windows : 0) + 1;
            mark = owes ? prev.mark : markBefore;
            newest = this;
            clicks = RightClick.containerClicks();
            level = levels;
            seq = RightClick.lastUseOnSequence();
        }

        private boolean lastContainerClick() {
            return seq >= 0 && level == levels && RightClick.containerClicks() == clicks;
        }

        /** Our window is here (or on its way to the screen) and not closed yet. */
        private boolean owed() {
            return mark >= 0 && lastContainerClick() && since(mark) && openedBeforeAck(seq);
        }

        /** @return whether the window was closed this call */
        public boolean tick(net.minecraft.client.Minecraft client) {
            if (mark < 0) {
                return false;
            }
            if (!lastContainerClick() || count() - mark > windows) {
                mark = -1; // a new world, or a click or window of his is in play: never closed
            } else if (acked(seq)) { // unacked: the server has not run the click yet
                if (!since(mark) || !openedBeforeAck(seq)) {
                    mark = -1; // the click opened nothing: a window from here on is not its answer
                } else if (closeSecret(client)) {
                    if (count() - mark >= windows) {
                        mark = -1;
                    }
                    return true;
                }
            }
            return false;
        }
    }

    /** The chest click of an aura or a route while an automation runs, and its window. */
    private static final OwnClick AUTOMATION = new OwnClick();
    private static int stuckTicks;

    private static boolean automating() {
        return Activities.isRunning("autoclear") || Activities.isRunning("autosecret")
                || Activities.isRunning("autoroutes") || Activities.isRunning("ap3");
    }

    /** Whether the chest window on screen answers the automation's chest click: a route waits under it, however late it came. */
    public static boolean owedToAutomation() { return AUTOMATION.owed(); }

    /**
     * After an automation's block click ({@code markBefore} = {@link #count} just before it): if it hit a chest while Auto
     * Clear, Auto Secret (Autopilot), Auto Routes or AP3 runs, the window it opens is closed, also with Auto Close Chest
     * off: left open it releases the sneak and every warp after it waits. A window he opened himself is never closed.
     */
    public static void armAutomation(net.minecraft.client.Minecraft client, net.minecraft.core.BlockPos pos, int markBefore) {
        if (client.level != null && client.level.getBlockState(pos).getBlock() instanceof net.minecraft.world.level.block.ChestBlock
                && automating()) {
            AUTOMATION.arm(markBefore);
        }
    }

    /** testkit: arms the automation close as a running automation would. */
    public static void armForTest(int markBefore) { AUTOMATION.arm(markBefore); }

    /** Every client tick, at START where the autos run. */
    public static void tickAutomation(net.minecraft.client.Minecraft client) {
        if (AUTOMATION.tick(client)) {
            return;
        }
        // The way out: a secret chest window left up in a dungeon, with the last container clicked being the automation's.
        if (secretOnScreen(client) && AUTOMATION.lastContainerClick() && automating()
                && com.killer560.hub.modules.Modules.installed("lib-dungeon")
                && com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            if (++stuckTicks >= STUCK_TICKS && closeOwn(client)) {
                LOGGER.warn("[ChestWindows] closed a chest window that held the automation for {} ticks", stuckTicks);
                stuckTicks = 0;
            }
        } else {
            stuckTicks = 0;
        }
    }

    /** Hypixel's whole answer to a click on a chest it keeps shut (a puzzle's reward before the puzzle is done). */
    public static final String LOCKED_LINE = "That chest is locked!";
    /** Hypixel's whole line as a lever opens a door or unlocks a chest. */
    public static final String OPENING_LINE = "You hear the sound of something opening...";
    private static volatile int locked;

    /** From {@code AutoPuzzlesFeature}'s chat listener: {@link #LOCKED_LINE} arrived. */
    public static void noteLocked() { locked++; }

    /** "Locked" answers so far this session; compare with {@link #lockedSince}. */
    public static int lockedCount() { return locked; }

    /** Whether a {@link #LOCKED_LINE} has arrived since {@code mark} (an earlier {@link #lockedCount}). */
    public static boolean lockedSince(int mark) { return locked != mark; }
}
