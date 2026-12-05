package com.killer560.hub.relay;

import com.google.gson.JsonElement;

import java.util.List;

/** Callbacks from {@link RelayClient}, all on the relay's worker thread: hop to the client thread before touching the game. */
public interface RelayListener {

    /** {@code from} is stamped by the relay from the sender's verified token. */
    default void onChat(String from, String message) {
    }

    /** {@code event} is "join" or "leave"; {@code online} is the full member list. */
    default void onPresence(String event, String name, List<String> online) {
    }

    default void onData(String from, String key, JsonElement value) {
    }

    default void onConnected(String room, List<String> online) {
    }

    default void onDisconnected(String reason) {
    }
}
