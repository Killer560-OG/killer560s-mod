package com.killer560.hub.chocolatefactory;

import com.killer560.hub.util.SlotHighlights;
import com.killer560.hub.util.SlotStyles;
import com.killer560.hub.cheatutils.CheatUtils;
import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.killer560.hub.compat.McCompat;

/**
 * Chocolate Factory helper - the LEGIT one. It never clicks anything;
 * while the Chocolate Factory menu is open it:
 * <ul>
 * <li>outlines the best-value upgrade green (cheapest chocolate per extra chocolate-per-second, the same valuation the
 * cheat auto buys by) once you can afford it, and keeps that outline on an upgrade you have picked up until the pick-up
 * ends (see updateHeldBest below);</li>
 * <li>outlines stray rabbits gold, and plays a ping with a chat line the moment one appears;</li>
 * <li>outlines the Time Tower aqua while it has a charge and is not running, with one reminder line in the log per menu open.</li>
 * </ul>
 * The stats panel and everything else drawn there is {@link CfOverlay}.
 * The reading is {@link ChocolateFactoryMenu}, shared with the cheat auto.
 */
public final class ChocolateFactoryHelper {

    static final Logger LOGGER = ModLog.get("killer560smod-chocolatefactory");
    private static final String CHAT = "Chocolate Factory";
    private static final int GREEN = 0xFF55FF55;
    private static final int GOLD = 0xFFFFAA00;
    private static final int AQUA = 0xFF55FFFF;

    private static ChocolateFactoryMenu.State state;
    private static int stateContainer = -1;
    /** The 54 stack objects the last read came from; see tick. */
    private static final ItemStack[] lastRefs = new ItemStack[54];
    private static boolean refsValid;
    private static final Set<Integer> strayAlerted = new HashSet<>();
    private static boolean towerReminded;
    /** Ticks left of a golden stray's repeated ping. */
    private static int repeats;
    /** The best upgrade as the reader had it on the last tick, so a pick-up has a slot to hold. */
    private static ChocolateFactoryMenu.Upgrade lastBest;
    /** The upgrade the cursor picked up, held as the best until the pick-up ends; null when nothing is held. */
    private static ChocolateFactoryMenu.Upgrade heldBest;
    private static int heldTicks;
    /** A held upgrade that stops reading (its item is blank while carried) is released after this many ticks. */
    private static final int HOLD_TICKS = 200;
    /** Testkit read-outs: alerts and reminders given since launch. */
    private static int strayAlerts;
    private static int towerReminders;

    private ChocolateFactoryHelper() {
    }

    public static void register() {
        ChocolateFactoryConfig.getInstance();
        CfOverlay.register();
        CfAlerts.register();
        ClientTickEvents.END_CLIENT_TICK.register(com.killer560.hub.util.FeatureGuard.end("ChocolateFactoryHelper.tick", ChocolateFactoryHelper::tick));
        ScreenEvents.AFTER_INIT.register(ChocolateFactoryHelper::onScreenInit);
        // Hoppity's Hunt egg timers and duplicate values (legit), and the cheat-only Egg ESP it registers itself.
        com.killer560.hub.chocolatefactory.egg.HoppityEggs.register();
    }

    /** The menu as last read (null when no factory is open) - the testkit reads it. */
    public static ChocolateFactoryMenu.State state() {
        return state;
    }

    public static int strayAlerts() {
        return strayAlerts;
    }

    public static int towerReminders() {
        return towerReminders;
    }

    /** Writes every occupied slot of a freshly opened factory to the log (slot, item name, lore), once per open. */
    private static void dumpMenu(List<ItemStack> top) {
        LOGGER.info("[ChocolateFactory] menu opened, dumping {} slots", top.size());
        for (int i = 0; i < top.size(); i++) {
            ItemStack stack = top.get(i);
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            LOGGER.info("[ChocolateFactory] slot {}: {} :: {}", i, CheatUtils.plainName(stack),
                    String.join(" | ", CheatUtils.lore(stack)));
        }
    }

