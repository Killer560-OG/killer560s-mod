package com.killer560.hub.auction;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.auction.screen.AuctionHouseScreen;
import com.killer560.hub.util.KeyUtil;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;

import com.killer560.hub.compat.McCompat;

/**
 * Opens the custom browser (the /ah override, the keybind, the Open button) and runs the real {@code /ah};
 * {@link AuctionHouseApi} owns the scan, {@code AuctionHouseScreen} the UI. Never buys, bids or lists: clicking a
 * listing runs Hypixel's own {@code /viewauction <uuid>}.
 */
public final class AuctionHouseFeature {

    private static boolean keyWasDown = false;

    private AuctionHouseFeature() {
    }

    public static void register() {
        AuctionConfig.getInstance();
        AuctionHouseConfig.getInstance();
        com.killer560.hub.auction.ah.AhReskin.register();
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("AuctionHouseFeature.tick", AuctionHouseFeature::tick));
        // "/bazaar sugar" and "/ah hype" typed with a Bazaar or Auction House menu open search that menu (MenuSearch.allowCommand).
        ClientSendMessageEvents.ALLOW_COMMAND.register(MenuSearch::allowCommand);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            // Real /ah is intercepted only while the browser is enabled AND the override is on; otherwise the same "/ah" goes
            // straight to Hypixel. Anything after it ("/ah rec") is always forwarded whole as Hypixel's own search: without this
            // argument node the client dispatcher rejected such lines.
            dispatcher.register(com.killer560.hub.util.CommandTreeRefresh.gated(ClientCommands.literal("ah").executes(ctx -> {
                if (shouldOverrideAh()) {
                    openDeferred();
                } else {
                    forwardToServer("ah");
                }
                return 1;
            }).then(ClientCommands.argument("args", StringArgumentType.greedyString()).executes(ctx -> {
                String line = "ah " + StringArgumentType.getString(ctx, "args");
                // An open Auction House runs the search itself; see MenuSearch.
                if (!MenuSearch.tryInMenu(line)) {
                    forwardToServer(line);
                }
                return 1;
            })), () -> AuctionConfig.getInstance().isAhEnabled()));
            // The browser opens from /ah (with Override /ah on), its key and the Items tab.
        });
    }

    private static boolean shouldOverrideAh() {
        AuctionConfig cfg = AuctionConfig.getInstance();
        return cfg.isAhEnabled() && cfg.isOverrideAhCommand();
    }

    public static void openDeferred() {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.setScreenAndShow(new AuctionHouseScreen(McCompat.screen(client))));
    }

    /**
     * Straight to Hypixel, BELOW the client dispatcher: {@code sendCommand} is intercepted by Fabric's command API and
     * handed back to the same handler (StackOverflowError). See {@link com.killer560.hub.util.ServerCommands}.
     */
    private static void forwardToServer(String command) {
        com.killer560.hub.util.ServerCommands.toServer(command);
    }

    private static void tick(Minecraft client) {
        // auctions_ended, once a minute and only while the AH was on screen in the last ten minutes.
        com.killer560.hub.auction.ah.AhMarket.tick();
        AuctionConfig cfg = AuctionConfig.getInstance();
        if (!cfg.isAhEnabled() || client.player == null) {
            keyWasDown = false;
            return;
        }
        // Start the background scan loop as soon as the feature is usable, not on first browser open;
        // ensureAutoScanStarted() is a no-op after its first call.
        AuctionHouseApi.ensureAutoScanStarted();
        int code = cfg.getOpenAhKeyCode();
        if (code == com.killer560.hub.util.KeyUtil.NONE || client.getWindow() == null) {
            keyWasDown = false;
            return;
        }
        boolean down = KeyUtil.isKeyDown(client.getWindow(), code);
        if (down && !keyWasDown && McCompat.screen(client) == null) {
            openDeferred();
        }
        keyWasDown = down;
    }
}
