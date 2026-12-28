package com.killer560.hub.i4sensors;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.f7spots.ArrowArc;
import com.killer560.hub.f7spots.BossShot;
import com.killer560.hub.islands.Islands;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.ticktimers.TickTimersFeature;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.HeldKeys;
import com.killer560.hub.util.HotbarSelect;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PingTracker;
import com.killer560.hub.util.SlotLoan;
import com.killer560.hub.util.TurnFirst;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Auto Stun Goldor (cheat, default OFF, with Auto i4): from the i4 plate, a full-power Last Breath shot timed off Storm's
 * death line so the arrow reaches Goldor's spawn point the tick after he appears. It swaps to the Last Breath, holds the
 * real use key to draw, turns the body onto the arc ({@link TurnFirst}, camera held), releases on the planned tick and
 * swaps back. Auto i4 holds its own shots while it runs ({@link #busy}). Swaps wait out {@link HotbarSelect#swapWouldFlag()},
 * the release waits a tick while his own attack, use or hotbar key is queued, and another slot he picks or the Emergency
 * Cancel Key ends it. When it cannot shoot from the plate he is told why ({@link #noShot}).
 */
public final class GoldorStun {

    private static final org.slf4j.Logger LOGGER = com.killer560.hub.util.ModLog.get("killer560smod-autoi4");
    private static final String LAST_BREATH = "LAST_BREATH";
    /** Ticks of draw before the release; vanilla's full power needs 20. */
    private static final int DRAW_TICKS = 24;
    /** The swap starts this many ticks before the draw, room for a swap that has to wait. */
    private static final int SWAP_LEAD = 4;
    /** The body turn starts this many ticks before the release (a movement packet must carry it first). */
    private static final int TURN_LEAD = 3;
    /** A release still waiting this long after its tick goes anyway. */
    private static final int LATE_TICKS = 4;
    private static final int SWAP_BACK_BUDGET = 10;
    private static final double MARKER = 10.0;
    /** This long after Goldor's line he is on the plate for the device, not the stun: nothing is said any more. */
    private static final int TELL_TICKS = 300;
    private static final String NO_STORM = "it is timed from Storm's death line, and this fight had none.";
    private static final String NO_STORM_SIM = NO_STORM + " Practice it with F7 Boss > P2 Storm > Death (i4), or /start i4.";
    private static final String PICKED = "you picked another slot.";
    private static final TurnFirst TURN = new TurnFirst();
    private static final SlotLoan HAND = new SlotLoan();

    private enum Step { IDLE, SWAP, DRAW, BACK, DONE }

    private static Step step = Step.IDLE;
    private static long timeline;
    private static int releaseAt;
    private static int backWait;
    private static boolean keyHeld;
    private static Vec3 marker;
    /** The {@link I4SensorsFeature#fightTick()} he was last told a reason in. */
    private static int toldFight = -1;
    /** Testkit readouts. */
    private static int shots;
    private static int lastReleaseTick = -1;

    private GoldorStun() {
    }

    static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        PingTracker.register();
        PingTracker.addDemand(() -> I4SensorsConfig.getInstance().isAutoI4Enabled() && I4SensorsConfig.getInstance().isStunGoldor());
        MacroStop.register("Auto Stun Goldor", MacroStop.Kind.EMERGENCY, GoldorStun::busy,
                why -> finish(Minecraft.getInstance(), Step.DONE, why));
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("GoldorStun", GoldorStun::tick));
    }

    /** True from the swap to the Last Breath until the swap back: Auto i4 shoots nothing meanwhile. */
    static boolean busy() {
        return step == Step.SWAP || step == Step.DRAW || step == Step.BACK;
    }

    private static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        if (player != null) {
            TURN.tick(player);
        }
        I4SensorsConfig cfg = I4SensorsConfig.getInstance();
        int since = I4SensorsFeature.ticksSinceStormDeath();
        boolean on = player != null && client.gameMode != null && cfg.isAutoI4Enabled() && cfg.isStunGoldor();
        boolean noStorm = I4SensorsFeature.goldorWithoutStorm();
        if (on && noStorm && I4SensorsFeature.isOnDevice(player.position())) {
            noShot(DungeonState.isSimBoss() ? NO_STORM_SIM : NO_STORM);
        }
        if (!on || noStorm || since < 0) {
            finish(client, Step.IDLE, null);
            return;
        }
        if (timeline != I4SensorsFeature.stormDeathAtMs()) {
            finish(client, Step.IDLE, null);
            timeline = I4SensorsFeature.stormDeathAtMs();
        }
        switch (step) {
            case IDLE -> plan(client, player, cfg, since);
            case SWAP -> swapIn(client, player, since);
            case DRAW -> draw(client, player, since);
            case BACK -> swapBack(client, player);
            case DONE -> { }
        }
    }

    private static void plan(Minecraft client, LocalPlayer player, I4SensorsConfig cfg, int since) {
        if (!I4SensorsFeature.isOnDevice(player.position())) {
            return;
        }
        double[] arc = ArrowArc.lowArc(player.getEyePosition(), BossShot.GOLDOR_SPAWN);
        if (arc == null) {
            return;
        }
        // The arrow leaves on the tick the server reads the release: floor(flight) ticks before the spawn, so it crosses
        // his spawn point just after he appears. The whole ping goes first: the death line came one way late, the release goes one way.
        int ping = Math.round(PingTracker.automationMs() / 50.0f);
        int plannedAt = TickTimersFeature.GOLDOR_START_TICKS - (int) Math.floor(arc[2]) - ping + cfg.getStunOffsetTicks();
        if (since < plannedAt - DRAW_TICKS - SWAP_LEAD) {
            return;
        }
        if (since >= plannedAt) {
            noShot("too late: the shot leaves " + plannedAt + " ticks after Storm's death line, and you were ready at " + since + ".");
            step = Step.DONE;
            return;
        }
        if (ItemIdentity.findHotbarSlot(player, LAST_BREATH) < 0) {
            noShot("no Last Breath in your hotbar.");
            step = Step.DONE;
            return;
        }
        releaseAt = plannedAt;
        marker = null;
        step = Step.SWAP;
        LOGGER.info("[AutoI4] Goldor stun planned: release at Storm death + {} (flight {} ticks, ping {} ticks)",
                releaseAt, String.format(java.util.Locale.ROOT, "%.1f", arc[2]), ping);
    }

    private static void swapIn(Minecraft client, LocalPlayer player, int since) {
        if (ItemIdentity.matches(player.getMainHandItem(), LAST_BREATH)) {
            step = Step.DRAW;
            draw(client, player, since);
            return;
        }
        int slot = ItemIdentity.findHotbarSlot(player, LAST_BREATH);
        if (HAND.overruled(player)) {
            fail(client, PICKED);
        } else if (slot < 0 || since >= releaseAt) {
            fail(client, "the Last Breath could not be held in time.");
        } else if (!HotbarSelect.swapWouldFlag() && ActionGate.tryAct(ActionGate.Actor.AUTO_I4_STUN_HOTBAR)) {
            HAND.take(client, player, slot);
        }
    }

    private static void draw(Minecraft client, LocalPlayer player, int since) {
        if (!ItemIdentity.matches(player.getMainHandItem(), LAST_BREATH)) {
            fail(client, HAND.overruled(player) ? PICKED : "the Last Breath left your hand.");
            return;
        }
        if (!keyHeld) {
            if (since < releaseAt - DRAW_TICKS || !ActionGate.tryAct(ActionGate.Actor.AUTO_I4_STUN)) {
                return;
            }
            // Vanilla's own held-key draw (startUseItem) starts later this tick.
            HeldKeys.press(client.options.keyUse, true);
            keyHeld = true;
            return;
        }
        if (since < releaseAt - TURN_LEAD) {
            return;
        }
        if (marker == null) {
            Vec3 eye = player.getEyePosition();
            double[] arc = ArrowArc.lowArc(eye, BossShot.GOLDOR_SPAWN);
            marker = arc == null ? BossShot.GOLDOR_SPAWN : eye.add(ArrowArc.look(arc[0], arc[1]).scale(MARKER));
        }
        boolean late = since >= releaseAt + LATE_TICKS;
        if (!player.isUsingItem()) {
            if (late) {
                fail(client, "the draw never started.");
            }
            return;
        }
        boolean turned = TURN.readyBox(player, AABB.ofSize(marker, 0.1, 0.1, 0.1), marker, MARKER + 1.0);
        // A queued hotbar key ends the draw later this tick, so not even a late release would shoot.
        if (ActionGate.hisSwapQueued(client) || !late && (since < releaseAt || !turned
                || ActionGate.hisClickQueued(client.options.keyAttack) || ActionGate.hisClickQueued(client.options.keyUse)
                || !ActionGate.tryAct(ActionGate.Actor.AUTO_I4_STUN))) {
            return;
        }
        // Vanilla releases later this tick, after the hotbar keys and dropping queued clicks, so neither lands behind the
        // release (experimental GrimAC PacketOrderI/E). Under a screen handleKeybinds does not run.
        keyHeld = false;
        HeldKeys.press(client.options.keyUse, false);
        if (com.killer560.hub.compat.McCompat.screen(client) != null) {
            client.gameMode.releaseUsingItem(player);
        }
        if (client instanceof com.killer560.hub.util.mixin.ZpewMinecraftAccessor m) {
            m.killer560smod$setRightClickDelay(4);
        }
        shots++;
        lastReleaseTick = since;
        ModChat.log("[Auto Stun Goldor] released at Storm death + " + since + (late ? " (late)" : ""));
        step = Step.BACK;
        backWait = 0;
    }

    private static void swapBack(Minecraft client, LocalPlayer player) {
        if (Islands.physical(client, client.options.keyUse)) {
            HeldKeys.press(client.options.keyUse, true);
        }
        if (!HAND.owed(player) || ++backWait > SWAP_BACK_BUDGET) {
            finish(client, Step.DONE, null);
        } else if (!HotbarSelect.swapWouldFlag() && ActionGate.tryAct(ActionGate.Actor.AUTO_I4_STUN_HOTBAR)) {
            HAND.giveBack(client, player);
            step = Step.DONE;
        }
    }

    /** Says in his chat, once a fight, why the shot he switched on is not coming. */
    private static void noShot(String why) {
        int fight = I4SensorsFeature.fightTick();
        if (fight == toldFight || I4SensorsFeature.ticksSinceGoldorLine() > TELL_TICKS) {
            return;
        }
        toldFight = fight;
        ModChat.send("Auto Stun Goldor", ModChat.text("No shot: " + why));
    }

    /** A shot under way that cannot be made: the swap back, and the reason. */
    private static void fail(Minecraft client, String why) {
        finish(client, Step.BACK, null);
        noShot(why);
    }

    /** Ends the run: the use key goes back to his real one (a draw in progress is then his), then {@code next}. */
    private static void finish(Minecraft client, Step next, String why) {
        giveKeyBack(client);
        if (why != null && busy()) {
            ModChat.log("[Auto Stun Goldor] stopped: " + why);
        }
        if (next != Step.BACK) {
            HAND.forget();
        }
        backWait = 0;
        step = next;
    }

    private static void giveKeyBack(Minecraft client) {
        if (keyHeld) {
            keyHeld = false;
            HeldKeys.press(client.options.keyUse, Islands.physical(client, client.options.keyUse));
        }
    }

    public static int shots() { return shots; }
    public static int lastReleaseTick() { return lastReleaseTick; }
}