    private static void tick(Minecraft client) {
        try {
            ChocolateFactoryConfig cfg = ChocolateFactoryConfig.getInstance();
            if (!cfg.active() || !(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)
                    || !ChocolateFactoryMenu.isFactoryTitle(com.killer560.hub.util.ScreenTitles.text(screen))) {
                state = null;
                stateContainer = -1;
                refsValid = false;
                strayAlerted.clear();
                towerReminded = false;
                lastBest = null;
                heldBest = null;
                return;
            }
            AbstractContainerMenu menu = screen.getMenu();
            if (menu.slots.size() < 54 || menu.getSlot(ChocolateFactoryMenu.INFO_SLOT).getItem().isEmpty()) {
                return;
            }
            // The server replaces a slot's stack object whenever it changes it, so when all 54 are the same objects as the
            // last read the reading would come out identical: reuse it instead of parsing ~250 names and lore lines a tick.
            boolean unchanged = refsValid && menu.containerId == stateContainer && state != null;
            for (int i = 0; i < 54; i++) {
                ItemStack s = menu.getSlot(i).getItem();
                if (lastRefs[i] != s) {
                    unchanged = false;
                    lastRefs[i] = s;
                }
            }
            if (!unchanged) {
                List<ItemStack> top = new ArrayList<>(54);
                for (int i = 0; i < 54; i++) {
                    top.add(lastRefs[i]);
                }
                if (menu.containerId != stateContainer) {
                    stateContainer = menu.containerId;
                    strayAlerted.clear();
                    towerReminded = false;
                    lastBest = null;
                    heldBest = null;
                    dumpMenu(top);
                }
                state = ChocolateFactoryMenu.read(top);
                refsValid = true;
                CfOverlay.read(top, state);
            }
            updateHeldBest(menu, state);
            if (cfg.isStrayAlert()) {
                for (int slot : state.strays()) {
                    boolean golden = ChocolateFactoryMenu.name(java.util.List.of(menu.getSlot(slot).getItem()), 0)
                            .contains("Golden Rabbit");
                    if (cfg.is(ChocolateFactoryConfig.Opt.STRAY_GOLDEN_ONLY) && !golden) {
                        continue;
                    }
                    if (strayAlerted.add(slot)) {
                        if (golden && cfg.is(ChocolateFactoryConfig.Opt.STRAY_REPEAT)) {
                            repeats = 20;
                        }
                        strayAlerts++;
                        com.killer560.hub.util.Alerts.playSound(com.killer560.hub.util.SoundChoice.PLING.sound(), 1.0f, 1.6f);
                        ModChat.send(CHAT, ModChat.good("A stray rabbit appeared"), ModChat.dim(" - click it!"));
                    }
                }
                strayAlerted.retainAll(state.strays());
                if (repeats > 0 && !state.strays().isEmpty() && --repeats % 2 == 0) {
                    com.killer560.hub.util.Alerts.playSound(com.killer560.hub.util.SoundChoice.PLING.sound(), 1.0f, 1.6f);
                }
            }
            if (cfg.isTimeTowerReminder() && state.timeTowerReady() && !towerReminded) {
                towerReminded = true;
                towerReminders++;
                ModChat.log(CHAT, ModChat.text("Your Time Tower has "), ModChat.value(String.valueOf(state.timeTowerCharges())),
                        ModChat.text(" charge" + (state.timeTowerCharges() == 1 ? "" : "s") + " and is not running."));
            }
        } catch (RuntimeException e) {
            LOGGER.error("[ChocolateFactory] helper tick failed", e);
        }
    }

