package com.killer560.hub.loadoutkeybinds;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;

import java.util.regex.Pattern;

/**
 * Loadout GUI keybind navigation: in Hypixel's "(N/M) Loadout" menu (up to 12 loadout slots a page) number-row keys and
 * the left/right arrows click the slots and page arrows with a container click, like {@code AutoLeapFeature}/{@code SlotBinds}.
 * Wardrobe Keybinds is the same code on the "(N/M) Armor Sets" menu ({@link KeyMenu}).
 */
public final class LoadoutKeybindsFeature {

    /** "(N/M) Loadouts": page N of M. */
    public static final Pattern LOADOUT_TITLE = Pattern.compile("\\((\\d)/(\\d)\\) Loadout");
    static final int[] LOADOUT_SLOTS = LoadoutSlots.LOADOUT_SLOTS;

    /** Every page's Next Page / Previous Page arrow. */
    public static final int NEXT_PAGE_SLOT = 44;
    public static final int PREVIOUS_PAGE_SLOT = 17;
    /** 12 loadouts a page, and the title has one digit a page. */
    public static final int MAX_LOADOUT = 9 * 12;

    /** The menu slot holding loadout {@code n} (1-12). */
    public static int slotOf(int n) { return LoadoutSlots.slotOf(n); }

    /** The loadout number (1-12) whose item sits in menu slot {@code slot}, or 0 for any other slot. */
    public static int loadoutAt(int slot) { return LoadoutSlots.loadoutAt(slot); }

    private LoadoutKeybindsFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(LoadoutKeybindsFeature::onScreenInit);
        LoadoutSwapper.register();
        LoadoutHighlight.register();
    }

    /** True for Hypixel's "(N/M) Loadout" menu. */
    static boolean isLoadoutScreen(Screen screen) {
        return isMenu(screen, KeyMenu.LOADOUT);
    }

    static boolean isMenu(Screen screen, KeyMenu menu) {
        return screen instanceof AbstractContainerScreen<?> container
                && menu.title.matcher(container.getTitle().getString()).find();
    }

    private static void onScreenInit(Minecraft client, Screen screen, int scaledWidth, int scaledHeight) {
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)
                || !LoadoutKeybindsConfig.getInstance().isEnabled() && !WardrobeKeybindsConfig.getInstance().isEnabled()) {
            return;
        }
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> !press(client, containerScreen, com.killer560.hub.compat.McInput.key(event)));
        // Mouse buttons are stored as KeyUtil mouse codes, so a matching press is that bind; any other click goes through.
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) ->
                !press(client, containerScreen, com.killer560.hub.util.KeyUtil.codeForMouseButton(com.killer560.hub.compat.McInput.button(event))));
    }

    private static boolean press(Minecraft client, AbstractContainerScreen<?> containerScreen, int code) {
        for (KeyMenu menu : KeyMenu.values()) {
            if (menu.config().isEnabled() && press(client, containerScreen, code, menu)) {
                return true;
            }
        }
        return false;
    }

    /** Clicks the slot or page arrow bound to {@code code} (a key or a KeyUtil mouse code); true if the key was used. */
    private static boolean press(Minecraft client, AbstractContainerScreen<?> containerScreen, int code, KeyMenu menu) {
        if (code == -1 || client.gameMode == null || client.player == null) {
            return false;
        }
        KeyMenuConfig cfg = menu.config();
        // Which bind this is comes first (a few int compares); the title regex runs only for a bound key.
        boolean next = code == cfg.getNextPageKey();
        boolean previous = !next && code == cfg.getPreviousPageKey();
        int keyIndex = -1;
        if (!next && !previous) {
            for (int i = 0; i < cfg.slotCount(); i++) {
                if (cfg.getSlotKey(i) == code) {
                    keyIndex = i;
                    break;
                }
            }
            if (keyIndex == -1) {
                return false;
            }
        }
        int[] page = menu.page(containerScreen.getTitle().getString());
        if (page == null) {
            return false;
        }
        int slot;
        if (next) {
            if (page[0] >= page[1]) {
                return false;
            }
            slot = menu.nextSlot;
        } else if (previous) {
            if (page[0] <= 1) {
                return false;
            }
            slot = menu.previousSlot;
        } else {
            slot = menu.slots[keyIndex];
        }
        if (LoadoutSwapper.isBusy()) {
            // An "Open, Swap, Close" or a pending auto close owns this menu: swallow the key, no second click.
            return true;
        }
        if (menu == KeyMenu.WARDROBE && keyIndex >= 0
                && KeyMenu.dye(containerScreen.getMenu().getSlot(slot).getItem()) != KeyMenu.Dye.READY) {
            return true; // empty, locked or already on: the key is used up, nothing is clicked
        }
        if (keyIndex >= 0 && cfg.isAutoClose()) {
            LoadoutSwapper.awaitConfirm(menu, keyIndex);
        }
        client.gameMode.handleContainerInput(containerScreen.getMenu().containerId, slot, 0,
                ContainerInput.PICKUP, client.player);
        return true;
    }
}
