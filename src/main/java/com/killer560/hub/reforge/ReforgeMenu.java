package com.killer560.hub.reforge;

import com.killer560.hub.itemrarity.ItemRarityFeature;
import com.killer560.hub.util.ItemNbt;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

import java.util.Locale;
import java.util.Set;

/**
 * The Blacksmith's "Reforge Item" menu: the item is in slot 13, the Reforge button in slot 22. An item's reforge is its
 * {@code modifier} custom data only: a name's first word is often not one ("Aspect of the Void").
 */
public final class ReforgeMenu {

    public static final String TITLE = "Reforge Item";
    public static final int ITEM_SLOT = 13;
    public static final int BUTTON_SLOT = 22;

    private ReforgeMenu() {
    }

    public static boolean isTitle(String title) {
        return TITLE.equals(title);
    }

    public static ItemStack item(AbstractContainerMenu menu) {
        return menu.slots.size() > ITEM_SLOT ? menu.slots.get(ITEM_SLOT).getItem() : ItemStack.EMPTY;
    }

    /** The item's reforge in lower case ("fabled"), or "" when it has none. */
    public static String reforge(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "";
        }
        CompoundTag tag = ItemNbt.view(stack);
        return tag == null ? "" : tag.getStringOr("modifier", "").toLowerCase(Locale.ROOT);
    }

    /** {rarity, item type} from the rarity line ("LEGENDARY DUNGEON SWORD" -> {"LEGENDARY", "SWORD"}); null without one. */
    public static String[] rarityAndType(ItemStack stack) {
        return rarityAndType(ItemRarityFeature.loreRarityLine(stack));
    }

    /** The same for a rarity line from {@link ItemRarityFeature#loreRarityLine}. */
    public static String[] rarityAndType(String[] line) {
        if (line == null) {
            return null;
        }
        StringBuilder type = new StringBuilder();
        for (String w : line[1].split(" ")) {
            if (w.length() > 1 && !w.equals("DUNGEON")) { // one-letter words are obfuscated marks
                type.append(type.isEmpty() ? "" : "_").append(w);
            }
        }
        String rarity = line[0].replace(' ', '_');
        return new String[]{rarity.equals("SUPREME") ? "ULTIMATE" : rarity, type.toString()};
    }

    public static boolean hasWanted(ItemStack stack, Set<String> wanted) {
        String r = reforge(stack);
        if (r.isEmpty() || wanted.isEmpty()) {
            return false;
        }
        if (wanted.contains(r)) {
            return true;
        }
        ReforgeTable.Reforge known = ReforgeTable.byKey(r);
        return known != null && (wanted.contains(known.modifier()) || wanted.contains(ReforgeHelperConfig.key(known.name())));
    }
}
