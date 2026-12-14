package com.killer560.hub.compat;

import java.util.List;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.TeamColor;

/**
 * Everything that moved between Minecraft versions. Keep the two copies identical in signature: a method in one and
 * not the other breaks the compile on the other version.
 */
public final class McCompat {

    private McCompat() {
    }

    // The screen lives on Minecraft.gui. Minecraft.setScreenAndShow also forces a frame render: never use it as setScreen.

    /** The screen that is open, or null for none. */
    public static Screen screen(Minecraft client) {
        return client.gui.screen();
    }

    /** Opens a screen, or closes the current one when given null. */
    public static void setScreen(Minecraft client, Screen screen) {
        client.gui.setScreen(screen);
    }

    /** Whether a screen is open at all. */
    public static boolean hasScreen(Minecraft client) {
        return client.gui.screen() != null;
    }

    // The in-game overlay is Minecraft.gui.hud (there is no Minecraft.hud); Gui keeps only the screen stack.

    /** Sets the big title line. */
    public static void setTitle(Minecraft client, Component title) {
        com.killer560.hub.util.TitleWrap.own(title, false);
        client.gui.hud.setTitle(title);
    }

    /** Sets the line under the title. */
    public static void setSubtitle(Minecraft client, Component subtitle) {
        com.killer560.hub.util.TitleWrap.own(subtitle, true);
        client.gui.hud.setSubtitle(subtitle);
    }

    /** Sets the title's fade-in, hold and fade-out, in ticks. */
    public static void setTimes(Minecraft client, int fadeIn, int stay, int fadeOut) {
        client.gui.hud.setTimes(fadeIn, stay, fadeOut);
    }

    /** The chat component, for adding a client-side line or a history entry. */
    public static ChatComponent chat(Minecraft client) {
        return client.gui.hud.getChat();
    }

    /** The boss-bar overlay. */
    public static net.minecraft.client.gui.components.BossHealthOverlay bossOverlay(Minecraft client) {
        return client.gui.hud.getBossOverlay();
    }

    /** The tab-list overlay. */
    public static PlayerTabOverlay tabList(Minecraft client) {
        return client.gui.hud.getTabList();
    }

    /** Vanilla's end-of-background hook, so subtitles still show behind a custom screen background. */
    public static void extractDeferredSubtitles(Minecraft client) {
        client.gui.hud.extractDeferredSubtitles();
    }

    /** Whether the player has hidden the HUD (F1). */
    public static boolean hudHidden(Minecraft client) {
        return client.gui.hud.isHidden();
    }

    /** The sidebar slot a team's color maps to, or null when the team has no color. */
    public static DisplaySlot teamDisplaySlot(PlayerTeam team) {
        return team.getColor().map(TeamColor::displaySlot).orElse(null);
    }

    /** Always empty: there is no {@code ChatFormatting.getColor()} to check the table against. */
    public static List<String> verifyChatColors() {
        return List.of();
    }

    // Monitor is a record here; Window.getX()/getY() are unchanged.

    /** The monitor's current video mode. */
    public static VideoMode currentMode(Monitor monitor) {
        return monitor.currentMode();
    }

    /** The monitor's left edge in virtual-desktop coordinates. */
    public static int monitorX(Monitor monitor) {
        return monitor.x();
    }

    /** The monitor's top edge in virtual-desktop coordinates. */
    public static int monitorY(Monitor monitor) {
        return monitor.y();
    }

    /** A UserApiService for an access token, built as Minecraft's constructor builds its own; a swap is never offline, hence {@code true}. */
    public static com.mojang.authlib.minecraft.UserApiService createUserApiService(Minecraft client, String accessToken)
            throws Exception {
        return com.mojang.authlib.services.MinecraftServicesDiscoveryService.create(client.getProxy(), true)
                .createUserApiService(accessToken);
    }

    /** The swing for a LEFT click the mod sends (dig START/ABORT, attack, air click): animates, then sends the punch packet, as vanilla's startAttack does. */
    public static void swingAttack(net.minecraft.world.entity.player.Player player) {
        player.swing(net.minecraft.world.InteractionHand.MAIN_HAND,
                player.getItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND).getAttackAnimation(), false);
        if (player instanceof net.minecraft.client.player.LocalPlayer local) {
            local.connection.send(net.minecraft.network.protocol.game.ServerboundPunchPacket.INSTANCE);
        }
    }

    /** The swing for a RIGHT click the mod sends: animation only, no packet, as vanilla's startUseItem. */
    public static void swingUse(net.minecraft.world.entity.player.Player player) {
        player.swing(net.minecraft.world.InteractionHand.MAIN_HAND,
                player.getItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND).getInteractAnimation(), false);
    }

    /** True for the title screen's Friends icon button. */
    public static boolean isFriendsButton(net.minecraft.client.gui.components.AbstractWidget w) {
        return w instanceof net.minecraft.client.gui.components.FriendsButton;
    }

    /**
     * Sends what the local player's tick would send after movement (input, sprint, position). On 26.3 LocalPlayer.tick no
     * longer sends it, so a caller running the tick by hand (Blink's shot) calls this right after player.tick().
     */
    public static void sendPlayerChanges(net.minecraft.client.player.LocalPlayer player) {
        player.sendChanges();
    }

    /** The game's built-in resources alone (no resource pack, no mod); never close it. */
    public static net.minecraft.server.packs.resources.ResourceManager vanillaResources(Minecraft client) {
        return client.getVanillaPackResources().asResourceManager();
    }
}
