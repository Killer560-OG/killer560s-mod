package com.killer560.hub.runedisabler;

import com.killer560.hub.runedisabler.mixin.DustColorAccessor;
import net.minecraft.core.particles.ParticleOptions;

import java.util.HashMap;
import java.util.Map;

/**
 * Every rune with an effect. The constant is Hypixel's id (the {@code runes} tag of an item with it), the label its name.
 * Ids, names and item types are Hypixel's own; what each looks like comes from public descriptions.
 */
public enum Rune {
    ZAP("Zap", Place.FEET, "Yellow dust", Looks.DUST),
    HOT("Hot", Place.FEET, "Lava drops", Looks.LAVA),
    REDSTONE("Redstone", Place.FEET, "Redstone dust", Looks.DUST),
    SPARKLING("Sparkling", Place.FEET, "White sparkles", Looks.FIREWORK),
    CLOUDS("Clouds", Place.FEET, "White smoke", Looks.WHITE_SMOKE),
    RAINBOW("Rainbow", Place.FEET, "Potion swirls in many colors", Looks.POTION),
    TIDAL("Tidal", Place.FEET, "Water drops", Looks.WATER),
    SNAKE("Snake", Place.FEET, "A zigzag trail of green stars", Looks.GREEN),
    DARKNESS_WITHIN("Darkness Within", Place.FEET, "Black smoke", Looks.BLACK_SMOKE),
    COUTURE("Couture", Place.FEET, "A spiral of flames and critical hits", Looks.FLAME | Looks.CRIT),
    ENDERSNAKE("Endersnake", Place.FEET, "A zigzag trail of witch magic", Looks.WITCH),
    ICE_SKATES("Ice Skates", Place.FEET, "White sparkles and bits of ice", Looks.FIREWORK | Looks.BLOCK),
    GOLDEN_CARPET("Golden Carpet", Place.FEET, "Flame trails with golden dust between them", Looks.FLAME | Looks.DUST),
    FLOWER_CARPET("Flowery Carpet", Place.FEET, "Green trails with colors between them",
            Looks.GREEN | Looks.DUST | Looks.POTION | Looks.LEAVES),
    RAINBOW_CARPET("Rainbow Carpet", Place.FEET, "White trails with a rainbow between them",
            Looks.SHAPE | Looks.WHITE_SMOKE, false),
    FLOWING_FALL("Flowing Fall", Place.FEET, "Falling flowers", Looks.SHAPE, false),

    ENCHANT("Enchant", Place.BODY, "Enchanting letters", Looks.ENCHANT),
    GRAND_SEARING("Grand Searing", Place.BODY, "Flames and black smoke around the legs", Looks.FLAME | Looks.BLACK_SMOKE),
    GRAND_LEAFING("Grand Leaf-ing", Place.BODY, "Flower bits, critical hits and cherry leaves",
            Looks.BLOCK | Looks.CRIT | Looks.LEAVES),
    PRIMAL_FEAR("Primal Fear", Place.BODY, "An aura of white sparkles and witch magic", Looks.FIREWORK | Looks.WITCH),
    GRAND_GARDENING("Grand Gardening", Place.BODY, "Two green waves", Looks.SHAPE | Looks.GREEN, false),
    SUPER_PUMPKIN("Super Pumpkin", Place.BODY, "A giant pumpkin", Looks.SHAPE, false),
    ORNAMENTAL("Ornamental", Place.BODY, "Ornaments", Looks.SHAPE, false),
    BLOOMING("Blooming", Place.BODY, "A circle of flowers", Looks.SHAPE, false),
    TURKEY("Turkey", Place.BODY, "A turkey tail", Looks.SHAPE, false),
    PEAFOWL("Peafowl", Place.BODY, "A blue peafowl tail", Looks.SHAPE, false),
    SUNNY_SPIRAL("Sunny Spiral", Place.BODY, "A spiral of sunlight", Looks.SHAPE | Looks.FLAME, false),
    PRANCING_PUMPKIN("Prancin' Pumpkin", Place.BODY, "Twirling pumpkins", Looks.SHAPE, false),
    SNOWRIDER("Snowrider", Place.BODY, "Winter magic", Looks.SHAPE, false),
    GRAND_FREEZING("Grand Freezing", Place.BODY, null, 0, false),
    HARMONY("Harmony", Place.BODY, null, 0, false),

