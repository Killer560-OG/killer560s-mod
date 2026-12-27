package com.killer560.hub.loadoutkeybinds;

import com.killer560.hub.util.mixin.KeyMappingKeyAccessor;
import com.killer560.hub.croesus.DungeonChestValuer;
import com.killer560.hub.compat.McCompat;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.ServerCommands;
import com.killer560.hub.util.ServerLag;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

/**
 * A slot key set to "Open, Swap, Close": pressed with no screen open, it sends {@code /loadouts} (or {@code /wardrobe},
 * see {@link KeyMenu}), waits for that menu, clicks that slot, and closes the menu. Auto Close On Change reuses the
 * close step after an in-menu key: a loadout that offers itself closes at once and its equip line is checked afterwards
 * (none: the swap is taken again, once); anything else waits for the server to show the swap, then closes.
 * <p>
 * The {@code /loadouts} is his own key press, so it only tells {@link ActionGate} it happened ({@link ActionGate#noteCommand}).
 * The click and the close are automation, each through {@link ActionGate#tryAct}, so one per tick and never on another
 * screen. If the menu has not opened within {@link #OPEN_TIMEOUT_MS} he is told in chat.
 * <p>
 * Keys are polled at the START of the client tick with no screen open, so a key typed into another screen never fires.
 * Inside the loadout menu every slot key is handled by {@link LoadoutKeybindsFeature}'s screen hook and just clicks.
 */
public final class LoadoutSwapper {

    private static final Logger LOGGER = ModLog.get("killer560smod-loadoutkeybinds");
    private static final String CHAT = "Loadout Keybinds";
    /** How long /loadouts has to bring the menu up. */
    static final long OPEN_TIMEOUT_MS = 5_000L;
    /** How long the click and the close may wait on the gate before giving up (without closing anything else). */
    private static final long STEP_TIMEOUT_MS = 3_000L;
    private static final int PLAYER_INVENTORY_SLOTS = 36;

    private enum Stage { IDLE, AWAIT_MENU, CLICK, CONFIRM, CLOSE }

    private static Stage stage = Stage.IDLE;
    private static KeyMenu menu = KeyMenu.LOADOUT;
    private static int equipsBefore;
    private static int slotIndex = -1;
    private static long phaseStartedMs = 0L;
    private static long startedMs = 0L;
    private static long clickTick = -1L;
    private static Object lastLevel = null;
    /** A loadout click whose menu closed without waiting: its slot (-1 none), and whether this is the second go at it. */
    private static int owedSlot = -1;
    private static int owedBefore;
    private static long owedMs;
    private static long owedLag;
    private static boolean retaking;
    /** The menu page a page-arrow click left, until the next page's screen replaces it. */
    private static Screen turnedFrom;
    private static final boolean[][] wasDown = new boolean[KeyMenu.values().length][12];
    private static final boolean[] openWasDown = new boolean[KeyMenu.values().length];
    /** Test hook (docs/TESTING-HOOKS.md): stands in for the Open Loadouts key being held. Null in play. */
    public static volatile Boolean openKeyHeldForTest;

    private LoadoutSwapper() {
    }

