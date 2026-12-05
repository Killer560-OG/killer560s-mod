package com.killer560.hub.miningqol;

import com.killer560.hub.compat.McCompat;
import com.killer560.hub.compat.McInput;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.util.MouseButtons;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import org.slf4j.Logger;

/**
 * Resume Held Break After Menus (Mining, default ON): a menu the SERVER opens mid-dig (the "Commissions" container)
 * releases every key mapping, so the attack key stays up after it closes although the button is held. When such a screen
 * closes with the left button STILL physically down, this sets the key down again, clears missTime and, aimed at a block,
 * counts the press with {@code KeyMapping.click} as the button's own press does. Aimed at a mob only the key goes down.
 * Released during the menu: nothing happens. Mining islands only.
 */
public final class HeldBreakResume {

    private static final Logger LOGGER = ModLog.get("killer560smod-miningqol");

    private static boolean wasKeyDown = false;
    private static boolean hadScreen = false;
    /** A screen opened while the attack key was held and the button has stayed down since. */
    private static boolean armed = false;
    private static int resumes = 0;
    private static volatile boolean trustTrackedForTest = false;

    private HeldBreakResume() {
    }

    private static int directionDrops = 0;
    /** Testkit: treat the connection as Hypixel for {@link #dropOnHypixel}. */
    public static volatile boolean forceHypixelForTest = false;

    /** On Hypixel the dig's CHANGE_DESTROY_DIRECTION is not sent (MiningSendTapMixin cancels it): both real stalls began
     *  with it and Hypixel then dropped the dig. */
    public static boolean dropOnHypixel(Packet<?> packet) {
        if (!(packet instanceof ServerboundPlayerActionPacket p) || !"CHANGE_DESTROY_DIRECTION".equals(p.getAction().name())) {
            return false;
        }
        net.minecraft.client.multiplayer.ServerData server = Minecraft.getInstance().getCurrentServer();
        boolean hypixel = forceHypixelForTest || server != null && server.ip != null
                && server.ip.toLowerCase(java.util.Locale.ROOT).contains("hypixel.net");
        if (!hypixel) return false;
        if (directionDrops++ == 0) {
            LOGGER.info("[HeldBreak] not sending CHANGE_DESTROY_DIRECTION on Hypixel (it reset his digs)");
        }
        return true;
    }

    public static int directionDrops() { return directionDrops; }

    static void tick(Minecraft client) {
        Screen screen = McCompat.screen(client);
        boolean keyDown = client.options.keyAttack.isDown();
        boolean button = buttonDown(client);
        if (screen != null && !hadScreen && wasKeyDown) {
            armed = true;
        }
        if (armed && !button) {
            armed = false; // let go during the menu: his release stands
        }
        if (screen == null && hadScreen && armed) {
            armed = false;
            tryResume(client);
            keyDown = client.options.keyAttack.isDown();
        }
        hadScreen = screen != null;
        wasKeyDown = keyDown;
    }

    private static void tryResume(Minecraft client) {
        MiningQolConfig cfg = MiningQolConfig.getInstance();
        if (!cfg.isResumeHeldBreak() || client.player == null || client.level == null || !MiningState.onMiningIsland()
                || !client.isWindowActive() || !client.mouseHandler.isMouseGrabbed()
                || client.options.keyAttack.isDown() || !buttonDown(client)) {
            return;
        }
        var left = McInput.storedButtonInput(0);
        if (!client.options.keyAttack.matches(left)) {
            return; // attack is on another button: not this case
        }
        if (client.missTime >= 10000) {
            client.missTime = 0;
        }
        KeyMapping.set(left, true);
        // And the press itself when he aims at a block. The close tick's continueAttack(false) sent ABORT_DESTROY_BLOCK and
        // sameDestroyTarget ignores isDestroying, so the held key alone would dig on the client only. The click goes through
        // vanilla's startAttack next tick (START_DESTROY_BLOCK and a swing); not on an entity, which a held button never hits.
        if (client.hitResult != null && client.hitResult.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK) {
            KeyMapping.click(left);
        }
        resumes++;
        LOGGER.info("[AttackHold] menu closed with left click still held: break resumed");
    }

    private static boolean buttonDown(Minecraft client) {
        if (!MouseButtons.isDown(0)) return false;
        return trustTrackedForTest || McInput.isStoredButtonDown(client.getWindow(), 0);
    }


    public static int resumes() { return resumes; }

    /** The testkit's button events reach MouseButtons but not the platform's button state: trust the events alone. */
    public static void trustTrackedButtonForTest(boolean on) { trustTrackedForTest = on; }
}
