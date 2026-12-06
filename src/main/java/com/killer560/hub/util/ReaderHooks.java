package com.killer560.hub.util;

import net.minecraft.network.protocol.game.ClientboundSoundPacket;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Optional features that read the server's action bar and sound packets add themselves here; the packet bridges run the lists. */
public final class ReaderHooks {

    public static final List<Consumer<String>> ACTION_BAR = new CopyOnWriteArrayList<>();
    public static final List<Consumer<ClientboundSoundPacket>> SOUND = new CopyOnWriteArrayList<>();

    private ReaderHooks() {
    }
}
