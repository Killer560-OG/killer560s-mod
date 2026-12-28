package com.killer560.hub;

import com.google.gson.JsonObject;
import com.killer560.hub.modchat.ModChatFeature;
import com.killer560.hub.relay.HypixelLocation;
import com.killer560.hub.relay.RelayClient;
import com.killer560.hub.relay.RelayTap;

/** Sets the social library's hooks from the features that answer them (docs/MODULES.md, "Social library"). */
final class FeatureSocialHooks {

    private FeatureSocialHooks() {
    }

    static void install() {
        if (com.killer560.hub.modules.Modules.installed("modusers")) RelayClient.modUsers = mods -> {
            com.killer560.hub.modusers.ModUsers.onWelcome(mods);
            com.killer560.hub.modusers.ModUsers.announce();
        };
        if (com.killer560.hub.modules.Modules.installed("modusers")) {
            RelayClient.modPresence = (name, shared) -> com.killer560.hub.modusers.ModUsers.onPresence(name, shared);
            RelayTap.modUsers = com.killer560.hub.modusers.ModUsers::onLobbyWelcome;
            RelayTap.modPresence = com.killer560.hub.modusers.ModUsers::onLobbyPresence;
            ModChatFeature.modTag = () -> {
                com.killer560.hub.modusers.ModUserConfig cfg = com.killer560.hub.modusers.ModUserConfig.getInstance();
                return cfg.isSeeOthers() || cfg.isShare();
            };
        }
        if (com.killer560.hub.modules.Modules.installed("spotify")) RelayClient.uuidData = (from, uuid, key, value) -> {
            if (!com.killer560.hub.spotify.RemoteSongs.KEY.equals(key)) {
                return false;
            }
            com.killer560.hub.spotify.RemoteSongs.onRelayData(from, uuid, value);
            return true;
        };
        if (com.killer560.hub.modules.Modules.installed("modusers")) RelayTap.hello = () -> {
            com.killer560.hub.modusers.ModUserConfig cfg = com.killer560.hub.modusers.ModUserConfig.getInstance();
            JsonObject hello = new JsonObject();
            hello.addProperty("type", "hello");
            hello.addProperty("variant", cfg.helloVariant());
            hello.addProperty("share", cfg.isShare());
            hello.addProperty("shareAs", cfg.getShareAs());
            return hello;
        };
        if (com.killer560.hub.modules.Modules.installed("spotify")) RelayTap.lobbyEvent = (event, name) -> {
            if ("welcome".equals(event) || "join".equals(event)) {
                com.killer560.hub.spotify.SongShare.resendSoon();
            } else if ("leave".equals(event) && !RelayTap.stillHere(name)) {
                com.killer560.hub.spotify.RemoteSongs.forget(name);
            }
        };
        // Without Translate a generated line goes out as written.
        com.killer560.hub.util.OutgoingChat.generated = (message, commandWord) -> {
            if (message == null || message.isBlank()) {
                return;
            }
            if ("kc".equalsIgnoreCase(commandWord)) {
                com.killer560.hub.modchat.ModChatChannel.sendLine(message);
                return;
            }
            String text = com.killer560.hub.util.OutgoingChat.chatSafe(message,
                    commandWord == null ? "" : "/" + commandWord + " ");
            if (text.isEmpty()) {
                return;
            }
            if (commandWord == null) {
                com.killer560.hub.util.OutgoingChat.chat(text);
            } else {
                com.killer560.hub.util.OutgoingChat.command(commandWord + " " + text);
            }
        };
        HypixelLocation.simGuest = com.killer560.hub.dungeon.SimHooks::isGuest;
        ModChatFeature.partyRoomData = () -> com.killer560.hub.modules.Modules.installed("melody")
                && com.killer560.hub.melody.MelodyHudConfig.getInstance().isShareProgress()
                || com.killer560.hub.modules.Modules.installed("lib-auto") && com.killer560.hub.autoclear.ClearHooks.partyLoopOn.getAsBoolean();
        if (com.killer560.hub.modules.Modules.installed("spotify")) ModChatFeature.songs = () -> {
            com.killer560.hub.spotify.SongShareConfig tag = com.killer560.hub.spotify.SongShareConfig.getInstance();
            return tag.isShareSong() || tag.isShowOthers();
        };
        if (com.killer560.hub.modules.Modules.installed("cosmetics")) ModChatFeature.hiddenLine = com.killer560.hub.supporters.SlurFilter::isBlockedLine;
        ModChatFeature.lineListeners = (from, message) -> {
            if (com.killer560.hub.modules.Modules.installed("partycommands")) {
                com.killer560.hub.partycommands.PartyCommandsFeature.onModChat(from, message);
            }
            if (com.killer560.hub.modules.Modules.installed("automeow")) {
                com.killer560.hub.automeow.AutoMeowFeature.onModChat(from, message);
            }
        };
    }
}
