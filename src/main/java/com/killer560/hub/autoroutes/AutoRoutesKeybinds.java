package com.killer560.hub.autoroutes;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.autoroutes.AutoRoutesCommands.Action;
import com.killer560.hub.util.KeyUtil;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import java.util.Arrays;
import com.killer560.hub.compat.McCompat;

/**
 * Raw-polled keybinds for every {@code /ar} command, one key per {@link Action} stored in {@link AutoRoutesConfig}, default
 * {@link KeyUtil#NONE}. Polled with {@link KeyUtil#isKeyDown} (not vanilla {@code KeyMapping}s), edge-triggered, inert while
 * any screen is open; a press runs {@link Action#run()}, the same path as the command.
 */
public final class AutoRoutesKeybinds {

    private static final Action[] ACTIONS = Action.values();
    private static final boolean[] wasDown = new boolean[ACTIONS.length];

    private AutoRoutesKeybinds() {
    }

    /** Call once from {@code Killer560ModClient#onInitializeClient} (see INTEGRATION.md). */
    public static void register() {
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AutoRoutesKeybinds.tick", com.killer560.hub.util.FeatureBits.register("Auto Routes keybinds tick", () -> AutoRoutesConfig.getInstance().isEnabledRaw()), AutoRoutesKeybinds::tick));
    }

    private static void tick(Minecraft client) {
        try {
            if (McCompat.screen(client) != null || client.player == null || client.getWindow() == null
                    || !AutoRoutesConfig.getInstance().isEnabledRaw()) {
                // Reset the edge state so a key held while a screen opened does not fire when it closes.
                Arrays.fill(wasDown, false);
                return;
            }
            AutoRoutesConfig cfg = AutoRoutesConfig.getInstance();
            for (int i = 0; i < ACTIONS.length; i++) {
                boolean down = KeyUtil.isKeyDown(client.getWindow(), cfg.getKeybind(ACTIONS[i].id));
                if (down && !wasDown[i]) {
                    ACTIONS[i].run();
                }
                wasDown[i] = down;
            }
        } catch (Exception e) {
            // Action#run fences its own body; a throwing tick handler would take the whole client tick, so swallow it.
            Arrays.fill(wasDown, false);
        }
    }
}
