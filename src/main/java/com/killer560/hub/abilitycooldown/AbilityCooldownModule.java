package com.killer560.hub.abilitycooldown;

import com.killer560.hub.gui.tab.AbilityCooldownTab;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Ability Cooldowns's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class AbilityCooldownModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        AbilityCooldownFeature.register();
        HudElementRegistry.register(new AbilityCooldownFeature.CooldownHudElement());
        com.killer560.hub.util.ReaderHooks.SOUND.add(AbilityCooldownFeature::onSoundPacket);
        com.killer560.hub.util.ReaderHooks.ACTION_BAR.add(AbilityCooldownState::onActionBar);
        ctx.config(AbilityCooldownConfig::load);
        ctx.card("HUD", AbilityCooldownTab::new);
        ctx.blurb("AbilityCooldownTab", "Real ability cooldowns.");
        ctx.tooltip("color by remaining", "Turns a countdown orange under 3s and red under 1s.");
        ctx.tooltip("max lines", "How many cooldown lines show at once, 1-12.");
        ctx.tooltip("ability cooldowns", "Detects the abilities you use and counts down their real cooldowns.");
        ctx.tooltip("text only", "Draws the cooldown list as plain colored text without the color swatch.");
        ctx.tooltip("sound detection", "Starts cooldown timers from the ability's own sound.");
        ctx.tooltip("action bar detection", "Starts cooldown timers from the ability message in the action bar.");
        ctx.tooltip("click window", "How soon after clicking an item a heard ability sound counts as yours.");
        ctx.tooltip("show when ready", "Keeps an ability on the list as READY once its cooldown ends.");
        ctx.tooltip("dungeon abilities only", "Only times abilities that matter in dungeons.");
        ctx.searchAlias("drop key", "ability cooldowns");
        ctx.tooltip("block drop on cooldown", "While the item in your hand has an ability on cooldown, the drop key (Q and Ctrl+Q) does nothing, so it is not thrown away by accident. Needs Ability Cooldowns on; in a dungeon the key stays your class ability.");
    }
}
