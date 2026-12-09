package com.killer560.hub.invsort;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.autoroutes.ItemIdentity;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.experiments.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.macrostop.MacroStop;
import com.killer560.hub.storageoverlay.StoragePages;
import com.killer560.hub.util.ActionGate;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * Dump Into Chest: with a chest, Ender Chest page, backpack or barrel open, shift-clicks every inventory item into it, one
 * per paced tick through {@link ActionGate}. Never slot 8 ({@link InventoryLayout#LOCKED_SLOT}), never the hotbar unless
 * Dump Hotbar is on, never the SkyBlock Menu; only storage-titled menus qualify (a shift-click in a shop would buy or sell).
 * Each slot is clicked once; the run ends when all were tried, the container is full, or the screen closes. Cheat build only.
 * Take All From Chest is the mirror: shift-clicks every item of the open container into the inventory (a storage page's top
 * navigation row is never clicked), on the same switch, gate and pacing.
 */
public final class InvSortDump {

    private static final Logger LOGGER = ModLog.get("killer560smod-invsort");
    /** Container titles that are plain storage. Everything else (shops, the SkyBlock Menu, minions...) is refused. */
    private static final Pattern STORAGE_TITLE = Pattern.compile("(?i)(large )?chest|barrel|ender chest.*|.*backpack.*");
    private static final int BTN_H = 12;
    private static final int PANEL_BG = 0xE0201810;
    private static final int PANEL_BORDER = 0xFFCC6600;
    private static final String LABEL = "Dump Into Chest";
    private static final String TAKE_LABEL = "Take All From Chest";

    private static AbstractContainerScreen<?> running;
    private static final Set<Integer> tried = new HashSet<>();
    private static int wait;
    private static int moved;
    private static boolean keyWasDown;
    private static boolean taking;
    private static final int[][] rects = new int[2][];
    private static Screen rectFor;

    private InvSortDump() {
    }

    public static void register() {
        StoragePages.sideButtonWidth = InvSortDump::sideButtonWidth;
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ClientTickEvents.START_CLIENT_TICK.register(FeatureGuard.start("InvSortDump.tick", InvSortDump::tick));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("InvSortDump.keys", InvSortDump::pollKey));
        MacroStop.register("Inventory Dump", MacroStop.Kind.CLICK, InvSortDump::isRunning, why -> stop("you pressed " + why));
        ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
            if (!(screen instanceof AbstractContainerScreen<?> cs)) {
                return;
            }
            com.killer560.hub.gui.BelowTooltip.register(screen, (s, g, mx, my, delta) -> {
                try {
                    draw(cs, g, mx, my);
                } catch (Exception e) {
                    LOGGER.error("[InvSort] dump button draw failed", e);
                }
            });
            ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
                if (rectFor != screen || McInput.button(event) != 0 || !buttonVisible(cs)) {
                    return true;
                }
                for (int i = 0; i < 2; i++) {
                    int[] r = rects[i];
                    if (r != null && event.x() >= r[0] && event.x() < r[0] + r[2] && event.y() >= r[1] && event.y() < r[1] + r[3]) {
                        if (isRunning()) {
                            if (taking == (i == 1)) {
                                stop("stopped by user");
                            }
                        } else {
                            start(cs, i == 1);
                        }
                        return false;
                    }
                }
                return true;
            });
        });
    }

    public static boolean isRunning() {
        return running != null;
    }

    /** Whether a screen is a container the dump may fill. */
    public static boolean eligible(Screen screen) {
        if (!(screen instanceof AbstractContainerScreen<?> acs) || screen instanceof SortingInventoryScreen
                || screen instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen) {
            return false;
        }
        String title = acs.getTitle().getString().trim();
        return STORAGE_TITLE.matcher(title).matches() || StoragePages.storageKeyForTitle(title) != null;
    }

    /** Width the Storage Overlay's side buttons need so Dump Into Chest fits in the same column (0: no button wanted). */
    public static int sideButtonWidth() {
        InventorySorterConfig cfg = InventorySorterConfig.getInstance();
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || !cfg.isEnabled() || !cfg.isDumpButton()) {
            return 0;
        }
        Font font = Minecraft.getInstance().font;
        return Math.max(Math.max(font.width(LABEL), font.width("Stop Dumping")), Math.max(font.width(TAKE_LABEL), font.width("Stop Taking"))) + 10;
    }

    private static boolean buttonVisible(AbstractContainerScreen<?> cs) {
        InventorySorterConfig cfg = InventorySorterConfig.getInstance();
        return cfg.isEnabled() && cfg.isDumpButton() && McCompat.screen(Minecraft.getInstance()) == cs && eligible(cs)
                && !InventorySorterExecutor.isRunning();
    }

    private static void draw(AbstractContainerScreen<?> cs, GuiGraphicsExtractor g, int mx, int my) {
        rects[0] = null;
        rects[1] = null;
        rectFor = null;
        if (!buttonVisible(cs)) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        AbstractContainerScreenAccessor geo = (AbstractContainerScreenAccessor) cs;
        int[] dumpSlot = StoragePages.overlay().dumpSlot(cs);
        int[] takeSlot = StoragePages.overlay().takeSlot(cs);
        int dumpW = dumpSlot != null ? dumpSlot[2] : font.width(isRunning() && !taking ? "Stop Dumping" : LABEL) + 10;
        int takeW = takeSlot != null ? takeSlot[2] : font.width(isRunning() && taking ? "Stop Taking" : TAKE_LABEL) + 10;
        int dumpX = dumpSlot != null ? dumpSlot[0] : geo.killer560smod$getLeftPos() + 176 - dumpW;
        int y = Math.max(1, geo.killer560smod$getTopPos() - BTN_H - 3);
        for (int i = 0; i < 2; i++) {
            int[] slot = i == 0 ? dumpSlot : takeSlot;
            String label = i == 0 ? (isRunning() && !taking ? "Stop Dumping" : LABEL) : (isRunning() && taking ? "Stop Taking" : TAKE_LABEL);
            int w = i == 0 ? dumpW : takeW;
            int h = slot != null ? slot[3] : BTN_H;
            int x = slot != null ? slot[0] : i == 0 ? dumpX : dumpX - takeW - 4;
            int by = slot != null ? slot[1] : y;
            com.killer560.hub.containercover.ContainerCover.coverRect(cs, i == 0 ? "invsort.dump" : "invsort.take", x, by, x + w, by + h);
            if (slot != null) {
                StoragePages.drawSideButton(g, x, by, w, h, label, mx, my);
            } else {
                boolean hover = mx >= x && mx < x + w && my >= by && my < by + h;
                g.fill(x, by, x + w, by + h, hover ? 0xFF4A3010 : PANEL_BG);
                g.outline(x, by, w, h, ThemeAccent.accent(PANEL_BORDER));
                g.text(font, label, x + 5, by + 2, 0xFFFFFFFF, false);
            }
            rects[i] = new int[]{x, by, w, h};
        }
        rectFor = cs;
    }

    private static void pollKey(Minecraft client) {
        InventorySorterConfig cfg = InventorySorterConfig.getInstance();
        int key = cfg.getDumpKey();
        boolean down = key != KeyUtil.NONE && client.getWindow() != null && KeyUtil.isBindDown(client.getWindow(), key);
        boolean edge = down && !keyWasDown;
        keyWasDown = down;
        if (!edge || !cfg.isEnabled() || client.player == null || isRunning() || InventorySorterExecutor.isRunning()) {
            return;
        }
        Screen screen = McCompat.screen(client);
        if (eligible(screen)) {
            start((AbstractContainerScreen<?>) screen);
        }
    }

    /** Starts a dump into the open container. @return why not, or null. */
    public static String start(AbstractContainerScreen<?> cs) {
        return start(cs, false);
    }

    /** Starts a take-all out of the open container. @return why not, or null. */
    public static String startTake(AbstractContainerScreen<?> cs) {
        return start(cs, true);
    }

    private static String start(AbstractContainerScreen<?> cs, boolean take) {
        InventorySorterConfig cfg = InventorySorterConfig.getInstance();
        Minecraft client = Minecraft.getInstance();
        String why = null;
        if (!BuildVariant.CHEAT_FEATURES_ENABLED || !cfg.isEnabled() || client.player == null) {
            why = "The Auto Inventory Sorter is off.";
        } else if (isRunning() || InventorySorterExecutor.isRunning()) {
            why = "Something is already running.";
        } else if (!eligible(cs)) {
            why = "This menu is not a chest.";
        }
        if (why != null) {
            return why;
        }
        running = cs;
        taking = take;
        tried.clear();
        wait = 0;
        moved = 0;
        LOGGER.info("[InvSort] {} started (hotbar={})", take ? TAKE_LABEL : LABEL, cfg.isDumpHotbar());
        ModChat.log(InventorySorterCommands.FEATURE, ModChat.text(take ? "Taking everything out of the chest. Escape cancels."
                : "Dumping your inventory into the chest. Escape cancels."));
        return null;
    }

    private static void stop(String reason) {
        if (running == null) {
            return;
        }
        running = null;
        ModChat.send(InventorySorterCommands.FEATURE, ModChat.bad("Stopped: "), ModChat.text(reason));
        LOGGER.info("[InvSort] {} stopped: {} ({} clicks)", taking ? "Take" : "Dump", reason, tried.size());
    }

    private static void finish(String note) {
        running = null;
        ModChat.send(InventorySorterCommands.FEATURE, ModChat.good(taking ? "Took " : "Dumped "),
                ModChat.text(tried.size() + " stack" + (tried.size() == 1 ? "" : "s") + (taking ? " from the chest" : " into the chest") + note));
        LOGGER.info("[InvSort] {} done: {} clicks{}", taking ? "Take" : "Dump", tried.size(), note);
    }

    private static void tick(Minecraft client) {
        if (running == null) {
            return;
        }
        if (client.player == null) {
            running = null;
            return;
        }
        Screen screen = McCompat.screen(client);
        if (screen != running) {
            stop("the chest closed");
            return;
        }
        if (wait > 0) {
            wait--;
            return;
        }
        AbstractContainerMenu menu = running.getMenu();
        Slot next = taking ? nextTake(client, menu) : nextSlot(client, menu);
        if (next == null) {
            finish(taking ? (inventoryFull(client) ? " (your inventory is full)" : "") : containerFull(menu) ? " (the chest is full)" : "");
            return;
        }
        if (!ActionGate.tryAct(ActionGate.Actor.INVENTORY_SORTER, running)) {
            return;
        }
        tried.add(next.index);
        client.gameMode.handleContainerInput(menu.containerId, next.index, 0, ContainerInput.QUICK_MOVE, client.player);
        moved++;
        InventorySorterConfig cfg = InventorySorterConfig.getInstance();
        int extra = cfg.getRandomExtraTicks();
        wait = Math.max(0, cfg.getTicksBetweenMoves() - 1) + (extra <= 0 ? 0 : ThreadLocalRandom.current().nextInt(extra + 1));
    }

    /** The next player-inventory slot that may be dumped and still has somewhere to go, or null. */
    private static Slot nextSlot(Minecraft client, AbstractContainerMenu menu) {
        Inventory inv = client.player.getInventory();
        boolean hotbar = InventorySorterConfig.getInstance().isDumpHotbar();
        List<Slot> top = new ArrayList<>();
        List<Slot> mine = new ArrayList<>();
        for (Slot s : menu.slots) {
            if (s.container == inv) {
                mine.add(s);
            } else {
                top.add(s);
            }
        }
        for (Slot s : mine) {
            int idx = s.getContainerSlot();
            if (idx < 0 || idx > 35 || idx == InventoryLayout.LOCKED_SLOT || (idx < 9 && !hotbar) || tried.contains(s.index)) {
                continue;
            }
            ItemStack stack = s.getItem();
            if (stack.isEmpty() || InvSortStorage.SKYBLOCK_MENU.equalsIgnoreCase(ItemIdentity.of(stack))) {
                continue;
            }
            if (fits(top, stack)) {
                return s;
            }
        }
        return null;
    }

    /** The next container slot to take from that still has room in the inventory, or null. Storage pages skip their navigation row. */
    private static Slot nextTake(Minecraft client, AbstractContainerMenu menu) {
        Inventory inv = client.player.getInventory();
        int from = StoragePages.storageKeyForTitle(running.getTitle().getString().trim()) != null ? 9 : 0;
        List<Slot> mine = new ArrayList<>();
        for (Slot s : menu.slots) {
            if (s.container == inv && s.getContainerSlot() <= 35 && s.getContainerSlot() != InventoryLayout.LOCKED_SLOT) {
                mine.add(s);
            }
        }
        for (Slot s : menu.slots) {
            if (s.container != inv && s.index >= from && !tried.contains(s.index) && !s.getItem().isEmpty() && fits(mine, s.getItem())) {
                return s;
            }
        }
        return null;
    }

    private static boolean inventoryFull(Minecraft client) {
        Inventory inv = client.player.getInventory();
        for (int i = 0; i < 36; i++) {
            if (i != InventoryLayout.LOCKED_SLOT && inv.getItem(i).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    private static boolean fits(List<Slot> top, ItemStack stack) {
        for (Slot t : top) {
            ItemStack in = t.getItem();
            if (in.isEmpty() && t.mayPlace(stack)) {
                return true;
            }
            if (!in.isEmpty() && ItemStack.isSameItemSameComponents(in, stack) && in.getCount() < Math.min(in.getMaxStackSize(), t.getMaxStackSize())) {
                return true;
            }
        }
        return false;
    }

    private static boolean containerFull(AbstractContainerMenu menu) {
        Inventory inv = Minecraft.getInstance().player.getInventory();
        for (Slot t : menu.slots) {
            if (t.container != inv && t.getItem().isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
