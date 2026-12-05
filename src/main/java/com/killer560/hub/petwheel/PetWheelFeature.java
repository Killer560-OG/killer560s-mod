package com.killer560.hub.petwheel;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import java.util.List;
import com.killer560.hub.compat.McCompat;

/**
 * Entry point: polls the wheel keybind raw and drives {@link PetWheelScreen} open/closed for both modes; never opens
 * over another screen.
 */
public final class PetWheelFeature {

    private static boolean keyWasDown = false;

    private PetWheelFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PetWheelFeature.tick", com.killer560.hub.util.FeatureBits.register("Pet Wheel tick", () -> PetWheelConfig.getInstance().isEnabled()), PetWheelFeature::tick));
        PetSummoner.register();
        PetWheelEditor.register();
    }

    private static void tick(Minecraft client) {
        PetWheelConfig cfg = PetWheelConfig.getInstance();
        if (!cfg.isEnabled() || !SkyblockGate.allows()) {
            keyWasDown = false;
            PetsMenuScanner.reset();
            return;
        }
        PetsMenuScanner.tick(client);

        if (client.player == null || client.getWindow() == null || cfg.getKeyCode() == KeyUtil.NONE) {
            keyWasDown = false;
            return;
        }
        boolean down = KeyUtil.isBindDown(client.getWindow(), cfg.getKeyCode());
        boolean pressedEdge = down && !keyWasDown;
        boolean releasedEdge = !down && keyWasDown;
        keyWasDown = down;

        if (pressedEdge && McCompat.screen(client) == null && !PetSummoner.isBusy()) {
            openWheel(client, cfg);
        } else if (releasedEdge && cfg.getMode() == PetWheelConfig.InteractionMode.HOLD_RELEASE
                && McCompat.screen(client) instanceof PetWheelScreen wheel) {
            // Fallback for a release the screen never saw.
            wheel.confirmSelection();
        }
    }

    private static void openWheel(Minecraft client, PetWheelConfig cfg) {
        List<PetEntry> pets = cfg.getWheelPets();
        if (pets.isEmpty() && cfg.getPageCount() <= 1) {
            return; // an empty current page still opens when there are other pages to scroll to
        }
        McCompat.setScreen(client, new PetWheelScreen(pets, cfg.getScalePercent() / 100f, cfg.getMode()));
    }

    /** Called by {@link PetWheelScreen} once a slice is confirmed (click, or key release in hold mode). */
    static void summon(PetEntry pet) {
        if (pet != null) {
            PetSummoner.request(pet);
        }
    }
}