    static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("LoadoutSwapper.tick", LoadoutSwapper::tick));
    }

    private static boolean lastSwapped;

    /** Selects Hypixel loadout {@code number} (1-{@link LoadoutKeybindsFeature#MAX_LOADOUT}; past 12 it pages there first) like an Open, Swap, Close key; the Inventory
     *  Sorter calls it. False, with nothing sent, while a swap runs, a menu is open or {@code number} is out of range. */
    public static boolean requestLoadout(Minecraft client, int number) {
        lastSwapped = false;
        return request(client, KeyMenu.LOADOUT, number - 1);
    }

    /** True when the last swap got as far as clicking the loadout and closing the menu. */
    public static boolean lastSwapped() {
        return lastSwapped;
    }

    /** Drops a running swap (a caller that was stopped); a menu it opened is closed. */
    public static void cancel(Minecraft client) {
        if (stage == Stage.IDLE) {
            return;
        }
        Screen screen = McCompat.screen(client);
        finish("canceled by the caller");
        if (LoadoutKeybindsFeature.isMenu(screen, menu)) {
            screen.onClose();
        }
    }

    public static boolean isBusy() {
        return stage != Stage.IDLE;
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            owedSlot = -1;
            if (stage != Stage.IDLE) {
                finish("world change");
            }
        }
        pollKeys(client);
        if (owedSlot >= 0) {
            checkOwed(client);
        }
        if (stage == Stage.IDLE) {
            return;
        }
        LocalPlayer player = client.player;
        if (player == null || client.gameMode == null) {
            finish("no player");
            return;
        }
        long now = System.currentTimeMillis();
        switch (stage) {
            case AWAIT_MENU -> awaitMenu(client, now);
            case CLICK -> click(client, player, now);
            case CONFIRM -> confirm(client, now);
            case CLOSE -> close(client, now);
            default -> finish("unreachable");
        }
    }

    /** Edge-detects every "Open, Swap, Close" and Open key, only while no screen is open. */
    private static void pollKeys(Minecraft client) {
        boolean noScreen = McCompat.screen(client) == null;
        for (KeyMenu m : KeyMenu.values()) {
            KeyMenuConfig cfg = m.config();
            boolean live = cfg.isEnabled() && client.player != null && client.getWindow() != null;
            boolean[] down = wasDown[m.ordinal()];
            for (int i = 0; i < cfg.slotCount(); i++) {
                int key = cfg.getSlotKey(i);
                boolean osc = live && cfg.getSlotMode(i) == LoadoutKeybindsConfig.Mode.OPEN_SWAP_CLOSE && key != KeyUtil.NONE;
                boolean held = osc && KeyUtil.isBindDown(client.getWindow(), key);
                // The key is the menu's: eat vanilla's queued clicks for it (a hotbar slot) at START_CLIENT_TICK, before
                // handleKeybinds reads them; a click found here is a press too.
                boolean clicked = osc && noScreen && consumeVanillaClicks(client, key);
                // Under a screen the state is tracked but never acted on, so a key held as the screen closes is not a press.
                if (((held && !down[i]) || clicked) && noScreen && stage == Stage.IDLE) {
                    request(client, m, i);
                }
                down[i] = held;
            }
            // The Open key: just the command, from any no-screen moment.
            int openKey = cfg.getOpenKey();
            boolean openLive = live && openKey != KeyUtil.NONE;
            Boolean forced = m == KeyMenu.LOADOUT ? openKeyHeldForTest : null;
            boolean openDown = openLive && (forced != null ? forced : KeyUtil.isBindDown(client.getWindow(), openKey));
            boolean openClicked = openLive && noScreen && consumeVanillaClicks(client, openKey);
            if (((openDown && !openWasDown[m.ordinal()]) || openClicked) && noScreen && stage == Stage.IDLE) {
                open(client, m);
            }
            openWasDown[m.ordinal()] = openDown;
        }
    }

    /** Sends the menu's command for its Open key. False, with nothing sent, while a menu is open or there is no player. */
    private static boolean open(Minecraft client, KeyMenu m) {
        LocalPlayer player = client.player;
        if (player == null || ActionGate.containerScreenOpen(client) || player.containerMenu != player.inventoryMenu) {
            return false;
        }
        if (!ServerCommands.toServer(m.command)) {
            return false;
        }
        ActionGate.noteCommand(ActionGate.Actor.LOADOUT_SWAP_CMD);
        LOGGER.info("[{}] Open key: /{} sent.", m.feature, m.command);
        return true;
    }

    /** Drains the queued clicks of every vanilla key mapping bound to {@code code}, so an Open, Swap, Close key does not also switch the hotbar slot. True if any was queued. */
    private static boolean consumeVanillaClicks(Minecraft client, int code) {
        boolean mouse = KeyUtil.isMouseCode(code);
        // code is a STORED (GLFW) code; the mapping's bound key is native, so compare in native numbering.
        InputConstants.Key want = mouse ? com.killer560.hub.compat.McInput.storedButtonInput(KeyUtil.mouseButton(code))
                : com.killer560.hub.compat.McInput.storedKeyInput(code);
        boolean any = false;
        for (KeyMapping mapping : client.options.keyMappings) {
            InputConstants.Key bound = ((KeyMappingKeyAccessor) (Object) mapping).killer560smod$getKey();
            if (bound == null || want == InputConstants.UNKNOWN || bound.getValue() != want.getValue()
                    || bound.getType() != want.getType()) {
                continue;
            }
            while (mapping.consumeClick()) {
                any = true;
            }
        }
        return any;
    }

    /** Starts a swap to slot {@code index + 1} (under a page's worth is page 1). False, with nothing sent, while one is running or a menu is open. */
    private static boolean request(Minecraft client, KeyMenu m, int index) {
        LocalPlayer player = client.player;
        if (stage != Stage.IDLE || player == null || index < 0 || index >= LoadoutKeybindsFeature.MAX_LOADOUT) {
            return false;
        }
        if (ActionGate.containerScreenOpen(client) || player.containerMenu != player.inventoryMenu) {
            return false;
        }
        if (!ServerCommands.toServer(m.command)) {
            return false;
        }
        ActionGate.noteCommand(ActionGate.Actor.LOADOUT_SWAP_CMD);
        begin(m, index, Stage.AWAIT_MENU);
        LOGGER.info("[{}] slot {}: /{} sent.", m.feature, index + 1, m.command);
        return true;
    }

    /** Auto Close On Change, called just before an in-menu key clicks slot {@code index} of the page shown. */
    static void awaitConfirm(KeyMenu m, int index) {
        equipsBefore = LoadoutHighlight.equipVersion();
        begin(m, index, Stage.CONFIRM);
        // Hypixel applies a loadout click sent ahead of the close (his logs); the wardrobe has no such proof and waits.
        if (m == KeyMenu.LOADOUT && McCompat.screen(Minecraft.getInstance()) instanceof AbstractContainerScreen<?> screen
                && LoadoutHighlight.equippable(DungeonChestValuer.cleanLore(screen.getMenu().getSlot(m.slots[index % m.slots.length]).getItem()))) {
            closeNext(System.currentTimeMillis());
            clickTick++; // the click is sent after this, outside a tick: a whole tick between it and the close
            owe(index);
        }
    }

    private static void owe(int index) {
        owedSlot = index;
        owedBefore = LoadoutHighlight.equipVersion();
        owedMs = System.currentTimeMillis();
        owedLag = ServerLag.mark();
    }

    /** No answer to a click whose menu is gone: it may have been refused. */
    private static void checkOwed(Minecraft client) {
        if (LoadoutHighlight.equipVersion() != owedBefore) {
            owedSlot = -1;
            return;
        }
        if (ServerLag.serverMsSince(owedMs, owedLag) <= STEP_TIMEOUT_MS) {
            return;
        }
        int index = owedSlot;
        owedSlot = -1;
        LOGGER.info("[{}] slot {}: no answer to the click (retaken {}).", KeyMenu.LOADOUT.feature, index + 1, retaking);
        if (!retaking && request(client, KeyMenu.LOADOUT, index)) {
            retaking = true;
            return;
        }
        retaking = false;
        ModChat.send(KeyMenu.LOADOUT.feature, ModChat.bad("Loadout " + (index + 1) + " wasn't confirmed - check what you have on."));
    }

    private static void begin(KeyMenu m, int index, Stage first) {
        menu = m;
        slotIndex = index;
        startedMs = System.currentTimeMillis();
        phaseStartedMs = startedMs;
        clickTick = -1L;
        turnedFrom = null;
        stage = first;
        owedSlot = -1;
        retaking = false;
    }

    /** Waits for the server to show the swap: the wardrobe dye reads equipped; a loadout's equip line or lore. */
    private static void confirm(Minecraft client, long now) {
        Screen screen = McCompat.screen(client);
        if (!LoadoutKeybindsFeature.isMenu(screen, menu)) {
            finish("menu already gone");
            return;
        }
        if (now - phaseStartedMs > STEP_TIMEOUT_MS) {
            finish("swap never confirmed, menu left open");
            return;
        }
        ItemStack stack = ((AbstractContainerScreen<?>) screen).getMenu().getSlot(menu.slots[slotIndex]).getItem();
        boolean done = menu == KeyMenu.WARDROBE ? KeyMenu.dye(stack) == KeyMenu.Dye.EQUIPPED
                : LoadoutHighlight.equipVersion() != equipsBefore
                || !stack.isEmpty() && LoadoutHighlight.selected(DungeonChestValuer.cleanLore(stack));
        if (done) {
            closeNext(now);
        }
    }

    /** The close goes on a later tick than this one. */
    private static void closeNext(long now) {
        stage = Stage.CLOSE;
        clickTick = ActionGate.currentTick();
        phaseStartedMs = now;
    }

    /** The wanted menu on screen with its items in, or null. Any other screen (another menu, chat) is never ours. */
    private static AbstractContainerScreen<?> menuScreen(Minecraft client) {
        Screen screen = McCompat.screen(client);
        if (!LoadoutKeybindsFeature.isMenu(screen, menu)) {
            return null;
        }
        AbstractContainerScreen<?> container = (AbstractContainerScreen<?>) screen;
        return hasItems(container.getMenu()) ? container : null;
    }

    private static boolean hasItems(AbstractContainerMenu container) {
        int containerSlots = Math.max(0, container.slots.size() - PLAYER_INVENTORY_SLOTS);
        return container.slots.stream().limit(containerSlots).anyMatch(slot -> !slot.getItem().isEmpty());
    }

    private static void awaitMenu(Minecraft client, long now) {
        if (menuScreen(client) != null) {
            LOGGER.info("[{}] slot {}: menu open {}ms after /{}.", menu.feature, slotIndex + 1, now - startedMs, menu.command);
            stage = Stage.CLICK;
            phaseStartedMs = now;
            return;
        }
        if (now - phaseStartedMs > OPEN_TIMEOUT_MS) {
            ModChat.send(menu.feature, ModChat.bad("The " + menu.menuName + " menu didn't open, so slot " + (slotIndex + 1)
                    + " wasn't swapped to (timed out)."));
            finish("menu never opened");
        }
    }

    private static void click(Minecraft client, LocalPlayer player, long now) {
        AbstractContainerScreen<?> screen = menuScreen(client);
        if (screen == null && turnedFrom != null && LoadoutKeybindsFeature.isMenu(McCompat.screen(client), menu)
                && now - phaseStartedMs <= STEP_TIMEOUT_MS) {
            return; // the next page is up, its items not yet
        }
        if (screen == null) {
            // Closed, or replaced by something that is not our menu: nothing of ours left to click or close.
            finish("menu went away before the click");
            return;
        }
        if (now - phaseStartedMs > STEP_TIMEOUT_MS) {
            finish(screen == turnedFrom ? "the next page never opened" : "click never got a tick");
            return;
        }
        if (screen == turnedFrom) {
            return;
        }
        int[] page = menu.page(screen.getTitle().getString()); // isMenu matched it, so not null
        int want = slotIndex / menu.slots.length + 1;
        if (want > page[1]) {
            ModChat.send(menu.feature, ModChat.bad(menu.noun + " " + (slotIndex + 1) + " isn't there: /" + menu.command
                    + " has " + page[1] + " page(s)."));
            screen.onClose();
            finish("no page " + want);
            return;
        }
        int at = page[0];
        int slot = at == want ? menu.slots[slotIndex % menu.slots.length] : at < want ? menu.nextSlot : menu.previousSlot;
        if (at == want && menu == KeyMenu.WARDROBE) {
            KeyMenu.Dye dye = KeyMenu.dye(screen.getMenu().getSlot(slot).getItem());
            if (dye != KeyMenu.Dye.READY) {
                // Never clicked: clicking the set that is on would take it off. Just close what was opened.
                if (dye == KeyMenu.Dye.UNUSABLE) {
                    ModChat.send(menu.feature, ModChat.bad(menu.noun + " " + (slotIndex + 1) + " is empty or locked."));
                }
                closeNext(now);
                return;
            }
        }
        if (!ActionGate.tryAct(ActionGate.Actor.LOADOUT_SWAP_MENU, screen)) {
            return;
        }
        // The page as it is now: after this click the clicked loadout sits on the cursor, which the cache does not take.
        if (menu == KeyMenu.LOADOUT && com.killer560.hub.modules.Modules.installed("invsort")) com.killer560.hub.invsort.InvSortLoadoutCache.tick(client);
        client.gameMode.handleContainerInput(screen.getMenu().containerId, slot, 0, ContainerInput.PICKUP, player);
        if (at != want) {
            turnedFrom = screen;
            phaseStartedMs = now;
            LOGGER.info("[{}] slot {}: page {} -> {} (menu slot {}).", menu.feature, slotIndex + 1, at, want, slot);
            return;
        }
        closeNext(now);
        if (retaking) {
            owe(slotIndex);
        }
        LOGGER.info("[{}] slot {}: clicked menu slot {} {}ms after /{}.", menu.feature, slotIndex + 1, slot,
                now - startedMs, menu.command);
    }

    private static void close(Minecraft client, long now) {
        Screen screen = McCompat.screen(client);
        if (!LoadoutKeybindsFeature.isMenu(screen, menu)) {
            // Hypixel closed it, or he opened something else: that is not ours to close.
            lastSwapped = true; // the loadout was clicked; Hypixel (or he) closed the menu first, so the swap happened
            finish("menu already gone");
            return;
        }
        if (now - phaseStartedMs > STEP_TIMEOUT_MS) {
            lastSwapped = true; // clicked already: the swap happened, only our close did not
            finish("close never got a tick");
            return;
        }
        if (ActionGate.currentTick() <= clickTick || !ActionGate.tryAct(ActionGate.Actor.LOADOUT_SWAP_MENU, screen)) {
            return;
        }
        screen.onClose();
        lastSwapped = true;
        finish("swapped and closed");
    }

    private static void finish(String why) {
        if (stage != Stage.IDLE) {
            LOGGER.info("[{}] slot {}: finished ({}) after {}ms.", menu.feature, slotIndex + 1, why,
                    System.currentTimeMillis() - startedMs);
        }
        stage = Stage.IDLE;
        slotIndex = -1;
        clickTick = -1L;
        turnedFrom = null;
    }
}
