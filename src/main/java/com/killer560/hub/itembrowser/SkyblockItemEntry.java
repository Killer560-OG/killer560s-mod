package com.killer560.hub.itembrowser;

import java.util.List;

/** One Skyblock item from Hypixel's public {@code /v2/resources/skyblock/items} resource (no API key).
 * {@code itemModel}/{@code skinValue}/{@code skinSignature} are null when the item has neither.
 * <p>
 * The other fields back the craft/obtain view ({@link ItemCraftView}):
 * <ul>
 *   <li>{@code recipeIngredients}/{@code recipeOutputId}/{@code recipeOutputCount} - Hypixel's {@code recipes[0]} entry (a
 *   3x3 {@code matrix} resolved through {@code ingredient_symbols}); null when absent, as it is for almost every item.</li>
 *   <li>{@code obtainLines} - pre-formatted lines built from {@code requirements}/{@code catacombs_requirements}/
 *   {@code npc_sell_price}/{@code generator}/{@code museum}/{@code salvage}/{@code salvages}; empty (never null) when none.</li>
 *   <li>{@code description} - Hypixel's flavor-text field with {@code %%color%%} tokens converted to section-sign codes.</li>
 *   <li>{@code durability} - the 1.8 damage value beside {@code material} (which dye, log, skull...); 0 when absent.</li>
 *   <li>{@code dyeColor} - packed {@code 0xRRGGBB} from the leather armor {@code "color":"r,g,b"} field, null when absent
 *   or unparseable. See {@link DyeColors}.</li>
 * </ul>
 */
public record SkyblockItemEntry(
        String id,
        String name,
        String material,
        String itemModel,
        String skinValue,
        String skinSignature,
        String tier,
        String category,
        Double npcSellPrice,
        String description,
        List<String> recipeIngredients,
        String recipeOutputId,
        int recipeOutputCount,
        List<String> obtainLines,
        Integer dyeColor,
        int durability
) {
}
