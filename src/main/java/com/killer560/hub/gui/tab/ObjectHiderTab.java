package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.ThemedSliderButton;
import com.killer560.hub.nofire.NoFireConfig;
import com.killer560.hub.objecthider.ObjectHiderConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Toggles that hide vanilla/Hypixel screen elements, entities and particles, backed by
 *  {@link com.killer560.hub.objecthider.ObjectHiderFeature}. All legit: client-side render suppression only, nothing sent to the server
 *  changes. Every switch defaults OFF; one scrolling column of full-width rows under orange section headers. */
public class ObjectHiderTab extends BaseTab {

    public ObjectHiderTab() {
        super("Object Hider");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ObjectHiderConfig cfg = ObjectHiderConfig.getInstance();
        int[] y = {contentY};

        // Off, the feature stands down in its config's effective getters and the settings below are hidden.
        widgets.add(SettingsButtonWidget.builder(Component.literal("Object Hider: " + (cfg.isObjectHiderEnabled() ? "§aON" : "§cOFF")), btn -> {
                    cfg.setObjectHiderEnabled(!cfg.isObjectHiderEnabled());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y[0], contentWidth, 20).build());
        y[0] += 24;
        if (!cfg.isObjectHiderEnabled() && !isSearchScan()) {
            return widgets;
        }

        header(widgets, contentX, contentWidth, y, "Screen");

        widgets.add(SettingsButtonWidget.builder(onOff("Hide Fire Overlay", NoFireConfig.getInstance().isEnabled()), btn -> {
                    NoFireConfig nf = NoFireConfig.getInstance();
                    nf.setEnabled(!nf.isEnabled());
                    nf.save();
                    requestRebuild.run();
                }).bounds(contentX, y[0], contentWidth, 20).build());
        y[0] += 24;

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Blindness Effect", cfg::getDisableBlindnessRaw, cfg::setDisableBlindness);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Glow Outlines", cfg::getNoGlowRaw, cfg::setNoGlow);

        header(widgets, contentX, contentWidth, y, "Dungeon Clutter");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Healer Fairy", cfg::getHideFairyRaw, cfg::setHideFairy);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Power Orbs", cfg::getHideHealerOrbsRaw, cfg::setHideHealerOrbs);
        if (cfg.getHideHealerOrbsRaw() || isSearchScan()) {
            toggle(widgets, contentX + 12, contentWidth - 12, y, cfg, requestRebuild,
                    "Keep Nearby Orbs", cfg::isKeepNearbyOrbs, cfg::setKeepNearbyOrbs);
            if (cfg.isKeepNearbyOrbs() || isSearchScan()) {
                int min = 1;
                int max = 20;
                widgets.add(new ThemedSliderButton(contentX + 12, y[0], contentWidth - 12, 18,
                        orbRadiusText(cfg), (cfg.getKeepOrbRadius() - min) / (double) (max - min)) {
                    @Override
                    protected void updateMessage() {
                        setMessage(orbRadiusText(cfg));
                    }

                    @Override
                    protected void applyValue() {
                        cfg.setKeepOrbRadius((int) Math.round(min + this.value * (max - min)));
                        saveOnRelease(() -> cfg.save());
                    }
                });
                y[0] += 22;
            }
        }
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Soulweaver Skulls", cfg::getHideSoulweaverSkullsRaw, cfg::setHideSoulweaverSkulls);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Archer Passive", cfg::getHideArcherPassiveRaw, cfg::setHideArcherPassive);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Sheep", cfg::getHideSheepRaw, cfg::setHideSheep);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Wither Cloak Creepers", cfg::getHideCloakCreepersRaw, cfg::setHideCloakCreepers);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Witherborn Wither", cfg::getHideWitherbornRaw, cfg::setHideWitherborn);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Wither Shield Hearts", cfg::getHideHypeHeartsRaw, cfg::setHideHypeHearts);

        header(widgets, contentX, contentWidth, y, "M7 Boss");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Dying Dragons", cfg::getHideDyingDragonsRaw, cfg::setHideDyingDragons);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Wither King Model", cfg::getHideWitherKingRaw, cfg::setHideWitherKing);

        header(widgets, contentX, contentWidth, y, "End Of Run");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Boss Damage Splash", cfg::getHideBossDamageSplashRaw, cfg::setHideBossDamageSplash);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Clean End", cfg::getCleanEndRaw, cfg::setCleanEnd);
        if (cfg.getCleanEndRaw() || isSearchScan()) {
            toggle(widgets, contentX + 12, contentWidth - 12, y, cfg, requestRebuild,
                    "F3/M3 Keep Guardians", cfg::isCleanEndKeepGuardians, cfg::setCleanEndKeepGuardians);
        }

        header(widgets, contentX, contentWidth, y, "World");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Grounded Arrows", cfg::getHideGroundedArrowsRaw, cfg::setHideGroundedArrows);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Death Animations", cfg::getHideDeathAnimationsRaw, cfg::setHideDeathAnimations);
        if (cfg.getHideDeathAnimationsRaw() || isSearchScan()) {
            toggle(widgets, contentX + 12, contentWidth - 12, y, cfg, requestRebuild,
                    "Hide Dead Nametags", cfg::isHideDeadNametags, cfg::setHideDeadNametags);
        }
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Block Break Particles", cfg::getHideBlockBreakParticlesRaw, cfg::setHideBlockBreakParticles);
                toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                        "Arrow Particles", cfg::getHideArrowParticlesRaw, cfg::setHideArrowParticles);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Explosions (Wither Impact)", cfg::getHideWitherImpactExplosionsRaw, cfg::setHideWitherImpactExplosions);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Smoke Particles", cfg::getHideSmokeParticlesRaw, cfg::setHideSmokeParticles);

        header(widgets, contentX, contentWidth, y, "Render Optimizer");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Text Shadow", cfg::getDisableTextShadowRaw, cfg::setDisableTextShadow);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Container Text Shadow", cfg::getContainerTextShadowRaw, cfg::setContainerTextShadow);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Fog", cfg::getDisableFogRaw, cfg::setDisableFog);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Fix Crimson Isle Fog", cfg::getFixCrimsonIsleFogRaw, cfg::setFixCrimsonIsleFog);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Falling Blocks", cfg::getHideFallingBlocksRaw, cfg::setHideFallingBlocks);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Lightning", cfg::getHideLightningRaw, cfg::setHideLightning);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Recipe Book Button", cfg::getHideRecipeBookButtonRaw, cfg::setHideRecipeBookButton);

        header(widgets, contentX, contentWidth, y, "Name Tags");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Cancel Vanilla Nametags", cfg::getCancelVanillaNametagsRaw, cfg::setCancelVanillaNametags);

        // "Player Display: Hide" lives in HealthAndManaBarsTab now; the toggles keep the same ObjectHiderConfig keys.

        header(widgets, contentX, contentWidth, y, "Tweaks");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Item Cooldowns", cfg::getDisableItemCooldownsRaw, cfg::setDisableItemCooldowns);

        header(widgets, contentX, contentWidth, y, "Item Animations");

        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Eat Animation", cfg::getNoEatAnimationRaw, cfg::setNoEatAnimation);
        toggle(widgets, contentX, contentWidth, y, cfg, requestRebuild,
                "Hide Shortbow Swing", cfg::getNoShortbowSwingRaw, cfg::setNoShortbowSwing);

        // "Chat Replacements" moved to ChatHiderTab and "Hide Players" to HidePlayersTab; the keys are unchanged.

        return widgets;
    }

    static void header(List<AbstractWidget> widgets, int x, int width, int[] y, String title) {
        y[0] += 6;
        widgets.add(SectionHeaders.row(x, y[0], width, title, false));
        y[0] += 16;
    }

    /** Package-private so the sections split out of this tab (Hide Players) keep the exact same row shape instead of each re-implementing it. */
    static void toggle(List<AbstractWidget> widgets, int x, int width, int[] y, ObjectHiderConfig cfg,
                        Runnable requestRebuild, String label, BooleanSupplier get, Consumer<Boolean> set) {
        widgets.add(onOffButton(label, get, set, cfg::save, requestRebuild, x, y[0], width, 20));
        y[0] += 24;
    }

    private static Component orbRadiusText(ObjectHiderConfig cfg) {
        return Component.literal("Keep Radius: " + cfg.getKeepOrbRadius() + " blocks");
    }
}
