package com.killer560.hub.pricetooltip;

import com.killer560.hub.enchantcolors.EnchantColorsFeature;
import com.killer560.hub.itembrowser.SkyblockItemEntry;
import com.killer560.hub.itembrowser.SkyblockItemRepository;
import com.killer560.hub.util.ChatItemText;
import com.killer560.hub.util.ChatObserver;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Price Tooltip for an item shown in chat. Hypixel sends it as show_text (name and lore, no item data), so the item id is
 * looked up from the name and only what the text says is known: there is no obtained date and no item quality.
 */
public final class ChatHoverTooltip {

    private static final Pattern PET = Pattern.compile("^\\[Lvl (\\d+)] (.+)$");

    private static Component lastIn;
    private static Component lastOut;
    private static long lastGen;
    private static long lastStamp;
    private static List<SkyblockItemEntry> indexed;
    private static Map<String, String> ids = Map.of();

    private ChatHoverTooltip() {
    }

    /** {@code text} with the price lines under it, or {@code text} itself. */
    public static Component append(Component text) {
        if (text == null || !PriceTooltipConfig.getInstance().isEnabled()) {
            return text;
        }
        PriceData.touch();
        long gen = PriceData.generation();
        long stamp = PriceTooltipConfig.stamp();
        if (text == lastIn && gen == lastGen && stamp == lastStamp) {
            return lastOut;
        }
        Component out = text;
        try {
            out = build(text);
        } catch (Exception ignored) {
            // visual only
        }
        lastIn = text;
        lastOut = out;
        lastGen = gen;
        lastStamp = stamp;
        return out;
    }

    private static Component build(Component text) {
        String[] lines = text.getString().split("\n");
        String rarity = ChatItemText.rarity(lines);
        if (rarity == null) {
            return text;
        }
        String name = ChatObserver.strip(lines[0]).trim();
        int stars = (int) name.chars().filter(c -> c == '✪').count();
        // Master stars are one circled digit after the five.
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c >= '➊' && c <= '➎') {
                stars += c - '➊' + 1;
            }
        }
        String plain = name.replaceAll("[^\\p{L}\\p{N}\\[\\]'\\- .]", "").trim();
        CompoundTag tag = new CompoundTag();
        String shown = plain;
        Matcher pet = PET.matcher(plain);
        if (pet.matches()) {
            tag.putString("id", "PET");
            tag.putString("petInfo", "{\"type\":\"" + pet.group(2).trim().toUpperCase(Locale.ROOT).replace(' ', '_')
                    + "\",\"tier\":\"" + rarity + "\"}");
        } else {
            String id = idOf(plain);
            int space = plain.indexOf(' ');
            if (id == null && space > 0) {
                // The first word is a reforge.
                id = idOf(plain.substring(space + 1));
                if (id != null) {
                    tag.putString("modifier", plain.substring(0, space).toLowerCase(Locale.ROOT));
                }
            }
            if (id == null) {
                return text;
            }
            tag.putString("id", id);
        }
        Map<String, Integer> levels = EnchantColorsFeature.textEnchants(text);
        if (!levels.isEmpty()) {
            CompoundTag enchants = new CompoundTag();
            levels.forEach((k, v) -> enchants.putInt(k.toLowerCase(Locale.ROOT).replace(' ', '_').replace('-', '_'), v));
            tag.put("enchantments", enchants);
        }
        if (stars > 0) {
            tag.putInt("upgrade_level", stars);
        }
        if (lines[lines.length - 1].length() > 0
                && ChatObserver.strip(lines[lines.length - 1]).trim().startsWith("a ")) {
            tag.putInt("rarity_upgrades", 1);
        }
        ItemStack stack = new ItemStack(Items.STICK);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(shown));
        List<Component> mine = PriceTooltipFeature.linesFor(stack, tag);
        if (mine.isEmpty()) {
            return text;
        }
        MutableComponent out = Component.empty().append(text).append("\n");
        boolean estimate = false;
        for (Component line : mine) {
            out.append("\n").append(line);
            estimate |= line.getString().contains("Est. Item Value");
        }
        if (estimate) {
            out.append("\n§8Estimate from the shown text: gems, scrolls and potato books are not counted.");
        }
        return out;
    }

    private static String idOf(String name) {
        List<SkyblockItemEntry> items = SkyblockItemRepository.getItems();
        if (items != indexed) {
            Map<String, String> map = new HashMap<>();
            for (SkyblockItemEntry e : items) {
                map.putIfAbsent(ChatObserver.strip(e.name()).toLowerCase(Locale.ROOT), e.id());
            }
            ids = map;
            indexed = items;
        }
        return ids.get(name.toLowerCase(Locale.ROOT));
    }
}