    SPELLBOUND("Spellbound", Place.HEAD, "A halo of enchanting letters", Looks.ENCHANT),
    SMITTEN("Smitten", Place.HEAD, "The outline of a red heart", Looks.SHAPE | Looks.HEART, false),
    RAINY_DAY("Rainy Day", Place.HEAD, "A gray cloud with rain and lightning",
            Looks.SHAPE | Looks.WHITE_SMOKE | Looks.BLACK_SMOKE | Looks.WATER, false),
    ANTLERS("Antlers", Place.HEAD, "Antlers", Looks.SHAPE, false),
    CROWNED("Crowned", Place.HEAD, "A crown", Looks.SHAPE, false),
    BLAZING_SUN("Blazing Sun", Place.HEAD, null, 0, false),

    LAVA("Lava", Place.ARROW, "Lava drops", Looks.LAVA),
    GEM("Gem", Place.ARROW, "Green stars", Looks.GREEN),
    SLIMY("Slimy", Place.ARROW, "Slime bits", Looks.SLIME),
    WHITE_SPIRAL("White Spiral", Place.ARROW, "A spiral of white sparkles", Looks.FIREWORK),
    SMOKEY("Smokey", Place.ARROW, "Black smoke", Looks.BLACK_SMOKE),
    ICE("Ice", Place.ARROW, "White smoke", Looks.WHITE_SMOKE),
    MAGIC("Magical", Place.ARROW, "Witch magic", Looks.WITCH),
    FIRE_SPIRAL("Fire Spiral", Place.ARROW, "A spiral of flames", Looks.FLAME),
    GOLDEN("Golden", Place.ARROW, "Yellow smoke and bits of gold", Looks.DUST | Looks.POTION | Looks.ITEM),
    WAKE("Wake", Place.ARROW, "Water drops", Looks.WATER),
    BITE("Bite", Place.ARROW, "Two trails, green stars and lava drops", Looks.GREEN | Looks.LAVA),
    DRAGON("End", Place.ARROW, "Black smoke and witch magic", Looks.BLACK_SMOKE | Looks.WITCH),
    LAVATEARS("Lavatears", Place.ARROW, null, 0, false),

    SNOW("Snow", Place.KILL, "A burst of snow", Looks.SNOW),
    JERRY("Jerry", Place.KILL, "Bits of villager spawn eggs", Looks.ITEM),
    HEARTS("Hearts", Place.KILL, "Hearts", Looks.HEART),
    MUSIC("Music", Place.KILL, "Music notes and their sound", Looks.NOTE),
    LIGHTNING("Lightning", Place.KILL, "A lightning bolt", Looks.BOLT),
    ZOMBIE_SLAYER("Pestilence", Place.KILL, "Void specks", Looks.VOID),
    SPIRIT("Spirit", Place.KILL, "Rising enchanting letters and light blue swirls", Looks.ENCHANT | Looks.POTION),
    SOULTWIST("Soultwist", Place.KILL, "Witch magic and black smoke that fly to the killer", Looks.WITCH | Looks.BLACK_SMOKE),
    BARK_TUNES("Bark Tunes", Place.KILL, "Music notes and barking", Looks.NOTE),
    MEOW_MUSIC("Meow Music", Place.KILL, "Music notes and meowing", Looks.NOTE),
    HEARTSPLOSION("Heartsplosion", Place.KILL, "An explosion of hearts", Looks.HEART),
    BLOOD_2("Blood", Place.KILL, "A splatter of blood", Looks.SHAPE, false),
    EXPLOSIFALL("Explosifall", Place.KILL, "An explosion of petals", Looks.SHAPE, false),

