package com.killer560.hub.hidearmor;

import com.google.gson.JsonObject;
import com.killer560.hub.util.BoolFields;
import com.killer560.hub.util.ConfigJson;
import com.killer560.hub.util.ModPaths;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.EquipmentSlot;

import java.nio.file.Path;

/** Hide Armor settings, {@code killer560smod-hide-armor.json}: which players and which armor slots skip the worn-armor layer. Rendering only. */
public final class HideArmorConfig {

    public enum Target {
        SELF("Self"), OTHERS("Other Players"), EVERYONE("Everyone");

        public final String label;

        Target(String label) {
            this.label = label;
        }
    }

    private static final Path CONFIG_PATH = ModPaths.config("killer560smod-hide-armor.json");
    private static HideArmorConfig instance;
    /** Pieces skipped since launch; the testkit reads it to prove the hook acted. */
    public static volatile int rendersSkipped;
    /** Worn player skulls skipped since launch (the armor layer is called for the head slot too, so it cannot tell). */
    public static volatile int skullsSkipped;

    private boolean enabled = false;
    private boolean helmet = true;
    private boolean chestplate = true;
    private boolean leggings = true;
    private boolean boots = true;
    private Target target = Target.SELF;

    private static final BoolFields<HideArmorConfig> BOOLS = new BoolFields<HideArmorConfig>()
            .add("enabled", false, c -> c.enabled, (c, v) -> c.enabled = v)
            .add("helmet", true, c -> c.helmet, (c, v) -> c.helmet = v)
            .add("chestplate", true, c -> c.chestplate, (c, v) -> c.chestplate = v)
            .add("leggings", true, c -> c.leggings, (c, v) -> c.leggings = v)
            .add("boots", true, c -> c.boots, (c, v) -> c.boots = v);

    private HideArmorConfig() {
    }

    public static HideArmorConfig getInstance() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static void load() {
        HideArmorConfig cfg = new HideArmorConfig();
        JsonObject obj = ConfigJson.read(CONFIG_PATH);
        if (obj != null) {
            BOOLS.load(cfg, obj);
            try {
                cfg.target = Target.valueOf(ConfigJson.getString(obj, "target", Target.SELF.name()));
            } catch (IllegalArgumentException ignored) {
                // an unknown value keeps Self
            }
        }
        instance = cfg;
    }

    public void save() {
        JsonObject obj = new JsonObject();
        BOOLS.save(this, obj);
        obj.addProperty("target", target.name());
        ConfigJson.write(CONFIG_PATH, obj);
    }

    /** True when {@code slot} of the player drawn from {@code state} should not be rendered. Reads fields only. */
    public static boolean hides(AvatarRenderState state, EquipmentSlot slot) {
        HideArmorConfig c = getInstance();
        if (c == null || !c.enabled) {
            return false;
        }
        boolean slotOn = switch (slot) {
            case HEAD -> c.helmet;
            case CHEST -> c.chestplate;
            case LEGS -> c.leggings;
            case FEET -> c.boots;
            default -> false;
        };
        if (!slotOn) {
            return false;
        }
        if (c.target == Target.EVERYONE) {
            return true;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean self = mc.player != null && mc.player.getId() == state.id;
        return self == (c.target == Target.SELF);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean v) { enabled = v; }
    public boolean isHelmet() { return helmet; }
    public void setHelmet(boolean v) { helmet = v; }
    public boolean isChestplate() { return chestplate; }
    public void setChestplate(boolean v) { chestplate = v; }
    public boolean isLeggings() { return leggings; }
    public void setLeggings(boolean v) { leggings = v; }
    public boolean isBoots() { return boots; }
    public void setBoots(boolean v) { boots = v; }
    public Target getTarget() { return target; }
    public void setTarget(Target t) { target = t; }
}
