package com.killer560.hub.f7spots;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.islands.Islands;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureBits;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

/**
 * Storm Bow (cheat, default OFF): while he charges a Last Breath, releases the shot on the first tick whose charge reaches Release At Tick (default 34.25), then optionally swaps to the Terminator and walks forward a few ticks. The release is vanilla's {@code gameMode.releaseUsingItem}, sent at the START of the tick vanilla would send one; the use delay is set to 4 as {@code startUseItem} does, so a held right button cannot start a draw in the same tick. Same-tick rules: the release waits while his attack, use click or a hotbar key is queued; the swap waits out {@link HotbarSelect#swapWouldFlag()} (GrimAC PacketOrderE); the walk is the real forward key, given back when it ends (Escape, a movement key or the Emergency Cancel Key via {@link MacroStop}). Nothing writes a position, velocity or rotation.
 */
public final class StormBowFeature {

    private static final String LAST_BREATH = "LAST_BREATH";
    private static final String TERMINATOR = "TERMINATOR";
    /** Ticks a decided Terminator swap keeps asking before it is given up (the swap is never worth a late surprise). */
    private static final int SWAP_BUDGET_TICKS = 10;

    private static int swapSlot = -1;
    private static int swapWait;
    private static int walkLeft;
    /** True from a walk's start until its forward key was given back. */
    private static boolean walking;
    /** Testkit readouts. */
    private static int releases;
    private static int lastReleaseCharge;
    private static int swaps;
    private static int deferred;

    private StormBowFeature() {
    }

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        MacroStop.register("Storm Bow walk", MacroStop.Kind.MOVEMENT, () -> walking, why -> endWalk(Minecraft.getInstance()));
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("StormBowFeature.tick",
                FeatureBits.register("Storm Bow tick", () -> WitherAimSpotsConfig.getInstance().getStormBowRaw() || walking),
                StormBowFeature::tick));
    }

    private static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        WitherAimSpotsConfig cfg = WitherAimSpotsConfig.getInstance();
        if (player == null || client.gameMode == null || !cfg.isStormBow()) {
            swapSlot = -1;
            endWalk(client);
            return;
        }
        if (walkLeft > 0 && --walkLeft == 0) {
            endWalk(client);
        }
        if (swapSlot >= 0) {
            // Another slot picked since the release is his choice: no swap then.
            if (++swapWait > SWAP_BUDGET_TICKS || !ItemIdentity.matches(player.getMainHandItem(), LAST_BREATH)) {
                swapSlot = -1;
            } else if (!HotbarSelect.swapWouldFlag() && ActionGate.tryAct(ActionGate.Actor.STORM_BOW_HOTBAR)) {
                HotbarSelect.select(client, player, swapSlot);
                swaps++;
                swapSlot = -1;
            }
        }
        if (!player.isUsingItem() || McCompat.screen(client) != null
                || !ItemIdentity.matches(player.getUseItem(), LAST_BREATH)) {
            return;
        }
        int charge = 72000 - player.getUseItemRemainingTicks();
        if (charge < (int) Math.ceil(cfg.getStormBowReleaseTicks())) {
            return;
        }
        if (ActionGate.hisAttackOrSwapQueued(client) || ActionGate.hisClickQueued(client.options.keyUse)
                || !ActionGate.tryAct(ActionGate.Actor.STORM_BOW)) {
            deferred++;
            return;
        }
        client.gameMode.releaseUsingItem(player);
        if (client instanceof com.killer560.hub.util.mixin.ZpewMinecraftAccessor m) {
            m.killer560smod$setRightClickDelay(4);
        }
        releases++;
        lastReleaseCharge = charge;
        ModChat.log("[Storm Bow] released at charge tick " + charge);
        if (cfg.isStormBowTerminator()) {
            int slot = ItemIdentity.findHotbarSlot(player, TERMINATOR);
            if (slot >= 0 && slot != player.getInventory().getSelectedSlot()) {
                swapSlot = slot;
                swapWait = 0;
            }
        }
        if (cfg.isStormBowWalk()) {
            walkLeft = cfg.getStormBowWalkTicks();
            walking = true;
            client.options.keyUp.setDown(true);
        }
    }

    private static void endWalk(Minecraft client) {
        if (!walking) {
            return;
        }
        walkLeft = 0;
        walking = false;
        client.options.keyUp.setDown(Islands.physical(client, client.options.keyUp));
    }

    public static int releases() { return releases; }
    public static int lastReleaseCharge() { return lastReleaseCharge; }
    public static int swaps() { return swaps; }
    public static int deferred() { return deferred; }
    public static int walkLeft() { return walkLeft; }
}
