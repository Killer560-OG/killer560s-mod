package com.killer560.hub.maskinvincibility;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.livemap.LiveMapFeature;
import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.slf4j.Logger;

import java.util.List;

/**
 * Auto Mask's two modes, swap order and location gates: this decides WHEN and TO WHAT, {@link MaskSwapper} does the
 * swap. Cheat build only. <b>Keybind</b>: a press of {@link MaskInvincibilityConfig#getSwapKey()} (no screen open) picks
 * the first usable target in the order. <b>Full Auto</b>: {@link #onProc} swaps once per proc; one landing under a screen
 * or during another swap is kept {@link #PENDING_TICKS} and started when it can be. Nothing on cooldown, worn, switched
 * off, not owned or already summoned is picked; with nothing left it says so in chat once.
 */
public final class AutoMask {

    private static final Logger LOGGER = ModLog.get("killer560smod-automask");
    private static final String CHAT = "Auto Mask";
    /** How long a Full Auto proc that could not start at once (screen open, swap running, command floor) is kept. */
    static final int PENDING_TICKS = 100;

    private static final List<MaskSwapper.Target> MASK_FIRST =
            List.of(MaskSwapper.Target.SPIRIT, MaskSwapper.Target.BONZO, MaskSwapper.Target.PHOENIX);
    private static final List<MaskSwapper.Target> PHOENIX_FIRST =
            List.of(MaskSwapper.Target.PHOENIX, MaskSwapper.Target.SPIRIT, MaskSwapper.Target.BONZO);

    private static long tickNo = 0L;
    private static long pendingUntilTick = -1L;
    private static boolean keyWasDown = true;
    /** The last thing Auto Mask decided, for the log and the testkit ("swap Spirit Mask (key)", "blocked: Boss Only"...). */
    private static String lastDecision = "";
    private static long decisionSeq = 0L;

    private AutoMask() {
    }

