package com.killer560.hub.invwalk;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ModLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.slf4j.Logger;

/**
 * Menu Chain (cheat build, off by default, with Menu Walk). Hypixel main closes a server menu about a ping after it takes in
 * a moving position while that menu is 8+ server ticks old. A menu his own item use opened (the SkyBlock Menu star) gets that
 * use again every K ticks, so a fresh copy opens first, with no command and no input change (a use has no inventory check in
 * GrimAC). His screen stays. A click of his that Menu Walk holds for its still tick keeps the chain going until it goes, then
 * lands in the menu shown by then and ends the chain; Escape waits for the next open's first tick, where GrimAC exempts the
 * close (it answers the open's transaction before that tick's movement). His own use while it runs counts as a re-open.
 */
public final class MenuChain {

    private static final Logger LOGGER = ModLog.get("killer560smod-invwalk");
    /** Server ticks a menu may reach before its successor opens (main closes at 8). */
    private static final int SAFE_AGE = 6;
    /** Round trip (ticks, open alignment taken off) at which a successor can no longer beat main's close. */
    private static final int MAX_RTT = 5;
    private static final int IN_FLIGHT_MAX = 20;
    private static final int BACKOFF = 100;
    private static final long LINK_MS = 2000;

    private static long useMs;
    private static int useSlot = -1;

    private static boolean running;
    private static String title;
    private static int shownId = -1;
    private static int inFlight = -1;
    /** Uses (ours and his) whose open has not come yet. */
    private static int pending;
    private static boolean clickHeld;
    private static boolean firstTick;
    private static int firstWait;
    private static boolean pong;
    private static long lastPongMs;
    private static boolean closing;
    private static boolean keptClose;
    private static boolean swapped;
    private static boolean sendingOurs;
    private static AbstractContainerMenu prevMenu;
    private static int backoff;
    private static int rttTicks = -1;
    private static int chainTicks;
    private static int chainOpens;

    private static long uses;
    private static long reopens;
    private static long keptCloses;
    private static long refused;
    private static long closesSent;

    private MenuChain() {
    }

    private static boolean on() {
        InventoryWalkConfig cfg = InventoryWalkConfig.getInstance();
        return com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED && cfg.isEnabled() && cfg.isMenuWalk() && cfg.isMenuChain();
    }

    /** Our own packet is going out (Inventory Walk's send tap lets it through untouched). */
    static boolean ours() {
        return sendingOurs;
    }

    /** Every packet the client sends; true = swallowed. */
    static boolean onPacketSent(Packet<?> packet) {
        if (sendingOurs) {
            return false;
        }
        if (packet instanceof ServerboundPongPacket) {
            pong = true;
            lastPongMs = System.currentTimeMillis();
        } else if (packet instanceof ServerboundUseItemPacket && Minecraft.getInstance().player != null) {
            useMs = System.currentTimeMillis();
            useSlot = Minecraft.getInstance().player.getInventory().getSelectedSlot();
            if (running) {
                // His use opens a fresh copy too: its close of the shown one is kept like ours.
                pending++;
                inFlight = Math.max(inFlight, 0);
            }
        } else if (packet instanceof ServerboundContainerClosePacket c && running && c.getContainerId() == shownId
                && Minecraft.getInstance().isSameThread()) {
            // Escape: the close goes in the next open's first tick (GrimAC MultiActionsD exempts it there).
            closing = true;
            return true;
        }
        return false;
    }

