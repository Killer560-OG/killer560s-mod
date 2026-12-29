package com.killer560.hub.auction;

import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.ahflip.AhItemKey;
import com.killer560.hub.ahflip.AhMarketIndex;
import com.killer560.hub.auction.ah.AhPages;
import com.killer560.hub.profileviewer.item.LegacyItems;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;

/**
 * On the "Create BIN Auction" menu: shows the lowest BIN of the exact item ({@link AhItemKey}, the AH Price Buttons' key)
 * times the listed count, and a button copying that minus one coin. Never clicks Hypixel's menu; draws its own panel.
 */
public final class ListingHelperFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-listinghelper");

    /** The container title of the Create BIN Auction menu. */
    private static final String SCREEN_TITLE = "Create BIN Auction";

    private static final int PANEL_BG = 0xD0141008;
    private static final int PANEL_BORDER = 0xFF663D1A;
    private static final int BUTTON_BG = 0xFF2A1A0A;
    private static final int BUTTON_BG_HOVER = 0xFF3D2A14;
    private static final int BUTTON_BORDER = 0xFFCC6600;

    private static int[] copyButtonRect = null;
    private static long copiedAtMs = 0;

    private ListingHelperFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register(ListingHelperFeature::onScreenInit);
    }

    private static boolean active() {
        return AuctionConfig.getInstance().isListingHelperEnabled();
    }

    private static void onScreenInit(Minecraft client, Screen screen, int width, int height) {
        if (!(screen instanceof AbstractContainerScreen<?> containerScreen)) {
            return;
        }
        copyButtonRect = null;
        if (active() && AhPages.titleCandidate(plainTitle(screen))) {
            AuctionHouseApi.FEED.used(); // a scan takes half a minute: begin at the first Auction House menu
        }
        com.killer560.hub.gui.BelowTooltip.register(screen, (s, graphics, mouseX, mouseY, partialTick) -> {
            try {
                render(containerScreen, graphics, mouseX, mouseY);
            } catch (Exception e) {
                LOGGER.error("[ListingHelper] Render failed", e);
            }
        });
        ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
            if (!active() || copyButtonRect == null || com.killer560.hub.compat.McInput.button(event) != 0) {
                return true;
            }
            int[] r = copyButtonRect;
            if (event.x() >= r[0] && event.x() < r[0] + r[2] && event.y() >= r[1] && event.y() < r[1] + r[3]) {
                copyLowestMinusOne(containerScreen);
                return false;
            }
            return true;
        });
    }

    private static String plainTitle(Screen screen) {
        String s = ChatFormatting.stripFormatting(screen.getTitle().getString());
        return s == null ? "" : s.trim();
    }

    private static void copyLowestMinusOne(AbstractContainerScreen<?> screen) {
        ItemStack listed = findListedItem(screen);
        if (listed == null || listed.isEmpty()) {
            return;
        }
        Long best = bestMatch(listed);
        if (best == null) {
            ModChat.send("Listing Helper", ModChat.bad("No listing of this exact item scanned yet - try Refresh in the Auction House tab."));
            return;
        }
        long suggested = Math.max(1, best - 1);
        Minecraft.getInstance().keyboardHandler.setClipboard(String.valueOf(suggested));
        copiedAtMs = System.currentTimeMillis();
        ModChat.send("Listing Helper", ModChat.text("Copied "), ModChat.value(String.valueOf(suggested)),
                ModChat.text(" coins to your clipboard."));
    }

    /** The item being listed: the one carrying {@code ExtraAttributes}, unlike the filler/button items, so no fixed slot
     *  number breaks when Hypixel rearranges the menu. Falls back to the first non-empty item in the container half
     *  (not the player's 36 slots). */
    private static ItemStack findListedItem(AbstractContainerScreen<?> screen) {
        List<ItemStack> topSlots = new ArrayList<>();
        int size = Math.max(0, screen.getMenu().slots.size() - 36);
        for (int i = 0; i < size; i++) {
            topSlots.add(screen.getMenu().slots.get(i).getItem());
        }
        ItemStack fallback = null;
        for (ItemStack stack : topSlots) {
            if (stack.isEmpty()) {
                continue;
            }
            if (fallback == null) {
                fallback = stack;
            }
            if (!LegacyItems.skyblockId(stack).isEmpty()) {
                return stack;
            }
        }
        return fallback;
    }

    /** The last key read off the listed stack: render asks every frame, and the key only changes with the stack. */
    private static ItemStack keyedFor;
    private static String keyedAs = "";

    /** The lowest BIN of the exact item (same {@link AhItemKey}) times the listed count, or null when no listing of it is
     *  scanned. Never a cheaper item of the same family (any pet, any book). */
    static Long bestMatch(ItemStack listed) {
        if (listed != keyedFor) {
            keyedFor = listed;
            keyedAs = listed == null ? "" : AhItemKey.of(listed, com.killer560.hub.bazaarflip.BazaarFlipMenus.nameOf(listed));
        }
        if (keyedAs.isEmpty()) {
            return null;
        }
        AhMarketIndex.refreshIfStale();
        long each = AhMarketIndex.lowestBin(keyedAs);
        return each <= 0 ? null : each * Math.max(1, listed.getCount());
    }

    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        copyButtonRect = null;
        if (!active() || McCompat.screen(Minecraft.getInstance()) != screen) {
            return;
        }
        if (!SCREEN_TITLE.equalsIgnoreCase(plainTitle(screen))) {
            return;
        }
        ItemStack listed = findListedItem(screen);
        if (listed == null || listed.isEmpty()) {
            return;
        }
        Long best = bestMatch(listed);

        Font font = Minecraft.getInstance().font;
        List<String> lines = new ArrayList<>();
        lines.add("Listing Helper");
        if (best == null) {
            int done = AuctionHouseApi.getScanProgressPercent();
            lines.add(AhMarketIndex.size() > 0 || done < 0 ? "No listing of this exact item scanned yet."
                    : "Reading the Auction House: " + done + "%");
        } else {
            lines.add("Lowest BIN: " + com.killer560.hub.croesus.DungeonChestValuer.formatCoins(best) + " coins");
            lines.add("(same item, stars, recomb and pet level)");
        }

        int leftPos = ((AbstractContainerScreenAccessor) screen).killer560smod$getLeftPos();
        int topPos = ((AbstractContainerScreenAccessor) screen).killer560smod$getTopPos();
        // leftPos = (width - imageWidth) / 2, so the container's right edge mirrors its left edge (as ChestProfitFeature does).
        int rightEdge = screen.width - leftPos;
        int x = rightEdge + 6;
        int panelW = 0;
        for (String line : lines) {
            panelW = Math.max(panelW, font.width(line));
        }
        int buttonW = 130;
        int buttonH = 16;
        panelW = Math.max(panelW, buttonW) + 8;
        int panelH = lines.size() * 10 + 6 + (best != null ? buttonH + 6 : 0);
        if (x + panelW > screen.width - 2) {
            x = Math.max(2, leftPos - panelW - 6);
        }
        int y = (int) com.killer560.hub.inventorysearch.InventorySearchFeature.keepAbove(screen, x, Math.max(2, topPos), panelW, panelH); // clear of the search bar

        com.killer560.hub.containercover.ContainerCover.coverRect(screen, "auction.listinghelper", x, y, x + panelW, y + panelH);
        graphics.fill(x, y, x + panelW, y + panelH, PANEL_BG);
        graphics.outline(x, y, panelW, panelH, ThemeAccent.dim(PANEL_BORDER));
        int ty = y + 4;
        for (int i = 0; i < lines.size(); i++) {
            graphics.text(font, lines.get(i), x + 4, ty, i == 0 ? ThemeAccent.onDark(ThemeAccent.accent(0xFFCC6600)) : 0xFFE0D8CC, true);
            ty += 10;
        }
        if (best != null) {
            int bx = x + 4;
            int by = ty + 2;
            boolean hover = mouseX >= bx && mouseX < bx + buttonW && mouseY >= by && mouseY < by + buttonH;
            boolean justCopied = System.currentTimeMillis() - copiedAtMs < 1500;
            graphics.fill(bx, by, bx + buttonW, by + buttonH, hover ? ThemeAccent.controlHover(BUTTON_BG_HOVER) : ThemeAccent.control(BUTTON_BG));
            graphics.outline(bx, by, buttonW, buttonH, ThemeAccent.accent(BUTTON_BORDER));
            String label = justCopied ? "Copied!" : "Copy Lowest - 1";
            graphics.text(font, label, bx + (buttonW - font.width(label)) / 2, by + 4, 0xFFFFFFFF, false);
            copyButtonRect = new int[]{bx, by, buttonW, buttonH};
        }
    }
}
