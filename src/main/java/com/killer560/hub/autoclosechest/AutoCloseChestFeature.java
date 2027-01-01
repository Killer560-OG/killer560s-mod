package com.killer560.hub.autoclosechest;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.cheatutils.SecretAuraFeature;
import com.killer560.hub.secrets.DungeonState;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.inventory.MenuType;

import java.util.Set;

/**
 * Auto Close Chest: a secret reward chest opens as a plain chest GUI ({@link #SECRET_CHEST_TITLES}); this cancels the
 * open-screen packet in the mixin layer so nothing flashes. Dungeons only. Cheat build only.
 */
public final class AutoCloseChestFeature {

    static final Set<String> SECRET_CHEST_TITLES = com.killer560.hub.util.ChestWindows.SECRET_TITLES;
    static final Set<MenuType<?>> SECRET_CHEST_MENU_TYPES = Set.of(
            MenuType.GENERIC_9x1, MenuType.GENERIC_9x2, MenuType.GENERIC_9x3,
            MenuType.GENERIC_9x4, MenuType.GENERIC_9x5, MenuType.GENERIC_9x6,
            MenuType.GENERIC_3x3
    );

    private AutoCloseChestFeature() {
    }

    /** Called from {@code AutoCloseChestMixin} at the HEAD of {@code ClientPacketListener#handleOpenScreen}, before the
     *  game acts on the packet. @return true if the mixin should cancel the vanilla handler (the screen never opens). */
    public static boolean shouldAutoClose(ClientboundOpenScreenPacket packet) {
        // Cheat build only. The whole body sits inside the constant so javac drops it from the legit jar.
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            return AutoCloseChestConfig.getInstance().isEnabled() && AutoCloseChestConfig.getInstance().isAuto()
                    && DungeonState.isInDungeon()
                    && SECRET_CHEST_MENU_TYPES.contains(packet.getType())
                    && SECRET_CHEST_TITLES.contains(packet.getTitle().getString().trim());
        }
        return false;
    }

    /** Sends the close-container packet the server would get had the player opened then closed the chest himself. Empty in a legit jar. */
    public static void autoClose(ClientboundOpenScreenPacket packet) {
        if (BuildVariant.CHEAT_FEATURES_ENABLED) {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) {
                return;
            }
            var connection = client.player.connection;
            // This runs on the network thread, whose sends pass the ones the client thread has queued: the close would reach
            // the server ahead of the input that let the sneak go (GrimAC MultiActionsD).
            client.execute(() -> connection.send(new ServerboundContainerClosePacket(packet.getContainerId())));
            // The chest opened for him, though nobody will see its window: Secret Aura (and Auto Secret's wait on it)
            // takes that as the click having worked.
            SecretAuraFeature.noteWindowOpened();
        }
    }
}