    AXE_FADING_WHITE("Fading White", Place.CHOP, "White smoke", Looks.WHITE_SMOKE),
    AXE_SHATTER("Barkshatter", Place.CHOP, "Flying bark", Looks.BLOCK | Looks.ITEM),
    FIERY_BURST("Fiery Burst", Place.CHOP, "Flames on broken crops", Looks.FLAME),
    AXE_FADING_GREEN("Fading Green", Place.CHOP, "Green smoke", Looks.SHAPE | Looks.GREEN, false),
    AXE_FADING_BLUE("Fading Blue", Place.CHOP, "Blue smoke", Looks.SHAPE, false),
    AXE_RAINBOW("Fading Rainbow", Place.CHOP, "Smoke in every color", Looks.SHAPE, false),
    AXE_SOUL_SLICE("Soul Slice", Place.CHOP, "Blue skulls", Looks.SHAPE | Looks.SOUL, false);

    /** Where a rune's effect plays; for a worn one, the space around the wearer's feet it fills. */
    public enum Place {
        FEET("boots", 1.5, -0.6, 0.8), BODY("chestplate", 2.5, -0.5, 2.6), HEAD("helmet", 1.3, 1.3, 3.5),
        ARROW("bow", 0, 0, 0), KILL("weapon", 0, 0, 0), CHOP("axe or farming tool", 0, 0, 0);

        final String item;
        private final double radiusSq, low, high;

        Place(String item, double radius, double low, double high) {
            this.item = item;
            this.radiusSq = radius * radius;
            this.low = low;
            this.high = high;
        }

        boolean holds(double dx, double dy, double dz) {
            return dx * dx + dz * dz <= radiusSq && dy >= low && dy <= high;
        }
    }

    static final Rune[] ALL = values();
    private static final Map<String, Rune> BY_ID = new HashMap<>(), BY_NAME = new HashMap<>();

    static {
        for (Rune r : ALL) {
            BY_ID.put(r.name(), r);
            BY_NAME.put(r.label, r);
        }
    }

    public final String label;
    public final Place place;
    /** What it draws, for the menu; null when nothing public says so. */
    final String what;
    /** The {@link Looks} it is made of; 0 when unknown, and then it cannot be switched off. */
    final int looks;
    /** Whether a public description names its particle. Without one only his own is hidden, whatever is drawn in its place. */
    public final boolean named;
    /** Its switch in the settings: true hides it. */
    public final String key = "off_" + name();

    Rune(String label, Place place, String what, int looks) {
        this(label, place, what, looks, true);
    }

    Rune(String label, Place place, String what, int looks, boolean named) {
        this.label = label;
        this.place = place;
        this.what = what;
        this.looks = looks;
        this.named = named;
    }

    public boolean offered() {
        return looks != 0;
    }

    static Rune byId(String id) {
        return BY_ID.get(id);
    }

    /** The rune a lore line shows ("◆ Hot Rune III", formatting removed), or null. */
    static Rune byLore(String line) {
        int end = line.indexOf(" Rune ");
        return end > 2 && line.startsWith("◆ ") ? BY_NAME.get(line.substring(2, end)) : null;
    }

    /** Whether this rune draws particles like {@code o}, whose family is {@code look}. The dust runes also differ by color. */
    boolean draws(int look, ParticleOptions o) {
        if ((looks & look) == 0) {
            return false;
        }
        if (!(o instanceof DustColorAccessor dust) || !named) {
            return true;
        }
        int c = dust.killer560smod$color(), red = c >> 16 & 255, green = c >> 8 & 255, blue = c & 255;
        return switch (this) {
            case ZAP -> red > 127 && green > 127 && blue < 128;
            case REDSTONE -> red > 76 && green < 102 && blue < 102;
            case GOLDEN_CARPET, GOLDEN -> red > 127 && green > 76 && blue < 128;
            default -> true;
        };
    }
}
