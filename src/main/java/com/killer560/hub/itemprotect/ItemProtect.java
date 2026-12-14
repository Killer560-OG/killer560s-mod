package com.killer560.hub.itemprotect;

import com.killer560.hub.util.ModChat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.List;
import java.util.Locale;

/**
 * The "can this item move?" decisions behind Item Protection, kept out of {@link ItemProtectFeature} and the two mixins so
 * the mixins stay thin delegates. A protected ITEM is stopped by any action that would lose it; with Lock In Place on it
 * can't be clicked at all.
 * <p>
 * <b>Only client-initiated actions are blocked</b>: {@code AbstractContainerScreen#slotClicked} (the funnel for every click,
 * shift-click, number-key swap, Q-throw and quick-craft drag) and {@code LocalPlayer#drop(boolean)} (only called for the
 * real drop key). No incoming packet is touched, so the client never disagrees with the server.
 * <p>
 * <b>Every block is visible</b>: {@link #announceBlock} sends a themed chat line and (unless sound is off) a low bass note.
 */
public final class ItemProtect {

    /** Repeat-suppression for the chat line: a quick-craft drag calls {@code slotClicked} once per slot. */
    private static final long MESSAGE_COOLDOWN_MS = 400L;
    private static String lastMessage = "";
    private static long lastMessageAt = 0L;

    /** True while the carried stack was picked up from a hotbar slot (for Block Every Drop). */
    private static boolean carriedFromHotbar;

    private ItemProtect() {
    }

    /** Hypixel Skyblock {@code ExtraAttributes.uuid} (per-item, survives renaming/reforging), or null. */
    public static String itemUuid(ItemStack stack) {
        CompoundTag tag = extraAttributes(stack);
        return tag == null ? null : tag.getStringOr("uuid", null);
    }

    /** Hypixel Skyblock {@code ExtraAttributes.id} - same technique {@code CheatUtils.skyblockId} uses. */
    public static String skyblockId(ItemStack stack) {
        CompoundTag tag = extraAttributes(stack);
        return tag == null ? null : tag.getStringOr("id", null);
    }

    private static CompoundTag extraAttributes(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        // Read only: asked for every slot of an open menu every frame, where copyTag deep-copied the item's ExtraAttributes.
        return com.killer560.hub.util.ItemNbt.view(stack);
    }

    /** The key this item is remembered by in the protected list: its UUID, or (with the fallback setting on) its Skyblock
     *  item id. Null when it has neither: an item that can't be identified is never protected. */
    public static String protectKeyFor(ItemStack stack, ItemProtectConfig cfg) {
        String uuid = itemUuid(stack);
        if (uuid != null && !uuid.isBlank()) {
            return uuid;
        }
        if (cfg.isUseItemIdFallback()) {
            String id = skyblockId(stack);
            if (id != null && !id.isBlank()) {
                return id;
            }
        }
        return null;
    }

    /** Dungeon-starred item test: NBT first ({@code upgrade_level} / {@code dungeon_item_level}), then the visible star
     *  characters as a fallback for stacks whose extra attributes the client never received. */
    public static boolean isStarred(ItemStack stack) {
        CompoundTag tag = extraAttributes(stack);
        if (tag != null && (tag.getInt("upgrade_level").isPresent() || tag.getInt("dungeon_item_level").isPresent())) {
            return true;
        }
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        String name = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        // '✪' is the normal dungeon star; '➊'-'➎' are the master-star pips (see RevertMasterStarsFeature).
        return name != null && (name.indexOf('✪') >= 0
                || name.indexOf('➊') >= 0 || name.indexOf('➋') >= 0 || name.indexOf('➌') >= 0
                || name.indexOf('➍') >= 0 || name.indexOf('➎') >= 0);
    }

