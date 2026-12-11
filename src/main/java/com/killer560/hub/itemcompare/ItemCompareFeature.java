package com.killer560.hub.itemcompare;

import com.killer560.hub.gui.ThemeAccent;
import com.killer560.hub.reforge.ReforgeMenu;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Item Compare: hovering SkyBlock armor or a weapon adds a section with each stat's difference from the piece worn in the same
 * slot (armor) or the item in the main hand (weapons). The stats are the "Name: +N" lines of the lore (the first number, the
 * item's total; "(+N)" bonuses are inside it). Draw-only. The text is cached per hovered stack and rebuilt only when the stack,
 * the compared item or its lore object changes, so a frame costs two map reads. Accessories sit in a bag, not a slot: no compare.
 */
public final class ItemCompareFeature {

    private static final Pattern STAT = Pattern.compile("^([A-Z][A-Za-z' ]*?): ([+-])(\\d[\\d,]*(?:\\.\\d+)?)(%?)");
    private static final Set<String> WEAPONS = Set.of("SWORD", "LONGSWORD", "BOW", "SHORT_BOW", "WAND", "AXE");
    private static final int MAX_CACHE = 256;
    private static final int GREEN = 0x55FF55;
    private static final int RED = 0xFF5555;

    /** One stat's value and its unit ("" or "%"). */
    private record Stat(double value, String unit) {
    }

    /** The slot to read ({@code null} = main hand) and the block built for the compared stack; {@code block} empty when nothing applies. */
    private record Entry(ItemLore lore, boolean comparable, EquipmentSlot slot, ItemStack other, ItemLore otherLore, List<Component> block) {
    }

    private static final Map<ItemStack, Entry> CACHE = new WeakHashMap<>();
    private static volatile boolean clearRequested;

    private ItemCompareFeature() {
    }

    public static void register() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clearRequested = true);
    }

    public static void clearCache() {
        clearRequested = true;
    }

    private static EquipmentSlot armorSlot(String type) {
        return switch (type) {
            case "HELMET" -> EquipmentSlot.HEAD;
            case "CHESTPLATE" -> EquipmentSlot.CHEST;
            case "LEGGINGS" -> EquipmentSlot.LEGS;
            case "BOOTS" -> EquipmentSlot.FEET;
            default -> null;
        };
    }

    private static Map<String, Stat> stats(ItemLore lore) {
        Map<String, Stat> out = new LinkedHashMap<>();
        for (Component line : lore.lines()) {
            Matcher m = STAT.matcher(line.getString());
            if (m.find()) {
                double v = Double.parseDouble(m.group(3).replace(",", ""));
                out.putIfAbsent(m.group(1), new Stat(m.group(2).equals("-") ? -v : v, m.group(4)));
            }
        }
        return out;
    }

    private static String num(double v) {
        String s = v == Math.rint(v) ? Long.toString((long) v) : String.format(Locale.ROOT, "%.1f", v);
        return v > 0 ? "+" + s : s;
    }

    /** The compare section for {@code stack} against {@code other}; empty when neither has a comparable stat. Pure, for tests. */
    public static List<Component> block(ItemStack stack, ItemStack other) {
        ItemLore a = stack.get(DataComponents.LORE);
        ItemLore b = other.get(DataComponents.LORE);
        if (a == null || b == null) {
            return List.of();
        }
        return block(a, b, other.getHoverName().getString());
    }

    private static List<Component> block(ItemLore a, ItemLore b, String otherName) {
        Map<String, Stat> mine = stats(a);
        Map<String, Stat> theirs = stats(b);
        if (mine.isEmpty()) {
            return List.of();
        }
        List<Component> rows = new ArrayList<>();
        int up = 0;
        int down = 0;
        Map<String, Stat> all = new LinkedHashMap<>(mine);
        theirs.forEach(all::putIfAbsent);
        for (var e : all.entrySet()) {
            Stat s = e.getValue();
            double d = (mine.containsKey(e.getKey()) ? mine.get(e.getKey()).value : 0) - (theirs.containsKey(e.getKey()) ? theirs.get(e.getKey()).value : 0);
            if (Math.abs(d) < 1e-9) {
                continue;
            }
            boolean better = d > 0;
            up += better ? 1 : 0;
            down += better ? 0 : 1;
            int color = better ? GREEN : RED;
            rows.add(Component.literal(e.getKey() + ": ").withStyle(st -> st.withColor(TextColor.fromRgb(0xAAAAAA)))
                    .append(Component.literal(num(d) + s.unit).withStyle(st -> st.withColor(TextColor.fromRgb(color)))));
        }
        int accent = ThemeAccent.light(0xFFFFAA00) & 0xFFFFFF;
        List<Component> out = new ArrayList<>(rows.size() + 3);
        out.add(Component.empty());
        out.add(Component.literal("Compared to " + otherName).withStyle(st -> st.withColor(TextColor.fromRgb(accent))));
        out.addAll(rows);
        String verdict;
        int vc;
        if (up == 0 && down == 0) {
            verdict = "Same stats";
            vc = 0xAAAAAA;
        } else if (down == 0) {
            verdict = "Better: " + up + " stat" + (up == 1 ? "" : "s") + " up";
            vc = GREEN;
        } else if (up == 0) {
            verdict = "Worse: " + down + " stat" + (down == 1 ? "" : "s") + " down";
            vc = RED;
        } else {
            verdict = "Mixed: " + up + " up, " + down + " down";
            vc = 0xFFFF55;
        }
        out.add(Component.literal(verdict).withStyle(st -> st.withColor(TextColor.fromRgb(vc))));
        return out;
    }

    /** Called from the tooltip mixin: {@code lines} unchanged, or a copy with the compare section added. */
    public static List<Component> append(ItemStack stack, List<Component> lines) {
        if (!ItemCompareConfig.getInstance().isEnabled() || stack == null || stack.isEmpty() || lines == null || lines.isEmpty()) {
            return lines;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        ItemLore lore = stack.get(DataComponents.LORE);
        if (player == null || lore == null) {
            return lines;
        }
        if (clearRequested) {
            clearRequested = false;
            CACHE.clear();
        }
        Entry e = CACHE.get(stack);
        if (e == null || e.lore != lore) {
            String[] rt = ReforgeMenu.rarityAndType(stack);
            EquipmentSlot slot = rt == null ? null : armorSlot(rt[1]);
            boolean comparable = slot != null || (rt != null && WEAPONS.contains(rt[1]));
            e = new Entry(lore, comparable, slot, null, null, List.of());
            if (CACHE.size() >= MAX_CACHE) {
                CACHE.clear();
            }
            CACHE.put(stack, e);
        }
        if (!e.comparable) {
            return lines;
        }
        ItemStack other = e.slot != null ? player.getItemBySlot(e.slot) : player.getMainHandItem();
        ItemLore otherLore = other.isEmpty() ? null : other.get(DataComponents.LORE);
        if (other == stack || otherLore == null || otherLore == lore) {
            return lines;
        }
        if (e.other != other || e.otherLore != otherLore) {
            e = new Entry(lore, true, e.slot, other, otherLore, block(lore, otherLore, other.getHoverName().getString()));
            CACHE.put(stack, e);
        }
        if (e.block.isEmpty()) {
            return lines;
        }
        List<Component> out = new ArrayList<>(lines.size() + e.block.size());
        out.addAll(lines);
        out.addAll(e.block);
        return out;
    }
}
