package com.killer560.hub.loadoutkeybinds;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ContainerInput;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Loadout GUI keybind navigation: in Hypixel's "(N/M) Loadout" menu (up to 12 loadout slots a page) number-row keys and
 * the left/right arrows click the slots and page arrows with a container click, like {@code AutoLeapFeature}/{@code SlotBinds}.
 */
public final class LoadoutKeybindsFeature {

    /** "(N/M) Loadouts": page N of M. */
    public static final Pattern LOADOUT_TITLE = Pattern.compile("\\((\\d)/(\\d)\\) Loadout");
    static final int[] LOADOUT_SLOTS = {
            14, 15, 16,
            23, 24, 25,
            32, 33, 34,
            41, 42, 43
    };

    /** Every page's Next Page / Previous Page arrow. */
    public static final int NEXT_PAGE_SLOT = 44;
    public static final int PREVIOUS_PAGE_SLOT = 17;
    /** 12 loadouts a page, and the title has one digit a page. */
    public static final int MAX_LOADOUT = 9 * 12;

    /** The menu slot holding loadout {@code n} (1-12). */
    public static int slotOf(int n) {
        return LOADOUT_SLOTS[n - 1];
    }

    /** The loadout number (1-12) whose item sits in menu slot {@code slot}, or 0 for any other slot. */
    public static int loadoutAt(int slot) {
        for (int i = 0; i < LOADOUT_SLOTS.length; i++) {
            if (LOADOUT_SLOTS[i] == slot) {
                return i + 1;
            }
        }
        return 0;
    }

    private LoadoutKeybindsFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(LoadoutKeybindsFeature::onScreenInit);
        LoadoutSwapper.register();
        LoadoutHighlight.register();
    }

    /** True for Hypixel's "(N/M) Loadout" menu - the one screen any of this feature's clicks go to. */
    static boolean isLoadoutScreen(Screen screen) {
        return screen instanceof AbstractContainerScreen<?> container
                && LOADOUT_TITLE.matcher(container.getTitle().getString()).find();
    }

    private static void onScreenInit(Minecraft client, Screen screen, int scaledWidth, int scaledHeight) {
        if (!LoadoutKeybindsConfig.getInstance().isEnabled()
                || !(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            return;
        }
        ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> !press(client, containerScreen, com.killer560.hub.compat.McInput.key(event)));
        // Mouse buttons are stored as KeyUtil mouse codes, so a matching press is that bind; any other click goes through.
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) ->
                !press(client, containerScreen, com.killer560.hub.util.KeyUtil.codeForMouseButton(com.killer560.hub.compat.McInput.button(event))));
    }

    /** Clicks the loadout or page arrow bound to {@code code} (a key or a KeyUtil mouse code); true if it did. */
    private static boolean press(Minecraft client, AbstractContainerScreen<?> containerScreen, int code) {
        if (code == -1 || client.gameMode == null || client.player == null) {
            return false;
        }
        LoadoutKeybindsConfig cfg = LoadoutKeybindsConfig.getInstance();
        // Which bind this is comes first (a few int compares); the title regex runs only for a bound key.
        boolean next = code == cfg.getNextPageKey();
        boolean previous = !next && code == cfg.getPreviousPageKey();
        int keyIndex = -1;
        if (!next && !previous) {
            for (int i = 0; i < LOADOUT_SLOTS.length; i++) {
                if (cfg.getSlotKey(i) == code) {
                    keyIndex = i;
                    break;
                }
            }
            if (keyIndex == -1) {
                return false;
            }
        }
        Matcher matcher = LOADOUT_TITLE.matcher(containerScreen.getTitle().getString());
        if (!matcher.find()) {
            return false;
        }
        int current = Integer.parseInt(matcher.group(1));
        int total = Integer.parseInt(matcher.group(2));
        int slot;
        if (next) {
            if (current >= total) {
                return false;
            }
            slot = NEXT_PAGE_SLOT;
        } else if (previous) {
            if (current <= 1) {
                return false;
            }
            slot = PREVIOUS_PAGE_SLOT;
        } else {
            slot = LOADOUT_SLOTS[keyIndex];
        }
        if (LoadoutSwapper.isBusy()) {
            // An "Open, Swap, Close" is driving this menu: swallow his bound key rather than send a second click.
            return true;
        }
        client.gameMode.handleContainerInput(containerScreen.getMenu().containerId, slot, 0,
                ContainerInput.PICKUP, client.player);
        return true;
    }
}
