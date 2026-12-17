"""The Pack Disabler looks killer560 approved on 2026-11-17 (texredo2/texredo3): each item is drawn as a vanilla player
head wearing a skin bundled in the jar, or as a plain vanilla item.

Skins: src/main/resources/assets/killer560smod/textures/entity/packdisabler/<key>.png (64x64), drawn through the head's
skin patch (ItemLooks.bundledProfile); never downloaded.

Row keys written into item_looks.json: 'k' bundled skin key (head form), 'i' vanilla item, 'g' glint forced on at draw.
'models' (top level): a Hypixel pack model -> skin key, for items whose SkyBlock id is not confirmed but whose model is
named by Hypixel's own pack, and for Safari Belt rarities (one id, one model per rarity).

gen_item_looks.py calls apply(); apply_owner_looks.py applies it to the current table without the full refresh.
"""

HEAD = {
    'ACCRETION_TALISMAN', 'ACCRETION_RING', 'ACCRETION_ARTIFACT',
    'HONEYCOMB_TALISMAN', 'HONEYCOMB_RING', 'HONEYCOMB_ARTIFACT', 'HONEYCOMB_NECKLACE',
    'HOTSPOT_TALISMAN', 'HOTSPOT_RING', 'HOTSPOT_ARTIFACT',
    'LUMBERJACK_TALISMAN', 'LUMBERJACK_RING', 'LUMBERJACK_ARTIFACT',
    'TORRHUS_TALISMAN', 'TORRHUS_RING', 'TORRHUS_ARTIFACT', 'TORRHUS_BELT',
    'SPARKLING_AMULET', 'SAFARI_BELT', 'VEILSHROOM_BRACELET',
    'POWDER_OF_ONE', 'POWDER_OF_THE_FEW', 'POWDER_OF_THE_MANY', 'POWDER_OF_THE_PEOPLE',
    'HUNTING_WISDOM_BOOSTER_COMMON', 'HUNTING_WISDOM_BOOSTER_UNCOMMON', 'LUCK_BOOSTER', 'LUCK_BOOSTER_UNCOMMON',
    'SALTY_SPRAYONATOR', 'JUICY_SPRAYONATOR', 'SALTY_NOZZLE', 'JUICY_NOZZLE',
    'FUN_SIZED_POT_OF_HONEYCOMB', 'FAMILY_SIZED_POT_OF_HONEYCOMB', 'JUMBO_POT_OF_HONEYCOMB',
    'BEHEMOTH_POT_OF_HONEYCOMB',
    'SHINING_COIN', 'YOGI_BERRY', 'VIAL_OF_SPRING_WATER', 'RUBY_VEILSHROOM', 'VEILSHROOM_BUNCH',
    'ENCHANTED_RUBY_VEILSHROOM', 'GRUNGLE', 'CRITTER_CAPSULE', 'MASTERFUL_CRITTER_CAPSULE',
    'EXTREMELY_MILD_ADHESIVE', 'SEA_BRINE',
    # Items that came onto Hypixel's pack with no older look (only plain paper); skins from tools/textures/head_skins.py.
    'AUTOSTEP_TALISMAN', 'BAIT_TALISMAN', 'BAIT_ARTIFACT', 'EMERALD_TALISMAN', 'ETHOLOGIST_ARTIFACT',
    'EXPERIENCE_RING', 'FOUR_LEAF_CLOVER', 'HASTE_TALISMAN', 'INFINIPOT', 'SLAYENT_RING', 'SMELTING_TALISMAN',
    'SPIKED_RING', 'SPIKED_TALISMAN', 'WOLF_ARTIFACT',
    'BAG_OF_SEEDS', 'BLADE_OIL', 'BLOOD_INJECTOR', 'BLOOMING_THORNS', 'BOOGER_THE_FISH', 'BOTTLED_MISCHIEF',
    'BOWL_OF_FRESH_AIR', 'BOX_OF_FISHING_BAIT_BASIC', 'BOX_OF_FISHING_BAIT_CARROT', 'BOX_OF_FISHING_BAIT_COMMON',
    'BOX_OF_FISHING_BAIT_EPIC', 'BOX_OF_FISHING_BAIT_FISH', 'BOX_OF_FISHING_BAIT_ICE',
    'BOX_OF_FISHING_BAIT_LEGENDARY', 'BOX_OF_FISHING_BAIT_MYTHIC', 'BOX_OF_FISHING_BAIT_RARE',
    'BOX_OF_FISHING_BAIT_SPOOKY', 'BOX_OF_FISHING_BAIT_UNCOMMON', 'BOX_OF_FISHING_BAIT_WHALE', 'BRINE_TONIC',
    'COD_SINKER', 'COMMON_BAIT', 'CONTRABAND', 'CROSSGUARD_POLISH', 'CRUNCHY_BUG', 'DIAMOND_FLESH', 'DIVINE_GIFT',
    'ENDLESS_BUSHEL', 'EPIC_HOOK', 'EVER_REGENERATING_HEART', 'FEAST_BURGER', 'FELINE_BLUEPRINT_SCRAP',
    'FOOLS_BLUEPRINT_SCRAP', 'FORESTS_FAVOR', 'GATEWAY_WAND', 'GHOSTFLY_SOUL', 'GIANT_ANDESITE_CHUNK',
    'GIANT_COPPER_ENGINE', 'GIANT_DOLPHIN_CHARM', 'GIANT_HONEY_DIPPER', 'GIANT_IRON_ENGINE', 'GIANT_SLOTH_CLAW',
    'GLISTENING_SCALE', 'GOLD_GOLEM_PET_BLUEPRINT', 'GOLEMHEART', 'GOLEMHEART_CHAMBER', 'GORDIAN_KNOT',
    'GUARDIAN_SPIRIT_STONE', 'HEARTY_BLUEPRINT_SCRAP', 'HIDDEN_BLUEPRINT_SCRAP', 'HYDRA_HEART', 'INFERNO_FRAGMENT',
    'ISOPOD_HUSK', 'LARGE_ANDESITE_CHUNK', 'LARGE_COPPER_ENGINE', 'LARGE_DOLPHIN_CHARM', 'LARGE_HONEY_DIPPER',
    'LARGE_IRON_ENGINE', 'LARGE_SLOTH_CLAW', 'LAZULIAN_BRAIN', 'LEAFY_BLUEPRINT_SCRAP', 'LEECH_SUCKER',
    'LIQUID_TUNING', 'LIVING_ALLOY', 'MARSHROOM', 'MASSIVE_DOLPHIN_CHARM', 'MEDIUM_ANDESITE_CHUNK',
    'MEDIUM_COPPER_ENGINE', 'MEDIUM_DOLPHIN_CHARM', 'MEDIUM_HONEY_DIPPER', 'MEDIUM_IRON_ENGINE', 'MEDIUM_SLOTH_CLAW',
    'MINING_OFF_CAMERA', 'MIRIA_PRIZE', 'MORNING_DEW', 'MYTHIC_BAIT', 'NATURE_SPIRIT', 'ORE_LASER',
    'OXIDIZING_SUBSTANCE', 'POINTY_EYE', 'RARE_BAIT', 'RARE_HOOK', 'REDSTONE_REPULSOR', 'REFRACTIVE_PAINT_PALETTE',
    'REINFORCED_NETTING', 'RESONATING_BLUEPRINT_SCRAP', 'REVENANT_FRAGMENT', 'RIPPED_BLUEPRINT_SCRAP',
    'RUBBER_SNORKEL', 'SCATHA_IN_A_BOTTLE', 'SLAYER_PROMOTION', 'SLIMERALD', 'SMALL_ANDESITE_CHUNK',
    'SMALL_COPPER_ENGINE', 'SMALL_DOLPHIN_CHARM', 'SMALL_HONEY_DIPPER', 'SMALL_IRON_ENGINE', 'SMALL_SLOTH_CLAW',
    'SOGGY_SKULL', 'SOOTHING_INCENSE', 'SOUL_OF_THE_OMEGA', 'SPARKLING_PODIUM', 'SPECKLED_BELT', 'SPECKLED_CLOAK',
    'SPECKLED_GAUNTLET', 'SPECKLED_NECKLACE', 'STARRED_VENGEFUL_MONARCH_GLOVES', 'STRONG_WOLF_CATALYST',
    'SUBLIME_SILK', 'SUPER_JACOB_SYSTEM', 'SVEN_FRAGMENT', 'TARANTULA_FRAGMENT', 'TIMED_BLUEPRINT_SCRAP',
    'TRADE_TOKEN', 'UNCOMMON_BAIT', 'UNCOMMON_HOOK', 'UNFINISHED_BUSINESS', 'VENGEFUL_MONARCH_GLOVES',
    'VOIDED_BLUEPRINT_SCRAP', 'VOIDGLOOM_FRAGMENT', 'WALKER_SCUTE', 'WATERMENS_ENCYCLOPEDIA', 'WATER_HYACINTH',
    'WINDING_IVY', 'WOLF_REPELLENT', 'WRIGGLEWORM',
}
VANILLA = {
    'NOTHING_IN_A_BOTTLE': 'glass_bottle',
    'DISTANT_ECHO': 'echo_shard',
    'BEASTSLAYERS_CODEX': 'book',
    'DEAD_MANS_JOURNAL': 'writable_book',
    'MAGIC_FOR_PETS': 'enchanted_book',
    'BEE_SALIVA': 'honey_bottle',
    'HELIXIS': 'weeping_vines',
    'RAINBOW_FEATHER': 'feather',
}
GLINT = {'ENCHANTED_RUBY_VEILSHROOM', 'RAINBOW_FEATHER'}
_PACK = 'hypixel_skyblock:item/'
MODELS = {
    _PACK + 'island_relevant/safari/safari_belt_common': 'safari_belt',
    _PACK + 'island_relevant/safari/safari_belt_uncommon': 'safari_belt_uncommon',
    _PACK + 'island_relevant/safari/safari_belt_rare': 'safari_belt_rare',
    _PACK + 'island_relevant/safari/safari_belt_epic': 'safari_belt_epic',
    _PACK + 'island_relevant/safari/safari_belt_legendary': 'safari_belt_legendary',
    _PACK + 'island_relevant/safari/safari_belt_mythic': 'safari_belt_mythic',
    _PACK + 'island_relevant/garden/pests/basic_nozzle': 'basic_nozzle',
    _PACK + 'island_relevant/foraging_3/anthill': 'anthill',
    _PACK + 'fishing/ship/cracked_ship_helm': 'cracked_ship_helm',
    _PACK + 'fishing/ship/rusty_ship_hull': 'rusty_ship_hull',
    _PACK + 'island_relevant/dungeons/catacombs_gobbler': 'catacombs_gobbler',
}
# Skins in the jar that nothing maps yet: neither the id nor a pack model is confirmed. Map them once a live item
# shows its id (ExtraAttributes id) and model.
PENDING = ['personal_compactor_farming', 'personal_compactor_mining', 'personal_compactor_combat',
           'personal_compactor_foraging', 'personal_compactor_fishing', 'personal_compactor_husbandry']


def apply(out):
    """out: the whole item_looks.json object ({'items': rows, ...}); edits it in place."""
    rows = out['items']
    for sbid in HEAD:
        row = rows[sbid]
        for k in ('s', 'i', 'l', 'e'):
            row.pop(k, None)
        row['k'] = sbid.lower()
    for sbid, item in VANILLA.items():
        row = rows[sbid]
        for k in ('s', 'l', 'e', 'k'):
            row.pop(k, None)
        row['i'] = item
    for sbid in GLINT:
        rows[sbid]['g'] = 1
    out['models'] = dict(MODELS)
    return out
