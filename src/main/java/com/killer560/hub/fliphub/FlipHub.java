package com.killer560.hub.fliphub;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.ahflip.AhFlipConfig;
import com.killer560.hub.ahflip.AhFlipMacro;
import com.killer560.hub.bazaarflip.BazaarFlipConfig;
import com.killer560.hub.bazaarflip.BazaarFlipFeature;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

/** What lets the Bazaar and AH flippers run side by side: the coins each may plan with (one reserve, an optional split,
 *  each seeing what the other has tied up), whose turn it is when both want to act, and the one Start and Stop. */
public final class FlipHub {

    public enum Side { BAZAAR, AH }

    /** Coins in the Bazaar side's unfilled buy orders. */
    private static volatile double bazaarOpen;
    /** Coins the AH side paid for flips it has not seen sell. */
    private static volatile long ahHeld;
    private static final long[] ASKED = {-10L, -10L};
    private static boolean keyWasDown;

    private FlipHub() {
    }

    public static void register() {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("FlipHub.tick", FlipHub::tick));
        }
    }

    public static void bazaarOpen(double coins) {
        bazaarOpen = Math.max(0, coins);
    }

    public static void ahBought(long coins) {
        ahHeld += Math.max(0, coins);
    }

    /** One of his auctions sold: that much is no longer tied up (never under 0, as his own listings sell too). */
    public static void ahSold(long coins) {
        ahHeld = Math.max(0, ahHeld - Math.max(0, coins));
    }

    public static double bazaarOpen() {
        return bazaarOpen;
    }

    public static long ahHeld() {
        return ahHeld;
    }

    /** The purse the Bazaar side plans with, {@code reserve} being its own: all of it, or under Coin Split no more than
     *  the reserve plus what is left of its share. */
    public static double bazaarPurse(double purse, double reserve) {
        int share = splitShare();
        return share == 0 ? purse : Math.min(purse, reserve + left(purse, share, bazaarOpen));
    }

    /** The most one AH flip may cost: the purse above the Reserve, and under Coin Split what is left of its share.
     *  At least 1 for a known purse (0 means no cap to the caller). */
    public static long ahPurse(long purse) {
        if (purse <= 0) {
            return purse;
        }
        int share = splitShare();
        int reservePct = BazaarFlipConfig.getInstance().getAutopilotReservePercent();
        double total = share == 0 ? purse : purse + bazaarOpen + ahHeld;
        double spend = purse - total * reservePct / 100.0;
        if (share != 0) {
            spend = Math.min(spend, left(purse, 100 - share, ahHeld));
        }
        // A running Bazaar session's reserve is coins fixed at its start: going under it would stop that session.
        spend = Math.min(spend, purse - BazaarFlipFeature.autopilotReserve());
        return Math.max(1L, (long) Math.floor(spend));
    }

    /** Bazaar's percent while both flippers are on and a split is set, else 0. */
    private static int splitShare() {
        int share = FlipHubConfig.getInstance().getBazaarShare();
        return share != 0 && BazaarFlipConfig.getInstance().isEnabled() && AhFlipConfig.getInstance().isFlipperEnabled() ? share : 0;
    }

    /** Coins a side with {@code sharePct} of the flipping coins and {@code tiedUp} already out may still spend. */
    private static double left(double purse, int sharePct, double tiedUp) {
        return left(purse, bazaarOpen, ahHeld, BazaarFlipConfig.getInstance().getAutopilotReservePercent(), sharePct, tiedUp);
    }

    static double left(double purse, double bazaarOpen, double ahHeld, int reservePct, int sharePct, double tiedUp) {
        double pool = (purse + bazaarOpen + ahHeld) * (100 - reservePct) / 100.0;
        return Math.max(0, pool * sharePct / 100.0 - tiedUp);
    }

    /** Asked by a flipper about to send a command with no menu open. False: the other one, which goes first by the
     *  Priority setting, asked this tick or the last, so this one waits a tick. */
    /** A flipper was just asked to act (started, a flip queued, a cycle requested): the other one, when it does not
     *  go first, holds its next command back whichever of them ticks first. */
    public static void ask(Side side) {
        ASKED[side.ordinal()] = ActionGate.currentTick();
    }

    public static boolean myTurn(Side side) {
        long tick = ActionGate.currentTick();
        ASKED[side.ordinal()] = tick;
        Side first = FlipHubConfig.getInstance().isAhFirst() ? Side.AH : Side.BAZAAR;
        return side == first || tick - ASKED[first.ordinal()] > 1;
    }

    public static boolean anyRunning() {
        return BazaarFlipFeature.isRunning() || AhFlipMacro.isRunning();
    }

    /** Stops whatever runs; with nothing running starts each flipper whose switch is on. */
    public static void toggleBoth() {
        if (anyRunning()) {
            BazaarFlipFeature.requestStop();
            if (AhFlipMacro.isRunning()) {
                AhFlipMacro.toggle();
            }
            return;
        }
        boolean bazaar = BazaarFlipConfig.getInstance().isEnabled();
        boolean ah = AhFlipConfig.getInstance().isFlipperEnabled();
        if (!bazaar && !ah) {
            ModChat.send("Flipper", ModChat.bad("Can't start: "), ModChat.text("turn Bazaar Flipper or AH Flipper on first, in SkyBlock."));
            return;
        }
        if (bazaar) {
            String refusal = BazaarFlipFeature.start();
            if (refusal != null) {
                ModChat.send("Bazaar Flip", ModChat.bad("Can't start: "), ModChat.text(refusal));
            }
        }
        if (ah) {
            AhFlipMacro.toggle();
        }
    }

    private static void tick(Minecraft client) {
        int code = FlipHubConfig.getInstance().getStartKeyCode();
        if (code == KeyUtil.NONE || client.getWindow() == null || !FlipHubConfig.on()) {
            keyWasDown = false;
            return;
        }
        boolean down = KeyUtil.isBindDown(client.getWindow(), code);
        if (down && !keyWasDown && McCompat.screen(client) == null) {
            toggleBoth();
        }
        keyWasDown = down;
    }

    /** Testkit: forgets the tied-up coins and who asked. */
    public static void resetForTest() {
        bazaarOpen = 0;
        ahHeld = 0;
        ASKED[0] = ASKED[1] = -10L;
    }
}
