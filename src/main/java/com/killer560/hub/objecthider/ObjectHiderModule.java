package com.killer560.hub.objecthider;

import com.killer560.hub.gui.tab.HidePlayersTab;
import com.killer560.hub.gui.tab.ObjectHiderTab;
import com.killer560.hub.modules.ModModule;
import com.killer560.hub.modules.ModuleContext;

/** Object Hider's registration point: its feature, HUD element, config reload, menu card and texts. */
public final class ObjectHiderModule implements ModModule {

    @Override
    public void register(ModuleContext ctx) {
        ObjectHiderConfig.hidesEntity = ObjectHiderFeature::shouldHideEntity;
        ObjectHiderFeature.register();
        ctx.card("HUD", ObjectHiderTab::new);
        ctx.card("HUD", HidePlayersTab::new);
        ctx.blurb("HidePlayersTab", "Hides other players by rule.");
        ctx.blurb("ObjectHiderTab", "Hides screen and world clutter.");
        ctx.tooltip("keep radius", "How close an orb must be to stay visible, 1-20 blocks.");
        ctx.tooltip("hide fog", "Draws no fog at all, so far terrain stays clear. Only changes how the game draws; nothing is sent.");
        ctx.tooltip("hide glow outlines", "Removes the glow outline the game draws around glowing mobs and players, and Thorn ESP's glow. Dungeon Mob Highlight's glow still shows.");
        ctx.tooltip("hide falling blocks", "Hides falling blocks such as sand and gravel.");
        ctx.tooltip("hide soulweaver skulls", "Stops the skulls spawned by Soulweaver Gloves from rendering.");
        ctx.tooltip("f3/m3 keep guardians", "Keeps guardians visible on F3/M3 while you sneak, even with Clean End on.");
        ctx.tooltip("wither shield hearts", "Hides the heart particles from Wither Shield healing.");
        ctx.tooltip("explosions (wither impact)", "Hides the explosion effect of Wither Impact.");
        ctx.tooltip("fix crimson isle fog", "Draws no fog on the Crimson Isle while you have Night Vision.");
        ctx.tooltip("container text shadow", "Turns off the shadow behind text in containers.");
        ctx.tooltip("dying dragons", "Hides M7 dragons once they start dying so P5 stays readable.");
        ctx.tooltip("hide shortbow swing", "Stops the shortbow's swing animation.");
        ctx.tooltip("hide blindness effect", "Removes the blindness effect so P3 blind doesn't black out your screen.");
        ctx.tooltip("block break particles", "Hides the block-crack particles from breaking or hitting blocks.");
        ctx.tooltip("grounded arrows", "Stops arrows stuck in blocks from rendering.");
        ctx.tooltip("healer fairy", "Stops the healer's floating fairy model from rendering.");
        ctx.tooltip("cancel vanilla nametags", "Stops Minecraft drawing its own nametags.");
        ctx.tooltip("smoke particles", "Hides vanilla smoke particles.");
        ctx.tooltip("witherborn wither", "Hides the small wither a full F7 armor set (Witherborn) spawns, and its smoke and swirl particles.");
        ctx.tooltip("hide lightning", "Hides lightning bolts.");
        ctx.tooltip("death animations", "Hides mobs the moment they die instead of playing the death animation.");
        ctx.tooltip("archer passive", "Hides the spinning bone meal items the archer passive drops.");
        ctx.tooltip("hide eat animation", "Stops the eating animation.");
        ctx.tooltip("arrow particles", "Hides the particles arrows make: the crit trail, the tipped-arrow swirl and the bubbles in water.");
        ctx.tooltip("wither king model", "Hides the Wither King's model and witch particles in the M7 arena.");
        ctx.tooltip("hide item cooldowns", "Stops the cooldown overlay on items.");
        ctx.tooltip("power orbs", "Stops dungeon support orbs from rendering.");
        ctx.tooltip("hide players", "Hides other players' models. Render only; nothing is sent to the server.");
        ctx.tooltip("hide dead nametags", "Also hides the nametag above a mob that has just died.");
        ctx.tooltip("boss damage splash", "Hides the floating damage numbers in the boss room.");
        ctx.tooltip("keep nearby orbs", "Keeps orbs within the radius below visible.");
        ctx.tooltip("clean end", "Hides every mob, player and particle after the boss dies until the chests spawn.");
        ctx.tooltip("hide fire overlay", "Hides the full-screen fire effect while you are burning.");
        ctx.tooltip("hide text shadow", "Turns off the shadow behind text.");
        ctx.tooltip("object hider", "Hides clutter such as fairies, support orbs, particles and dying dragons.");
        ctx.tooltip("wither cloak creepers", "Hides the invisible charged creepers Wither Cloak spawns.");
    }
}