    /** From {@link MaskInvincibilityFeature#register()}, after {@link MaskSwapper#register()}: the swapper has counted
     *  this START tick already, so a press's first step goes out exactly Swap Step Delay ticks after the press tick. */
    static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("AutoMask", AutoMask::tick));
    }

    /** The order for the current Swap Order setting. */
    public static List<MaskSwapper.Target> order() {
        return MaskInvincibilityConfig.getInstance().getSwapOrder() == MaskInvincibilityConfig.SwapOrder.PHOENIX_FIRST
                ? PHOENIX_FIRST : MASK_FIRST;
    }

    public static String lastDecision() { return lastDecision; }

    public static long decisionSeq() { return decisionSeq; }

    /** Null when Dungeons Only / Boss Only allow acting here, otherwise the setting that refuses. */
    public static String gateRefusal() {
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        boolean inDungeon = DungeonState.isInDungeon();
        if (cfg.isAutoMaskBossOnly() && !(inDungeon && LiveMapFeature.isInBoss())) return "Boss Only";
        if (cfg.isAutoMaskDungeonsOnly() && !inDungeon) return "Dungeons Only";
        return null;
    }

    /** Full Auto: Mask Invincibility saw the worn mask (or Phoenix) proc. */
    static void onProc(String label) {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) return;
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        if (!cfg.isAutoSwapEnabled() || cfg.getAutoMaskMode() != MaskInvincibilityConfig.AutoMaskMode.FULL_AUTO) return;
        String gate = gateRefusal();
        if (gate != null) {
            decide("blocked: " + gate + " (" + label + " proc)");
            return;
        }
        pendingUntilTick = tickNo + PENDING_TICKS;
        tryPending(Minecraft.getInstance());
    }

    private static void tick(Minecraft client) {
        tickNo++;
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        if (!cfg.isAutoSwapEnabled() || !cfg.isEnabled() || client.player == null) {
            pendingUntilTick = -1L;
            keyWasDown = true;
            return;
        }
        if (pendingUntilTick >= 0) {
            if (tickNo > pendingUntilTick || cfg.getAutoMaskMode() != MaskInvincibilityConfig.AutoMaskMode.FULL_AUTO) {
                if (tickNo > pendingUntilTick) {
                    decide("dropped: the proc's swap could not start in " + PENDING_TICKS + " ticks");
                }
                pendingUntilTick = -1L;
            } else {
                tryPending(client);
            }
        }
        if (cfg.getAutoMaskMode() != MaskInvincibilityConfig.AutoMaskMode.KEYBIND) {
            keyWasDown = true;
            return;
        }
        // Under a screen the key is counted as held, so a press must start after the screen closed: typing the bound
        // letter in chat, or the press that closed the screen, never swaps.
        boolean down = McCompat.screen(client) != null || KeyUtil.isBindDown(client.getWindow(), cfg.getSwapKey());
        if (down && !keyWasDown && McCompat.screen(client) == null) {
            onKeyPress(client);
        }
        keyWasDown = down;
    }

    private static void onKeyPress(Minecraft client) {
        String gate = gateRefusal();
        if (gate != null) {
            ModChat.send(CHAT, ModChat.bad(gate + " is on - not swapping here."));
            decide("blocked: " + gate + " (key)");
            return;
        }
        if (MaskSwapper.isBusy()) {
            ModChat.send(CHAT, ModChat.bad("A swap is already running."));
            decide("busy (key)");
            return;
        }
        MaskSwapper.Target target = pick();
        if (target == null) {
            nothingAvailable("key");
            return;
        }
        if (MaskSwapper.request(target, CHAT)) {
            decide("swap " + target.label() + " (key)");
        } else {
            ModChat.send(CHAT, ModChat.bad("Couldn't start the swap to " + target.label() + " yet."));
            decide("refused " + target.label() + " (key)");
        }
    }

    private static void tryPending(Minecraft client) {
        if (client.player == null || com.killer560.hub.util.ModScreens.blocksAutomation(client) || MaskSwapper.isBusy()) {
            return; // kept; started on the first tick nothing is in the way
        }
        MaskSwapper.Target target = pick();
        if (target == null) {
            pendingUntilTick = -1L;
            nothingAvailable("proc");
            return;
        }
        if (MaskSwapper.request(target, CHAT)) {
            pendingUntilTick = -1L;
            decide("swap " + target.label() + " (proc)");
        }
        // false (the command floor): kept, asked again next tick - a local check, nothing is sent.
    }

    /** The Swap To Spirit / Bonzo / Phoenix switches: off means Auto Mask never swaps to that one, whatever its place in the order. */
    static boolean allowedToSwapTo(MaskSwapper.Target target) {
        MaskInvincibilityConfig cfg = MaskInvincibilityConfig.getInstance();
        return switch (target) {
            case SPIRIT -> cfg.isAutoSwapSpirit();
            case BONZO -> cfg.isAutoSwapBonzo();
            case PHOENIX -> cfg.isAutoSwapPhoenix();
        };
    }

    private static MaskSwapper.Target pick() {
        return MaskSwapper.pickTarget(order(),
                t -> !allowedToSwapTo(t) || MaskInvincibilityFeature.unusable(t));
    }

    private static void nothingAvailable(String why) {
        boolean anyAllowed = false;
        for (MaskSwapper.Target t : MaskSwapper.Target.values()) {
            anyAllowed |= allowedToSwapTo(t);
        }
        if (!anyAllowed) {
            ModChat.send(CHAT, ModChat.bad("Nothing to swap to - the masks are turned off in Auto Mask (Swap To Spirit, Bonzo and Phoenix)."));
            decide("nothing available (" + why + "): all turned off in Auto Mask");
            return;
        }
        ModChat.send(CHAT, ModChat.bad("Nothing to swap to - every mask and Phoenix is on cooldown, worn, out or not owned."));
        decide("nothing available (" + why + ")");
    }

    private static void decide(String what) {
        lastDecision = what;
        decisionSeq++;
        LOGGER.info("[AutoMask] {}", what);
    }
}