    /**
     * Keeps the best outline on the upgrade the cursor picked up. Picking an upgrade up empties its slot in the container,
     * so the reader's next read re-picks the best from what is left and the outline would jump. The hold starts on the
     * first tick the cursor holds an item while the last read had a best, and ends when the slot reads again with a
     * different cost or while the cursor is empty, after {@link #HOLD_TICKS} blank ticks, or when the menu changes or
     * closes. Read with {@link AbstractContainerMenu#getCarried()}, so no mouse hook is needed.
     */
    private static void updateHeldBest(AbstractContainerMenu menu, ChocolateFactoryMenu.State st) {
        boolean holding = !menu.getCarried().isEmpty();
        if (heldBest == null && holding && lastBest != null) {
            heldBest = lastBest;
            heldTicks = 0;
        }
        if (heldBest != null) {
            ChocolateFactoryMenu.Upgrade now = null;
            for (ChocolateFactoryMenu.Upgrade u : st.upgrades()) {
                if (u.slot() == heldBest.slot()) {
                    now = u;
                    break;
                }
            }
            heldTicks++;
            boolean release;
            if (now == null) {
                release = !holding || heldTicks > HOLD_TICKS;
            } else {
                release = !holding || now.cost() != heldBest.cost();
            }
            if (release) {
                heldBest = null;
            }
        }
        lastBest = CfOverlay.best(st, true);
    }

    /** The upgrade the best outline and the info line show: the held one while a pick-up holds it, else the reader's best. */
    private static ChocolateFactoryMenu.Upgrade shownBest(ChocolateFactoryMenu.State st) {
        return heldBest != null ? heldBest : CfOverlay.best(st, true);
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> container)
                || !ChocolateFactoryMenu.isFactoryTitle(com.killer560.hub.util.ScreenTitles.text(container))) {
            return;
        }
        ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, partialTick) -> {
            try {
                render(client, container, graphics);
            } catch (RuntimeException e) {
                LOGGER.error("[ChocolateFactory] render failed", e);
            }
        });
    }

    private static void render(Minecraft client, AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics) {
        ChocolateFactoryConfig cfg = ChocolateFactoryConfig.getInstance();
        ChocolateFactoryMenu.State st = state;
        if (!cfg.active() || st == null || screen.getMenu().containerId != stateContainer
                || !ChocolateFactoryMenu.isFactoryTitle(com.killer560.hub.util.ScreenTitles.text(screen))) {
            return;
        }
        AbstractContainerScreenAccessor acc = (AbstractContainerScreenAccessor) screen;
        int left = acc.killer560smod$getLeftPos();
        int top = acc.killer560smod$getTopPos();
        AbstractContainerMenu menu = screen.getMenu();
        graphics.nextStratum();
        if (cfg.isHighlightBestUpgrade()) {
            // Only the single best upgrade is outlined, and only once you can afford it.
            ChocolateFactoryMenu.Upgrade shown = shownBest(st);
            if (shown != null && st.chocolate() >= shown.cost()) {
                outline(graphics, menu, shown.slot(), left, top, GREEN, SlotHighlights.Layer.CHOCOLATE_BEST);
            }
        }
        if (cfg.isHighlightStrays()) {
            for (int slot : st.strays()) {
                outline(graphics, menu, slot, left, top, GOLD, SlotHighlights.Layer.CHOCOLATE_STRAY);
            }
        }
        if (cfg.isTimeTowerReminder() && st.timeTowerReady()) {
            outline(graphics, menu, st.timeTowerSlot(), left, top, AQUA, SlotHighlights.Layer.CHOCOLATE_TIME_TOWER);
        }
    }

    private static void outline(GuiGraphicsExtractor graphics, AbstractContainerMenu menu, int index, int left, int top,
                                int color, SlotHighlights.Layer layer) {
        if (index < 0 || index >= menu.slots.size() || !SlotHighlights.claim(layer, index)) {
            return;
        }
        Slot slot = menu.getSlot(index);
        int x0 = left + slot.x;
        int y0 = top + slot.y;
        if (SlotStyles.outlines(layer)) {
            graphics.outline(x0 - 1, y0 - 1, 18, 18, color);
            graphics.outline(x0, y0, 16, 16, color);
        }
        if (SlotStyles.fills(layer)) {
            SlotStyles.wash(graphics, x0, y0, color);
        }
    }
}
