package com.killer560.hub.petwheel;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.petwheel.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.util.ActionGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.Slot;

import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;

/**
 * Right-click-a-slot half of the wheel's edit mode: opens the real {@code /pets} menu, then captures and CANCELS the
 * player's own next click on a pet slot (never replayed, so nothing is equipped) and puts that pet in the slot. One pick at a
 * time, never queued.
 */
final class PetWheelEditor {

    private static final Pattern PETS_TITLE = Pattern.compile("^(?:\\((\\d+)/(\\d+)\\)\\s*)?Pets$");

    private static boolean armed = false;
    private static boolean sentCommand = false;
    private static int targetSlotIndex = -1;
    private static Screen returnParent = null;
    /** Ticks since the pick's /pets went out; past the expiry with no container screen open, the pick is dropped. */
    private static int ticksSinceCommand = 0;
    private static final int COMMAND_EXPIRY_TICKS = 100;
    /** True while the /pets menu this pick opened is on screen (set at its init, cleared by its remove hook). */
    private static boolean petsMenuOpen = false;

    private PetWheelEditor() {
    }

    /** Registered once from {@link PetWheelFeature#register()}. */
    static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("PetWheelEditor.tick", PetWheelEditor::tick));
        ScreenEvents.AFTER_INIT.register(PetWheelEditor::onScreenInit);
    }

    /** Called by {@link PetWheelScreen} on a right click of slot {@code wheelIndex} in edit mode; the screen closes itself when this is armed. */
    static void beginPick(int wheelIndex, PetWheelScreen editScreen) {
        if (armed) return;
        armed = true;
        sentCommand = false;
        targetSlotIndex = wheelIndex;
        returnParent = editScreen.editParent();
        Minecraft client = Minecraft.getInstance();
        McCompat.setScreen(client, null);
    }

    private static void tick(Minecraft client) {
        if (!armed) return;
        if (sentCommand) {
            // /pets never opened: drop the pick, or his own next /pets click would be canceled. Reopen the edit wheel only with no screen up.
            if (++ticksSinceCommand > COMMAND_EXPIRY_TICKS && !petsMenuOpen) {
                if (McCompat.screen(client) == null) {
                    reopenEditScreen();
                } else {
                    cancel("another screen is open");
                }
            }
            return;
        }
        if (McCompat.screen(client) != null) return;
        LocalPlayer player = client.player;
        if (player == null || player.connection == null) {
            cancel("no player");
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.PET_WHEEL_CMD)) return;
        player.connection.sendCommand("pets");
        sentCommand = true;
        ticksSinceCommand = 0;
    }

    private static void onScreenInit(Minecraft client, Screen screen, int w, int h) {
        if (!armed || !sentCommand) return;
        if (!(screen instanceof AbstractContainerScreen<?> container)
                || !PETS_TITLE.matcher(container.getTitle().getString()).matches()) {
            return;
        }
        petsMenuOpen = true;
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> onPetsClick(container, event));
        ScreenEvents.remove(screen).register(s -> {
            petsMenuOpen = false;
            // Still armed: the menu closed without a pick; reopen the edit wheel unchanged.
            if (armed) {
                reopenEditScreen();
            }
        });
    }

    private static boolean onPetsClick(AbstractContainerScreen<?> screen, MouseButtonEvent event) {
        if (!armed || com.killer560.hub.compat.McInput.button(event) != 0) return true;
        AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) screen;
        Slot hovered = accessor.killer560smod$getHoveredSlot();
        if (hovered == null) {
            return true; // Next Page / outside any slot - let vanilla handle it normally
        }
        PetEntry entry = PetsMenuScanner.scanSlot(hovered.getItem());
        if (entry == null) {
            return true; // empty slot / non-pet item / navigation item - normal click goes through
        }
        int slot = targetSlotIndex;
        armed = false; // consumed - the ScreenEvents.remove hook above must not also try to reopen
        PetWheelConfig cfg = PetWheelConfig.getInstance();
        cfg.recordSeenPet(entry); // definitely a real pet now, same bookkeeping a passive scan tick would do
        cfg.replaceOrAppendWheelSlot(slot, entry);
        cfg.save();
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (McCompat.screen(client) == screen) {
                screen.onClose();
            }
            reopenEditScreen();
        });
        return false; // canceled - never reaches vanilla's own summon/despawn click handling
    }

    private static void reopenEditScreen() {
        Screen parent = returnParent;
        armed = false;
        sentCommand = false;
        targetSlotIndex = -1;
        returnParent = null;
        Minecraft.getInstance().execute(() -> McCompat.setScreen(Minecraft.getInstance(), PetWheelScreen.forEdit(parent)));
    }

    private static void cancel(String why) {
        armed = false;
        sentCommand = false;
        targetSlotIndex = -1;
        returnParent = null;
    }
}