    /** {@code handleOpenScreen} HEAD, render thread. True: the open is not shown (a menu he closed). */
    public static boolean onOpen(Minecraft mc, ClientboundOpenScreenPacket packet) {
        String t = packet.getTitle().getString();
        int id = packet.getContainerId();
        if (running) {
            if (t.equals(title)) {
                pending = Math.max(0, pending - 1);
                if (pending > 0) {
                    // Another use's open is still on its way: this one is closed by it.
                    shownId = id;
                    reopens++;
                    chainOpens++;
                    inFlight = 0;
                    if (closing) {
                        return true;
                    }
                    prevMenu = mc.player.containerMenu;
                    swapped = true;
                    return false;
                }
                if (inFlight >= 0) {
                    rttTicks = rttTicks < 0 ? Math.max(0, inFlight - 1) : (rttTicks + Math.max(0, inFlight - 1) + 1) / 2;
                }
                shownId = id;
                reopens++;
                chainOpens++;
                firstTickDue();
                if (closing) {
                    return true;
                }
                prevMenu = mc.player.containerMenu;
                swapped = true;
                return false;
            }
            end("\"" + t + "\" opened");
        }
        long now = System.currentTimeMillis();
        boolean byUse = now - useMs < LINK_MS && mc.player.getInventory().getSelectedSlot() == useSlot;
        long asked = useMs;
        useMs = 0;
        if (!on() || backoff > 0 || !InventoryWalkFeature.serverMoving() || !byUse) {
            return false;
        }
        // His use to this open is the round trip (less the server tick it waited for).
        rttTicks = Math.max(0, (int) Math.round((now - asked) / 50.0) - 1);
        if (rttTicks >= MAX_RTT) {
            LOGGER.info("[InvWalk] Menu Chain not started in \"{}\": round trip {} tick(s), too slow to beat the close", t, rttTicks);
            return false;
        }
        running = true;
        title = t;
        shownId = id;
        chainTicks = 0;
        chainOpens = 0;
        firstTickDue();
        LOGGER.info("[InvWalk] Menu Chain on in \"{}\" (the item you opened it with), round trip ~{} tick(s)", t, rttTicks);
        return false;
    }

    private static void firstTickDue() {
        inFlight = -1;
        keptClose = false;
        firstTick = true;
        firstWait = 0;
        pong = false;
    }

    /** {@code handleOpenScreen} TAIL: the fresh window shows the old one's items until its own arrive. */
    public static void afterOpen(Minecraft mc) {
        AbstractContainerMenu prev = prevMenu;
        prevMenu = null;
        AbstractContainerMenu now = mc.player == null ? null : mc.player.containerMenu;
        if (prev == null || now == null || now == prev || now.slots.size() != prev.slots.size()) {
            return;
        }
        for (int i = 0; i < now.slots.size() - 36; i++) {
            now.getSlot(i).set(prev.getSlot(i).getItem().copy());
        }
    }

    /** {@code handleContainerClose} HEAD: true = not shown, the server closed a window whose successor is on its way. */
    public static boolean onServerClose(int containerId) {
        if (!running) {
            return false;
        }
        if (inFlight >= 0 && containerId == shownId) {
            keptClose = true;
            keptCloses++;
            return true;
        }
        if (containerId == shownId) {
            end(closing ? "you closed it (so did the server)" : "the server closed it");
        }
        return false;
    }

    /** START of every tick with a player and a connection, before Inventory Walk sets the keys. */
    static void everyTick(Minecraft mc) {
        if (backoff > 0) backoff--;
        if (!running) {
            return;
        }
        chainTicks++;
        if (inFlight >= 0 && (++inFlight > IN_FLIGHT_MAX || keptClose && inFlight > rtt(mc) + 4)) {
            refused++;
            backoff = BACKOFF;
            boolean shut = keptClose || closing;
            end("no answer in " + inFlight + " tick(s)" + (shut ? " to a menu the server closed" : "") + ", not chaining for 5 s");
            if (shut && McCompat.screen(mc) instanceof AbstractContainerScreen<?>) {
                mc.player.clientSideCloseContainer();
            }
            return;
        }
        if (closing && inFlight < 0 && !firstTick) {
            // No copy on its way: the close goes now (Still Hold keeps it while he still moves).
            send(new ServerboundContainerClosePacket(shownId));
            closesSent++;
            end("you closed it");
            return;
        }
        if (!firstTick) {
            return;
        }
        if (!pong && firstWait++ < 1 && System.currentTimeMillis() - lastPongMs < 5000) {
            // The open's transaction is not answered yet: a close before it would not be exempt.
            return;
        }
        firstTick = false;
        if (closing) {
            send(new ServerboundContainerClosePacket(shownId));
            closesSent++;
            end("you closed it");
            return;
        }
        if (!(McCompat.screen(mc) instanceof AbstractContainerScreen<?> s) || s.getMenu().containerId != shownId) {
            end("the menu is no longer shown");
        } else if (rttTicks >= MAX_RTT) {
            end("round trip " + rttTicks + " tick(s) is too slow to beat the close");
        }
    }

