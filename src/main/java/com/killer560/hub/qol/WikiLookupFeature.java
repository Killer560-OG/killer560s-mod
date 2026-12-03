package com.killer560.hub.qol;

import com.killer560.hub.compat.McInput;
import com.killer560.hub.pricetooltip.ItemKeys;
import com.killer560.hub.slotbinds.mixin.AbstractContainerScreenAccessor;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ExternalOpen;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Wiki Lookup: with any menu or your inventory open, the Wiki Lookup key over an item opens the wiki's page for it in your
 * browser - the independent wiki (hypixelskyblock.minecraft.wiki) by default, or the official one. The page is found by
 * the wiki's own search, which jumps straight to a page whose title matches: the item's shown name without its reforge,
 * stars or pet level, an enchanted book's enchantment, a pet's name with "Pet". The key does nothing over an empty slot
 * or an item with no Skyblock id, and is then passed on as usual. The page opens through {@link ExternalOpen}.
 */
public final class WikiLookupFeature {

    private static final String FEATURE = "Wiki Lookup";
    private static final Pattern PET_LEVEL = Pattern.compile("^\\[Lvl \\d{1,3}\\] ");
    private static final Pattern NOT_NAME = Pattern.compile("[^A-Za-z0-9 '&.\\-]");

    private static volatile String lastUrl;
    private static volatile int opened;

    private WikiLookupFeature() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof AbstractContainerScreen<?>) {
                ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> !handle(s, McInput.key(event)));
                ScreenMouseEvents.allowMouseClick(screen).register((s, event) ->
                        !handle(s, KeyUtil.codeForMouseButton(McInput.button(event))));
            }
        });
    }

    /** @return true when the key opened a page and must not reach the screen. */
    static boolean handle(Screen screen, int key) {
        WikiLookupConfig cfg = WikiLookupConfig.getInstance();
        if (key == KeyUtil.NONE || key != cfg.getKeyCode() || !cfg.isEnabled()
                || !(screen instanceof AbstractContainerScreen<?> container)) {
            return false;
        }
        Slot hovered = ((AbstractContainerScreenAccessor) container).killer560smod$getHoveredSlot();
        return hovered != null && open(hovered.getItem(), cfg);
    }

    /** Opens the page for {@code stack}; false when it has no Skyblock id. Package-private for a harness. */
    static boolean open(ItemStack stack, WikiLookupConfig cfg) {
        String term = searchTerm(stack);
        if (term == null || term.isBlank()) {
            return false;
        }
        String q = URLEncoder.encode(term, StandardCharsets.UTF_8);
        String url = cfg.getWiki() == WikiLookupConfig.Wiki.OFFICIAL
                ? "https://wiki.hypixel.net/index.php?search=" + q
                : "https://hypixelskyblock.minecraft.wiki/w/Special:Search?search=" + q;
        lastUrl = url;
        opened++;
        if (cfg.isChatLine()) {
            ModChat.send(FEATURE, ModChat.text("Opening the "), ModChat.value(cfg.getWiki().label),
                    ModChat.text(" wiki for "), ModChat.value(term), ModChat.text("."));
        }
        ExternalOpen.uri(url);
        return true;
    }

    /** What to search the wiki for, or null for an item with no Skyblock id. */
    static String searchTerm(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        CompoundTag tag = ItemNbt.view(stack);
        String id = ItemKeys.id(tag);
        if (id == null) {
            return null;
        }
        if (id.equals("ENCHANTED_BOOK")) {
            CompoundTag ench = tag.getCompoundOrEmpty("enchantments");
            if (ench.size() == 1) {
                return words(ench.keySet().iterator().next());
            }
        }
        String name = ChatObserver.stripCodes(stack.getHoverName().getString());
        boolean pet = id.equals("PET") || PET_LEVEL.matcher(name).find();
        name = PET_LEVEL.matcher(name).replaceFirst("");
        name = NOT_NAME.matcher(name).replaceAll(" ").replaceAll(" {2,}", " ").trim();
        String modifier = tag.getStringOr("modifier", "");
        if (!modifier.isEmpty()) {
            String m = modifier.replace('_', ' ');
            if (name.toLowerCase(Locale.ROOT).startsWith(m.toLowerCase(Locale.ROOT) + " ")) {
                name = name.substring(m.length() + 1).trim();
            }
        }
        if (name.isEmpty()) {
            name = words(id);
        }
        return pet && !name.endsWith(" Pet") ? name + " Pet" : name;
    }

    /** "ultimate_wise" or "ASPECT_OF_THE_END" -> "Ultimate Wise" / "Aspect Of The End". */
    static String words(String key) {
        StringBuilder sb = new StringBuilder();
        for (String w : key.toLowerCase(Locale.ROOT).split("_")) {
            if (w.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    /** Testkit: the last page opened (the open hook may have suppressed it), or null. */
    public static String lastUrl() {
        return lastUrl;
    }

    public static int opened() {
        return opened;
    }
}
