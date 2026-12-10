package com.killer560.hub;

import com.google.gson.JsonObject;
import com.killer560.hub.modchat.ModChatFeature;
import com.killer560.hub.relay.HypixelLocation;
import com.killer560.hub.relay.RelayClient;
import com.killer560.hub.relay.RelayTap;

/** Sets the social library's hooks from the features that answer them (docs/MODULES.md, "Social library"). */
final class LegacySocialHooks {

    private LegacySocialHooks() {
    }

    static void install() {
        RelayClient.modUsers = mods -> {
            com.killer560.hub.modusers.ModUsers.onWelcome(mods);
            com.killer560.hub.modusers.ModUsers.announce();
        };
        RelayClient.modPresence = (name, shared) -> com.killer560.hub.modusers.ModUsers.onPresence(name, shared);
        RelayClient.uuidData = (from, uuid, key, value) -> {
            if (!com.killer560.hub.spotify.RemoteSongs.KEY.equals(key)) {
                return false;
            }
            com.killer560.hub.spotify.RemoteSongs.onRelayData(from, uuid, value);
            return true;
        };
        RelayTap.hello = () -> {
            com.killer560.hub.modusers.ModUserConfig cfg = com.killer560.hub.modusers.ModUserConfig.getInstance();
            JsonObject hello = new JsonObject();
            hello.addProperty("type", "hello");
            hello.addProperty("variant", com.killer560.hub.modusers.ModUserConfig.ownVariant());
            hello.addProperty("share", cfg.isShare());
            hello.addProperty("shareAs", cfg.getShareAs());
            return hello;
        };
        RelayTap.lobbyEvent = (event, name) -> {
            if ("welcome".equals(event) || "join".equals(event)) {
                com.killer560.hub.spotify.SongShare.resendSoon();
            } else if ("leave".equals(event) && !RelayTap.stillHere(name)) {
                com.killer560.hub.spotify.RemoteSongs.forget(name);
            }
        };
        HypixelLocation.simGuest = com.killer560.hub.dungeon.SimHooks::isGuest;
        ModChatFeature.partyRoomData = () -> com.killer560.hub.melody.MelodyHudConfig.getInstance().isShareProgress()
                || com.killer560.hub.autoclear.ClearHooks.partyLoopOn.getAsBoolean();
        ModChatFeature.songs = () -> {
            com.killer560.hub.spotify.SongShareConfig tag = com.killer560.hub.spotify.SongShareConfig.getInstance();
            return tag.isShareSong() || tag.isShowOthers();
        };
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