    /** Whether this exact stack is on the protected list (by UUID/id or by a typed name fragment), or is a
     *  starred item while Auto-Protect Starred is on. */
    public static boolean isProtectedItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ItemProtectConfig cfg = ItemProtectConfig.getInstance();
        if (cfg.isProtectItemEnabled()) {
            String uuid = itemUuid(stack);
            if (uuid != null && cfg.hasProtectedKey(uuid)) {
                return true;
            }
            if (cfg.isUseItemIdFallback()) {
                String id = skyblockId(stack);
                if (id != null && cfg.hasProtectedKey(id)) {
                    return true;
                }
            }
            if (cfg.hasProtectedNames()
                    && cfg.nameMatchesProtected(ChatFormatting.stripFormatting(stack.getHoverName().getString()))) {
                return true;
            }
        }
        return cfg.isProtectStarredEnabled() && isStarred(stack);
    }

    /**
     * Protected by name on the list (UUID, item id with the fallback on, or a typed name fragment) and NOT merely because
     * it is dungeon-starred: this earns the star marker and what Lock In Place holds still.
     */
    public static boolean isExplicitlyProtected(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        ItemProtectConfig cfg = ItemProtectConfig.getInstance();
        if (!cfg.isProtectItemEnabled()) {
            return false;
        }
        String uuid = itemUuid(stack);
        if (uuid != null && cfg.hasProtectedKey(uuid)) {
            return true;
        }
        if (cfg.isUseItemIdFallback()) {
            String id = skyblockId(stack);
            if (id != null && cfg.hasProtectedKey(id)) {
                return true;
            }
        }
        // Asked for every slot of an open menu every frame: with no typed name on the list the answer is already no, so the
        // item's name is not built and stripped.
        if (!cfg.hasProtectedNames()) {
            return false;
        }
        return cfg.nameMatchesProtected(ChatFormatting.stripFormatting(stack.getHoverName().getString()));
    }

    /** Short reason used in the chat line, or null when the stack isn't protected at all. */
    private static String protectReason(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        ItemProtectConfig cfg = ItemProtectConfig.getInstance();
        if (cfg.isProtectItemEnabled()) {
            String uuid = itemUuid(stack);
            if (uuid != null && cfg.hasProtectedKey(uuid)) {
                return "Protected Item";
            }
            if (cfg.isUseItemIdFallback()) {
                String id = skyblockId(stack);
                if (id != null && cfg.hasProtectedKey(id)) {
                    return "Protected Item";
                }
            }
            if (cfg.hasProtectedNames()
                    && cfg.nameMatchesProtected(ChatFormatting.stripFormatting(stack.getHoverName().getString()))) {
                return "Protected Name";
            }
        }
        return cfg.isProtectStarredEnabled() && isStarred(stack) ? "Starred Item" : null;
    }

    public static Inventory playerInventory() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? null : player.getInventory();
    }

    /** True only for a slot backed by the real player {@code Inventory}. */
    public static boolean isPlayerInventorySlot(Slot slot) {
        Inventory inv = playerInventory();
        return slot != null && inv != null && slot.container == inv;
    }

    /** Screens where clicking one of your own items hands it away: Salvage, Trade, Sell, the anvil and auction creation. */
    public enum LossScreen {
        SALVAGE("salvaging"),
        TRADE("trading"),
        SELL("selling"),
        ANVIL("using in the anvil"),
        AUCTION("auctioning");

        public final String action;

        LossScreen(String action) {
            this.action = action;
        }
    }

    public static LossScreen lossScreenOf(AbstractContainerScreen<?> screen) {
        if (screen == null) {
            return null;
        }
        String title;
        try {
            title = ChatFormatting.stripFormatting(screen.getTitle().getString());
        } catch (Exception e) {
            return null;
        }
        if (title == null) {
            return null;
        }
        String lower = title.toLowerCase(Locale.ROOT);
        if (lower.contains("salvage")) {
            return LossScreen.SALVAGE;
        }
        if (lower.equals("anvil")) {
            return LossScreen.ANVIL;
        }
        if (lower.contains("auction") && (lower.contains("create") || lower.contains("bin"))) {
            return LossScreen.AUCTION;
        }
        // Hypixel's trade window is titled "You            <partner>".
        if (title.startsWith("You") && title.trim().matches("You\\s+\\w+")) {
            return LossScreen.TRADE;
        }
        // The sell-menu test: the hopper in the middle of the shop's bottom row says what the menu does. Shops are
        // 6 rows (slot 49) or 4 (slot 31, "Builder").
        try {
            List<ItemStack> items = screen.getMenu().getItems();
            int top = items.size() - 36;
            if (top >= 9 && top % 9 == 0) {
                ItemLore lore = items.get(top - 5).get(DataComponents.LORE);
                if (lore != null && !lore.lines().isEmpty()) {
                    String first = ChatFormatting.stripFormatting(lore.lines().get(0).getString());
                    String last = ChatFormatting.stripFormatting(
                            lore.lines().get(lore.lines().size() - 1).getString());
                    if ((first != null && first.startsWith("Click items in your inventory to sell"))
                            || (last != null && last.startsWith("Click to buyback"))) {
                        return LossScreen.SELL;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * Single decision for every container interaction. Returns true to cancel the click before any packet is
     * built.
     *
     * @param slot   the hovered slot, or null for an outside/drop-the-cursor-stack click
     * @param slotId vanilla's slot id ({@code -999} = outside the window)
     * @param button for {@link ContainerInput#SWAP} this is the destination hotbar index (0-8)
     */
    public static boolean shouldBlockSlotClick(AbstractContainerScreen<?> screen, Slot slot, int slotId,
                                               int button, ContainerInput type) {
        if (decideSlotClick(screen, slot, slotId, button, type)) {
            return true;
        }
        if (type == ContainerInput.PICKUP && slot != null && slotId >= 0 && slot.hasItem()) {
            carriedFromHotbar = isHotbarSlot(slot);
        }
        return false;
    }

    private static boolean decideSlotClick(AbstractContainerScreen<?> screen, Slot slot, int slotId,
                                           int button, ContainerInput type) {
        ItemProtectConfig cfg = ItemProtectConfig.getInstance();
        if (!cfg.isEnabled()) {
            return false;
        }
        Inventory inv = playerInventory();
        if (inv == null) {
            return false;
        }
        LossScreen loss = lossScreenOf(screen);
        boolean losesItem = type == ContainerInput.THROW || loss != null;
        String action = type == ContainerInput.THROW ? "dropping" : (loss != null ? loss.action : "moving");

        // Clicking outside the window while holding a stack drops it - the carried stack is the one at risk.
        if (slot == null || slotId < 0) {
            ItemStack carried = carriedStack();
            String reason = protectReason(carried);
            if (reason == null && carriedFromHotbar && !carried.isEmpty() && hotbarDropReason(cfg, carried) != null) {
                reason = "Hotbar Drop Block";
            }
            if (reason != null) {
                announceBlock("dropping", carried, reason);
                return true;
            }
            return false;
        }

        // Lock In Place (what Slot Lock did, per item): a protected item can't be clicked at all, whatever the click.
        if (cfg.isProtectItemEnabled() && cfg.isLockInPlace()) {
            if (isExplicitlyProtected(slot.getItem())) {
                announceBlock(action, slot.getItem(), "Locked In Place");
                return true;
            }
            // A number-key SWAP also moves whatever is in the destination hotbar slot, and the offhand key (button
            // 40) whatever is in the offhand.
            if (type == ContainerInput.SWAP && isSwapDestination(button) && isExplicitlyProtected(inv.getItem(button))) {
                announceBlock(action, inv.getItem(button), "Locked In Place");
                return true;
            }
        }

        if (!losesItem) {
            // Rearranging your own inventory is never blocked by Protect Item / Starred unless Lock In Place is on.
            return false;
        }

        if (loss == LossScreen.ANVIL && type != ContainerInput.THROW) {
            Boolean anvil = anvilDecision(screen, slot, slotId, button, type, inv);
            if (anvil != null) {
                return anvil;
            }
        }

        String reason = type != ContainerInput.THROW && starredAllowed(loss, slot.getItem())
                ? null : protectReason(slot.getItem());
        if (reason == null && type == ContainerInput.THROW && isHotbarSlot(slot) && slot.hasItem()) {
            reason = hotbarDropReason(cfg, slot.getItem());
        }
        if (reason != null) {
            announceBlock(action, slot.getItem(), reason);
            return true;
        }
        if (type == ContainerInput.SWAP && button >= 0 && button < 9) {
            ItemStack dest = inv.getItem(button);
            String destReason = starredAllowed(loss, dest) ? null : protectReason(dest);
            if (destReason != null) {
                announceBlock(action, dest, destReason);
                return true;
            }
        }
        return false;
    }

    /** Hypixel's anvil: the Item to Upgrade slot (29) is not lost there, the Item to Sacrifice slot (33) is consumed. */
    private static final int ANVIL_UPGRADE = 29, ANVIL_SACRIFICE = 33;

    /**
     * The anvil rule. Returns the verdict (true = block) or null to fall through to the general rule. Only what lands in the
     * sacrifice slot is guarded: a click on that slot with a protected carried stack or swapped hotbar item, and a
     * shift-click that would land there (Hypixel fills the upgrade slot first). Everything else is allowed.
     */
    private static Boolean anvilDecision(AbstractContainerScreen<?> screen, Slot slot, int slotId, int button,
                                         ContainerInput type, Inventory inv) {
        if (slotId == ANVIL_SACRIFICE) {
            ItemStack in = type == ContainerInput.SWAP ? (isSwapDestination(button) ? inv.getItem(button) : ItemStack.EMPTY)
                    : type == ContainerInput.QUICK_MOVE ? ItemStack.EMPTY : carriedStack();
            return blockAnvil(in);
        }
        if (isPlayerInventorySlot(slot) && type == ContainerInput.QUICK_MOVE) {
            return screen.getMenu().getSlot(ANVIL_UPGRADE).hasItem() ? blockAnvil(slot.getItem()) : Boolean.FALSE;
        }
        return Boolean.FALSE;
    }

    private static Boolean blockAnvil(ItemStack stack) {
        String reason = starredAllowed(LossScreen.ANVIL, stack) ? null : protectReason(stack);
        if (reason == null) {
            return Boolean.FALSE;
        }
        announceBlock(LossScreen.ANVIL.action, stack, reason);
        return Boolean.TRUE;
    }

    /** A SWAP click's button is a hotbar index (0-8) or 40 for the offhand; both are inventory slots to check. */
    private static boolean isSwapDestination(int button) {
        return (button >= 0 && button < 9) || button == 40;
    }

    /**
     * On the anvil a dungeon-starred item may go in: the anvil is for combining. An item protected by hand (Protect Item)
     * still stops at the anvil.
     */
    private static boolean starredAllowed(LossScreen loss, ItemStack stack) {
        return (loss == LossScreen.ANVIL || loss == LossScreen.TRADE) && !stack.isEmpty() && !isExplicitlyProtected(stack)
                && isStarred(stack);
    }

    /**
     * Decision for the real drop key. Returns true to swallow the key press. In a dungeon the key is the class ability and
     * ultimate and always goes out; otherwise a protected item, or any hotbar item with Block Every Drop on, can not be
     * dropped by the key.
     */
    public static boolean shouldBlockHotbarDrop() {
        ItemProtectConfig cfg = ItemProtectConfig.getInstance();
        // In a dungeon Hypixel reads the in-world drop key as the class ability / ultimate and does not drop the item.
        if (!cfg.isEnabled() || com.killer560.hub.secrets.DungeonState.isInDungeon()) {
            return false;
        }
        Inventory inv = playerInventory();
        ItemStack held = inv == null ? null : inv.getSelectedItem();
        if (held == null || held.isEmpty()) {
            return false;
        }
        String reason = hotbarDropReason(cfg, held);
        if (reason == null) {
            return false;
        }
        announceBlock("dropping", held, reason);
        return true;
    }

    /** Why this stack, in the hotbar, may not be dropped, or null: protected, or Block Every Drop. */
    private static String hotbarDropReason(ItemProtectConfig cfg, ItemStack stack) {
        String reason = protectReason(stack);
        return reason == null && cfg.isPreventHotbarDropEnabled() && cfg.isBlockEveryHotbarDrop()
                ? "Hotbar Drop Block" : reason;
    }

    private static boolean isHotbarSlot(Slot slot) {
        return slot.container instanceof Inventory && slot.getContainerSlot() >= 0 && slot.getContainerSlot() < 9;
    }

    private static ItemStack carriedStack() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null || player.containerMenu == null ? ItemStack.EMPTY : player.containerMenu.getCarried();
    }

    public static String displayName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "that item";
        }
        String name = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        return name == null || name.isBlank() ? "that item" : name;
    }

    public static void announceBlock(String action, ItemStack stack, String reason) {
        announceBlock(action, stack, reason, "");
    }

    /** Orange-themed local chat line + a short low note, so a blocked action is never silent. */
    public static void announceBlock(String action, ItemStack stack, String reason, String extra) {
        String name = displayName(stack);
        String dedupe = action + "|" + name + "|" + reason;
        long now = System.currentTimeMillis();
        if (dedupe.equals(lastMessage) && now - lastMessageAt < MESSAGE_COOLDOWN_MS) {
            return;
        }
        lastMessage = dedupe;
        lastMessageAt = now;

        Component[] parts = extra.isEmpty()
                ? new Component[]{
                        ModChat.bad("Blocked "), ModChat.text(action + " "),
                        ModChat.value(name), ModChat.dim("  (" + reason + ")")}
                : new Component[]{
                        ModChat.bad("Blocked "), ModChat.text(action + " "),
                        ModChat.value(name), ModChat.dim("  (" + reason + ")"),
                        ModChat.text(extra)};
        ModChat.send("Item Protect", parts);
        playBlockedSound();
    }

    private static void playBlockedSound() {
        if (!ItemProtectConfig.getInstance().isBlockSound()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASS.value(), 0.5f, 1.0f)));
    }

    /** Local UI confirmation sound for toggling a protection on or off. */
    public static void playToggleSound(boolean on) {
        if (!ItemProtectConfig.getInstance().isBlockSound()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP, on ? 1.4f : 0.7f, 0.6f)));
    }
}
