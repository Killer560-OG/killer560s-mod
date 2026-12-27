package com.killer560.hub.packdisabler;

import com.killer560.hub.compat.McItems;
import com.killer560.hub.interop.DetectedMods;
import com.killer560.hub.util.ItemNbt;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;

/**
 * Pack Disabler: every SkyBlock item drawn with the look it had before Hypixel's 2026 resource pack, and our own
 * textures for items that never had one.
 * <p>
 * Hypixel's pack is left alone: it is force-enabled, and faking a "loaded" status is a lie this mod will not tell.
 * Only the MODEL is swapped when the client picks it ({@code ItemModelResolver.appendItemLayers}), and only for a
 * Hypixel-namespace model on a stack with a SkyBlock id. A vanilla look is drawn by whatever resource pack is selected.
 * If Noamm's PackDisabler is installed this one stands back (one chat line per session). The dynamic models below
 * follow a CC0-1.0 pack disabler, adapted.
 */
public final class PackDisabler {

    public static final String HYPIXEL_NAMESPACE = "hypixel_skyblock";
    private static boolean idleNoticeShown;

    private PackDisabler() {
    }

    public static void register() {
        // Read the table off the client thread; every user checks isLoaded() or goes through get()/idForModel(), which load it (synchronized).
        Thread loader = new Thread(ItemLooks::ensureLoaded, "killer560smod-itemlooks");
        loader.setDaemon(true);
        loader.start();
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (!idleNoticeShown && PackDisablerConfig.getInstance().isEnabled() && noammInstalled()) {
                idleNoticeShown = true;
                ModChat.send("Pack Disabler", ModChat.text("is idle: Noamm's "), ModChat.value("PackDisabler"),
                        ModChat.text(" is installed and already reverts Hypixel's item textures."));
            }
        });
    }

    public static boolean noammInstalled() { return DetectedMods.isPackDisablerActive(); }

    /** The setting is on, the mod is not doing the job, and "Skyblock Only" allows it. */
    public static boolean isActive() {
        return PackDisablerConfig.getInstance().isEnabled() && !noammInstalled() && SkyblockGate.allows()
                && ItemLooks.isLoaded();
    }

    private static boolean isHypixelModel(Identifier model) {
        return model != null && HYPIXEL_NAMESPACE.equals(model.getNamespace());
    }

    private static final Identifier MAP_MODEL = Identifier.withDefaultNamespace("map");
    private static final Identifier FILLED_MAP_MODEL = Identifier.withDefaultNamespace("filled_map");
    private static final Identifier PAPER_MODEL = Identifier.withDefaultNamespace("paper");

    /** {@link #resolveModel(ItemStack, Identifier, ItemDisplayContext)} for a caller with no display context. */
    public static Identifier resolveModel(ItemStack stack, Identifier current) { return resolveModel(stack, current, null); }

    /** The model {@code stack} should be drawn with; unchanged unless Pack Disabler is active and the model is Hypixel's (or a 26.3 map button). Never throws. */
    public static Identifier resolveModel(ItemStack stack, Identifier current, ItemDisplayContext context) {
        if (isMenuMap(stack, current, context)) return PAPER_MODEL;
        if (!isHypixelModel(current) || !isActive()) return current;
        try {
            // A look carried by the pack model alone (Safari Belt rarities, items no row names): a bundled-skin head.
            if (ItemLooks.skinKeyForModel(current) != null) return ItemLooks.PLAYER_HEAD_MODEL;
            CompoundTag tag = ItemNbt.view(stack);
            String id = tag == null ? null : tag.getStringOr("id", null);
            if (id == null) {
                if (tag != null && tag.contains("quiver_arrow")) return Identifier.withDefaultNamespace("arrow");
                // Menus show items without their SkyBlock id (Bazaar and AH pages, recipes, collections): the
                // Hypixel model alone names the item when exactly one table row uses it.
                id = ItemLooks.idForModel(current);
                if (id == null) return current;
            }
            Identifier model = ItemLooks.modelFor(id);
            if (model == null) return current;
            Identifier dynamic = tag == null ? null : dynamicModel(id, stack, tag, current);
            return dynamic != null ? dynamic : model;
        } catch (Exception e) {
            return current;
        }
    }

    /**
     * 26.3 draws the map as a folded map, but Hypixel's map menu buttons were always flat paper. Only a map in a GUI
     * slot on its own vanilla model, with no SkyBlock id and no map data, is a button.
     */
    static boolean isMenuMap(ItemStack stack, Identifier current, ItemDisplayContext context) {
        if (!McItems.MAPS_DRAWN_AS_MAPS || context != ItemDisplayContext.GUI || stack == null || stack.isEmpty()
                || !(MAP_MODEL.equals(current) || FILLED_MAP_MODEL.equals(current))) {
            return false;
        }
        if (!(stack.is(Items.MAP) || stack.is(Items.FILLED_MAP))) return false;
        // Create Buy Order is a filled map with a map number but no map data; a map whose picture the client holds keeps its look.
        if (stack.has(DataComponents.MAP_ID)) {
            try {
                net.minecraft.client.multiplayer.ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
                if (level == null || level.getMapData(stack.get(DataComponents.MAP_ID)) != null) return false;
            } catch (Exception e) {
                return false;
            }
        }
        try {
            if (!PackDisablerConfig.getInstance().isPaperMenuButtons() || !isActive()) return false;
            CompoundTag tag = ItemNbt.view(stack);
            return tag == null || tag.getStringOr("id", null) == null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * The head skin for {@code stack}, called by the player-head mixin with the profile the stack carries. A real
     * player head keeps its own skin; anything else that we redirected to the player-head model gets its old skin.
     */
    public static ResolvableProfile resolveProfile(ItemStack stack, ResolvableProfile current) {
        if (stack == null || stack.isEmpty() || !isActive()) return current;
        try {
            if (current != null && stack.is(Items.PLAYER_HEAD)) return current;
            Identifier model = stack.get(DataComponents.ITEM_MODEL);
            if (!isHypixelModel(model)) return current;
            CompoundTag tag = ItemNbt.view(stack);
            String id = tag == null ? null : tag.getStringOr("id", null);
            if (id == null) {
                id = ItemLooks.idForModel(model);
            }
            String key = bundledKey(id, tag, model);
            ResolvableProfile old = key != null ? ItemLooks.bundledProfile(key) : ItemLooks.profileFor(id);
            return old != null ? old : current;
        } catch (Exception e) {
            return current;
        }
    }

    /**
     * The bundled head skin for a stack, or null: the pack model's own skin first (Safari Belt rarity), then a Critter
     * Capsule's state read the way Hypixel's pack reads it from custom_data (model / failed / active), then the row's.
     */
    static String bundledKey(String id, CompoundTag tag, Identifier model) {
        String key = ItemLooks.skinKeyForModel(model);
        if (key != null || id == null) return key;
        boolean masterful = "MASTERFUL_CRITTER_CAPSULE".equals(id);
        if (tag != null && (masterful || "CRITTER_CAPSULE".equals(id))) {
            if (tag.getBooleanOr("model", false)) {
                return masterful ? "masterful_critter_capsule"
                        : tag.getBooleanOr("failed", false) ? "critter_capsule_fail" : "critter_capsule";
            }
            boolean active = tag.getBooleanOr("active", false);
            return masterful ? (active ? "masterful_critter_capsule_active" : "masterful_critter_capsule_inactive")
                    : (active ? "critter_capsule_active" : "critter_capsule_inactive");
        }
        ItemLooks.Look look = ItemLooks.get(id);
        return look == null ? null : look.skinKey();
    }

    /** Glint for a row drawn enchanted (Enchanted Ruby Veilshroom, Rainbow Feather); the item-glint mixin asks. */
    public static boolean forcedGlint(ItemStack stack) {
        Identifier model = stack.get(DataComponents.ITEM_MODEL);
        if (!ItemLooks.glintForModel(model) || !isActive()) return false;
        // The model can be shared (Ruby Veilshroom and its enchanted form): the id decides.
        CompoundTag tag = ItemNbt.view(stack);
        String id = tag == null ? null : tag.getStringOr("id", null);
        ItemLooks.Look look = ItemLooks.get(id != null ? id : ItemLooks.idForModel(model));
        return look != null && look.drawGlint();
    }


    private static Identifier dynamicModel(String id, ItemStack stack, CompoundTag tag, Identifier current) {
        // A fragged item (STARRED_ id) changes its look with the same state as the item it was made from. Its id is a
        // case of its own: this runs for every drawn item, and cutting the prefix off would build a string each time.
        switch (id) {
            case "CARNIVAL_SHOVEL": {
                String path = current.getPath();
                String last = path.substring(path.lastIndexOf('/') + 1);
                return switch (last) {
                    case "carnival_shovel_iron" -> Identifier.withDefaultNamespace("iron_shovel");
                    case "carnival_shovel_gold" -> Identifier.withDefaultNamespace("golden_shovel");
                    case "carnival_shovel_diamond" -> Identifier.withDefaultNamespace("diamond_shovel");
                    default -> null;
                };
            }
            case "FIREDUST_DAGGER", "BURSTFIRE_DAGGER", "HEARTFIRE_DAGGER", "STARRED_HEARTFIRE_DAGGER":
                return tag.getIntOr("td_attune_mode", -1) == 1 ? Identifier.withDefaultNamespace("golden_sword") : null;
            case "MAWDUST_DAGGER", "BURSTMAW_DAGGER", "HEARTMAW_DAGGER", "STARRED_HEARTMAW_DAGGER":
                return tag.getIntOr("td_attune_mode", -1) == 3 ? Identifier.withDefaultNamespace("diamond_sword") : null;
            case "VOIDEDGE_KATANA", "VORPAL_KATANA", "ATOMSPLIT_KATANA", "STARRED_ATOMSPLIT_KATANA": {
                Minecraft mc = Minecraft.getInstance();
                return mc.player != null && mc.player.getCooldowns().isOnCooldown(stack)
                        ? Identifier.withDefaultNamespace("golden_sword") : null;
            }
            case "FUNGI_CUTTER", "FUNGI_CUTTER_2", "FUNGI_CUTTER_3": {
                String mode = tag.getStringOr("fungi_cutter_mode", "");
                return "RED".equals(mode) ? Identifier.withDefaultNamespace("red_mushroom")
                        : "BROWN".equals(mode) ? Identifier.withDefaultNamespace("brown_mushroom") : null;
            }
            default:
                return null;
        }
    }
}
