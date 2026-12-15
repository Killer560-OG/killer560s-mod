package com.killer560.hub.bazaar;

import com.killer560.hub.auction.AuctionConfig;
import com.killer560.hub.auction.BazaarApi;
import com.killer560.hub.auction.BazaarOrders;
import com.killer560.hub.auction.BoosterCookie;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.util.KeyUtil;
import com.killer560.hub.util.ModChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

/**
 * The Bazaar: one screen for browsing (the public Bazaar API, {@link BazaarView}) and for Hypixel's real Bazaar menus (reskinned into it, {@link BazaarReskin}).
 * {@code /killer560bz} opens it without a menu only with an active Booster Cookie ({@link BoosterCookie}); {@code /bz} is always Hypixel's own command, forwarded through {@link com.killer560.hub.util.ServerCommands#toServer}, never {@code sendCommand} (it would be handed back to us).
 */
public final class BazaarFeature {

    private static boolean keyWasDown = false;

    private BazaarFeature() {
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("BazaarFeature.tick", BazaarFeature::tick));
        BazaarReskin.register();
        BazaarHud.register();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            // /killer560bz is not registered; the keybind and the settings buttons open the screen without a menu.
             // /bz is always Hypixel's own command; bare or with arguments the line is forwarded whole (without the argument node the client dispatcher rejected argued lines).
            dispatcher.register(com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("bz").executes(ctx -> {
                forwardToServer("bz");
                return 1;
            }).then(ClientCommands.argument("args", StringArgumentType.greedyString()).executes(ctx -> {
                String line = "bz " + StringArgumentType.getString(ctx, "args");
                if (!com.killer560.hub.auction.MenuSearch.tryInMenu(line)) {
                    forwardToServer(line);
                }
                return 1;
            })), () -> AuctionConfig.getInstance().isBazaarEnabled()));
        });
    }

    private static void forwardToServer(String command) {
        com.killer560.hub.util.ServerCommands.toServer(command);
    }

    /**
     * /killer560bz, the keybind and the settings buttons: the screen without a menu is the "remote Bazaar" a Booster Cookie grants, so it opens only while the Cookie Buff is active.
     * Without one, chat says so and points at the Bazaar NPC.
     */
    public static void openOrExplain() {
        if (!AuctionConfig.getInstance().isBazaarEnabled()) {
            ModChat.send("Bazaar", ModChat.bad("Turn on the Bazaar Browser in the Items tab first."));
            return;
        }
        BoosterCookie.State cookie = BoosterCookie.state(Minecraft.getInstance());
        if (cookie != BoosterCookie.State.ACTIVE) {
            ModChat.send("Bazaar", ModChat.bad(cookie == BoosterCookie.State.INACTIVE
                    ? "You need an active Booster Cookie to use the Bazaar remotely."
                    : "Couldn't find an active Cookie Buff in your tab list, so the remote Bazaar stays closed."),
                    ModChat.dim(" Walk to the Bazaar NPC instead - its menu opens in this look."));
            return;
        }
        openDeferred();
    }

    public static void openDeferred() {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.setScreenAndShow(new BazaarScreen(McCompat.screen(client))));
    }

    private static void tick(Minecraft client) {
        BazaarFollowUp.tick();
        AuctionConfig cfg = AuctionConfig.getInstance();
        if (!cfg.isBazaarEnabled() || client.player == null) {
            keyWasDown = false;
            return;
        }
        // Rescans the AH and Bazaar fairly often by default.
        BazaarApi.ensureAutoStarted();
        if (cfg.isTrackBazaarOrders()) {
            BazaarOrders.tick(client);
        }
        int code = cfg.getOpenBazaarKeyCode();
        if (code == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            keyWasDown = false;
            return;
        }
        boolean down = KeyUtil.isKeyDown(client.getWindow(), code);
        if (down && !keyWasDown && McCompat.screen(client) == null) {
            openOrExplain();
        }
        keyWasDown = down;
    }
}
