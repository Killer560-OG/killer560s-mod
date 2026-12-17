package com.killer560.hub.auction;

import com.killer560.hub.util.mixin.AbstractContainerScreenAccessor;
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
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;

/**
 * On the "Create BIN Auction" menu: shows the lowest BIN for the item, a button copying lowest-minus-one-coin, and an
 * estimated value (the lowest BIN of similar CURRENT listings). Similarity: 100% needs the same {@code
 * ExtraAttributes.id}; -20% reforge differs, -15% dungeon stars differ, -10% enchant count differs (unverified
 * heuristic). Never clicks Hypixel's menu; draws its own panel beside it.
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

    private static void copyLowestMinusOne(AbstractContainerScreen<?> screen) {
        ItemStack listed = findListedItem(screen);
        if (listed == null || listed.isEmpty()) {
            return;
        }
        Match best = bestMatch(listed);
        if (best == null) {
            ModChat.send("Listing Helper", ModChat.bad("No similar current listings found yet - try Refresh in the Auction House tab."));
            return;
        }
        long suggested = Math.max(1, best.listing().startingBid() - 1);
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

    private record Match(AuctionListing listing, int similarityPercent) {
    }

    /** The last answer of {@link #bestMatch}: render asks every frame, and the answer only changes with the listed stack
     *  or a finished scan (a new listings list), so a frame does not re-walk ~43,000 listings and copy their tags. */
    private static ItemStack matchedFor;
    private static List<AuctionListing> matchedSource;
    private static Match matchedBest;

    private static Match bestMatch(ItemStack listed) {
        List<AuctionListing> source = AuctionHouseApi.getListings();
        if (listed == matchedFor && source == matchedSource) {
            return matchedBest;
        }
        Match best = computeBestMatch(listed, source);
        matchedFor = listed;
        matchedSource = source;
        matchedBest = best;
        return best;
    }

    private static Match computeBestMatch(ItemStack listed, List<AuctionListing> source) {
        String id = LegacyItems.skyblockId(listed);
        if (id.isEmpty()) {
            return null;
        }
        CustomData data = listed.get(DataComponents.CUSTOM_DATA);
        CompoundTag extra = data == null ? new CompoundTag() : data.copyTag();
        String reforge = extra.getStringOr("modifier", "");
        int stars = extra.getIntOr("dungeon_item_level", 0);
        int enchantCount = extra.getCompoundOrEmpty("enchantments").size();

        List<Match> candidates = new ArrayList<>();
        for (AuctionListing l : source) {
            if (!id.equals(l.skyblockId())) {
                continue;
            }
            // Bid auctions are scanned too: a starting_bid is not a buy-it-now price, so never count one here.
            if (!l.bin()) {
                continue;
            }
            int score = 100;
            // "No reforge" on both sides is a match (both empty); only an actual difference costs points.
            String otherReforge = extraAttribute(l.icon(), "modifier");
            if (!reforge.equals(otherReforge)) {
                score -= 20;
            }
            int otherStars = extraAttributeInt(l.icon(), "dungeon_item_level");
            if (stars != otherStars) {
                score -= 15;
            }
            int otherEnchants = extraAttributeCompoundSize(l.icon(), "enchantments");
            if (enchantCount != otherEnchants) {
                score -= 10;
            }
            candidates.add(new Match(l, Math.max(0, score)));
        }
        return candidates.stream()
                .min(Comparator.comparingLong((Match m) -> m.listing().startingBid()))
                .orElse(null);
    }

    private static CompoundTag extraAttributes(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new CompoundTag();
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? new CompoundTag() : data.copyTag();
    }

    private static String extraAttribute(ItemStack stack, String key) {
        return extraAttributes(stack).getStringOr(key, "");
    }

    private static int extraAttributeInt(ItemStack stack, String key) {
        return extraAttributes(stack).getIntOr(key, 0);
    }

    private static int extraAttributeCompoundSize(ItemStack stack, String key) {
        return extraAttributes(stack).getCompoundOrEmpty(key).size();
    }

    private static void render(AbstractContainerScreen<?> screen, GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        copyButtonRect = null;
        if (!active() || McCompat.screen(Minecraft.getInstance()) != screen) {
            return;
        }
        String title = ChatFormatting.stripFormatting(screen.getTitle().getString()).trim();
        if (!SCREEN_TITLE.equalsIgnoreCase(title)) {
            return;
        }
        ItemStack listed = findListedItem(screen);
        if (listed == null || listed.isEmpty()) {
            return;
        }
        Match best = bestMatch(listed);

        Font font = Minecraft.getInstance().font;
        List<String> lines = new ArrayList<>();
        lines.add("Listing Helper");
        if (best == null) {
            lines.add("No similar listings scanned yet.");
        } else {
            lines.add("Lowest similar BIN: " + com.killer560.hub.croesus.DungeonChestValuer.formatCoins(best.listing().startingBid()) + " (" + best.similarityPercent() + "% match)");
            lines.add("Estimated value: " + com.killer560.hub.croesus.DungeonChestValuer.formatCoins(best.listing().startingBid()) + " coins");
            lines.add("(lowest current BIN of similar listings - real craft-cost data isn't available)");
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
