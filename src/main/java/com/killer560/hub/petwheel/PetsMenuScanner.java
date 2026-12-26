package com.killer560.hub.petwheel;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.killer560.hub.itemprotect.ItemProtect;
import com.mojang.authlib.properties.Property;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.Iterator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.ItemNbt;

/**
 * Passively reads the open real {@code /pets} page into {@link PetWheelConfig#recordSeenPet} so the edit mode has pets to
 * choose from; never clicks. The title is exactly {@code "Pets"} or {@code "(N/M) Pets"}.
 */
public final class PetsMenuScanner {

    private static final Pattern PETS_TITLE = Pattern.compile("^(?:\\((\\d+)/(\\d+)\\)\\s*)?Pets$");
    /** The compiled pet-name regex confirms this exact bracket format: {@code "[Lvl N] Name"}. */
    private static final Pattern LEVEL_PREFIX = Pattern.compile("^\\[Lvl (\\d+)]\\s*(.*)$");
    private static final int PLAYER_INVENTORY_SLOTS = 36;

    /** The container screen last judged and whether its title said Pets (run once per screen). */
    private static AbstractContainerScreen<?> judgedScreen = null;
    private static boolean judgedIsPets = false;
    /** The stack each slot held when last scanned: the same object means no slot packet, so no re-parse. */
    private static ItemStack[] scannedStacks = new ItemStack[0];

    private PetsMenuScanner() {
    }

    /** Drops the cached screen so a closed menu is not kept alive while the feature is off. */
    static void reset() {
        if (judgedScreen == null) return;
        judgedScreen = null;
        judgedIsPets = false;
        scannedStacks = new ItemStack[0];
    }

    /** Called every client tick by {@link PetWheelFeature}; no-ops unless Pet Wheel is on and the Pets screen is open. */
    public static void tick(Minecraft client) {
        if (!(McCompat.screen(client) instanceof AbstractContainerScreen<?> screen)) {
            if (judgedScreen != null) {
                reset();
            }
            return;
        }
        if (screen != judgedScreen) {
            judgedScreen = screen;
            judgedIsPets = PETS_TITLE.matcher(screen.getTitle().getString()).matches();
            scannedStacks = new ItemStack[0];
        }
        if (!judgedIsPets) return;
        List<Slot> slots = screen.getMenu().slots;
        int containerSlots = Math.max(0, slots.size() - PLAYER_INVENTORY_SLOTS);
        if (scannedStacks.length != containerSlots) {
            scannedStacks = new ItemStack[containerSlots];
        }
        boolean changed = false;
        PetWheelConfig cfg = PetWheelConfig.getInstance();
        for (int i = 0; i < containerSlots; i++) {
            ItemStack stack = slots.get(i).getItem();
            if (stack == scannedStacks[i]) continue;
            scannedStacks[i] = stack;
            PetEntry entry = scanSlot(stack);
            if (entry != null && cfg.recordSeenPet(entry)) {
                changed = true;
            }
        }
        if (changed) {
            cfg.save();
        }
    }

    /** @return a {@link PetEntry} for a real pet head slot, or null. */
    static PetEntry scanSlot(ItemStack stack) {
        if (stack.isEmpty() || !stack.is(Items.PLAYER_HEAD)) return null;
        String uuid = ItemProtect.itemUuid(stack);
        if (uuid == null || uuid.isBlank()) return null;
        String plain = ChatFormatting.stripFormatting(stack.getHoverName().getString());
        String name = plain == null ? null : ItemNbt.withoutStar(plain.trim());
        int level = -1;
        if (name != null) {
            Matcher m = LEVEL_PREFIX.matcher(name);
            if (m.matches()) {
                level = Integer.parseInt(m.group(1));
                name = m.group(2).trim();
            }
        }
        String tier = null;
        CompoundTag extraAttributes = extraAttributes(stack);
        if (extraAttributes != null) {
            String petInfoJson = extraAttributes.getStringOr("petInfo", null);
            if (petInfoJson != null) {
                try {
                    JsonObject petInfo = JsonParser.parseString(petInfoJson).getAsJsonObject();
                    if (petInfo.has("tier") && !petInfo.get("tier").isJsonNull()) {
                        tier = petInfo.get("tier").getAsString();
                    }
                } catch (RuntimeException ignored) {
                    // petInfo may be missing or malformed; never break the rest of the scan.
                }
            }
        }
        String skinValue = skullTexture(stack);
        return new PetEntry(uuid, name, tier, level, skinValue);
    }

    private static CompoundTag extraAttributes(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? null : data.copyTag();
    }

    /** The {@code PROFILE -> partialProfile() -> properties -> "textures"} chain, down to the texture string. */
    private static String skullTexture(ItemStack stack) {
        ResolvableProfile profile = stack.get(DataComponents.PROFILE);
        if (profile == null) return null;
        var partial = profile.partialProfile();
        if (partial == null) return null;
        Iterator<Property> it = partial.properties().get("textures").iterator();
        return it.hasNext() ? it.next().value() : null;
    }
}
