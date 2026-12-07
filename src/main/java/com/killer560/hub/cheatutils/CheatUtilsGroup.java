package com.killer560.hub.cheatutils;

import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Cheat Utils members that are their own modules: their ticks and chat run inside the group's listeners. */
public final class CheatUtilsGroup {

    private static final List<Consumer<Minecraft>> START = new ArrayList<>();
    private static final List<Consumer<Minecraft>> END = new ArrayList<>();
    private static final List<Consumer<String>> CHAT = new ArrayList<>();

    private CheatUtilsGroup() {
    }

    /** The start tick runs right after Secret Aura's, so the order of the tick's interactions stays. */
    public static void join(Consumer<Minecraft> startTick, Consumer<Minecraft> endTick, Consumer<String> chat) {
        if (startTick != null) {
            START.add(startTick);
        }
        if (endTick != null) {
            END.add(endTick);
        }
        if (chat != null) {
            CHAT.add(chat);
        }
    }

    static void start(Minecraft client) {
        for (int i = 0; i < START.size(); i++) {
            START.get(i).accept(client);
        }
    }

    static void end(Minecraft client) {
        for (int i = 0; i < END.size(); i++) {
            END.get(i).accept(client);
        }
    }

    static void chat(String plain) {
        for (int i = 0; i < CHAT.size(); i++) {
            CHAT.get(i).accept(plain);
        }
    }
}