    /** Inventory Walk's tick in the shown menu (Menu Walk on): the re-open once the menu is K ticks old. */
    static void menuTick(Minecraft mc, AbstractContainerMenu menu, int menuTicks) {
        if (!running || inFlight >= 0 || firstTick || closing || menu.containerId != shownId
                || menuTicks < Math.max(1, SAFE_AGE - rtt(mc))) {
            return;
        }
        if (!clickHeld && !menu.getCarried().isEmpty()) {
            end("an item is on the cursor");
        } else if (mc.player.getInventory().getSelectedSlot() != useSlot) {
            end("the item you opened it with is no longer held");
        } else {
            use(mc);
        }
    }

    private static void use(Minecraft mc) {
        sendingOurs = true;
        try {
            mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        } finally {
            sendingOurs = false;
        }
        uses++;
        pending++;
        inFlight = 0;
    }

    /** His click in a chain menu: held by Menu Walk for its still tick (the chain goes on), else gone (the chain ends). */
    static void onClick(ServerboundContainerClickPacket c, boolean held) {
        if (!running || c.containerId() == 0) {
            return;
        }
        if (held) {
            clickHeld = true;
        } else {
            end(clickHeld ? "your click went" : "you clicked in it");
        }
    }

    /** The menu a held click goes to: the copy shown now (-1: no chain). */
    static int shownId() {
        return running ? shownId : -1;
    }

    /** A held click made in an older copy of the chain's menu, aimed at the copy the server has open now. */
    static Packet<?> retarget(Packet<?> p, int to) {
        if (to < 0 || !(p instanceof ServerboundContainerClickPacket c) || c.containerId() == 0 || c.containerId() == to) {
            return p;
        }
        Minecraft mc = Minecraft.getInstance();
        AbstractContainerMenu m = mc.player == null ? null : mc.player.containerMenu;
        int state = m != null && m.containerId == to ? m.getStateId() : c.stateId();
        return new ServerboundContainerClickPacket(to, state, c.slotNum(), c.buttonNum(), c.containerInput(), c.changedSlots(),
                c.carriedItem());
    }

    private static void send(Packet<?> p) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.getConnection() == null) {
            return;
        }
        sendingOurs = true;
        try {
            mc.getConnection().send(p);
        } finally {
            sendingOurs = false;
        }
    }

    private static int rtt(Minecraft mc) {
        if (rttTicks >= 0) {
            return rttTicks;
        }
        var info = mc.getConnection() == null || mc.player == null ? null : mc.getConnection().getPlayerInfo(mc.player.getUUID());
        int ms = info == null || info.getLatency() <= 0 ? 50 : info.getLatency();
        return (ms + 49) / 50;
    }

    private static void end(String why) {
        if (!running) {
            return;
        }
        LOGGER.info("[InvWalk] Menu Chain off in \"{}\" after {} tick(s), {} fresh open(s): {}", title, chainTicks, chainOpens, why);
        running = false;
        title = null;
        inFlight = shownId = -1;
        pending = 0;
        firstTick = closing = keptClose = swapped = clickHeld = false;
        prevMenu = null;
    }

    /** No connection, or the world changed. */
    static void reset() {
        end("disconnected");
        rttTicks = -1;
        backoff = 0;
    }

    /** The screen change Inventory Walk just saw is a fresh open of the same menu (consumed). */
    static boolean takeSwap() {
        boolean s = swapped;
        swapped = false;
        return s;
    }

    public static boolean running() {
        return running;
    }

    public static boolean inFlight() {
        return inFlight >= 0;
    }

    public static long uses() {
        return uses;
    }

    public static long reopens() {
        return reopens;
    }

    public static long keptCloses() {
        return keptCloses;
    }

    public static long refused() {
        return refused;
    }

    public static long closesSent() {
        return closesSent;
    }
}
