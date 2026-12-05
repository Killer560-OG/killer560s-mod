package com.killer560.hub.roomsim;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.lang.ref.WeakReference;
import com.killer560.hub.compat.McCompat;

/** "Change Room" on the pause screen, only while in the sim; a real server's pause screen is untouched. */
public final class SimPauseEntry {

    private static WeakReference<Screen> ownerScreen = new WeakReference<>(null);
    private static WeakReference<AbstractWidget> ownButton = new WeakReference<>(null);

    /** Vanilla's pause-menu button width. */
    private static final int WIDTH = 204;

    /** Vanilla's row spacing in that column. */
    private static final int GAP = 4;

    private SimPauseEntry() {
    }

    /** The y just under the lowest button in the center column, or near the screen bottom when there are none (F3+Esc). */
    private static int belowVanillaColumn(Screen screen, AbstractWidget own) {
        int centre = screen.width / 2;
        int bottom = -1;
        for (AbstractWidget w : Screens.getWidgets(screen)) {
            // Buttons only: a text label another mod parks at the bottom of the screen must not drag this down.
            if (w == own || w == nextButton.get() || !w.visible || !(w instanceof Button)) continue;
            if (w.getX() <= centre && centre < w.getX() + w.getWidth()) {
                bottom = Math.max(bottom, w.getY() + w.getHeight());
            }
        }
        return bottom < 0 ? screen.height - 46 : bottom + GAP;
    }

    public static void register() { ScreenEvents.AFTER_INIT.register(SimPauseEntry::onScreenInit); }

    private static void onScreenInit(Minecraft client, Screen screen, int scaledWidth, int scaledHeight) {
        if (!(screen instanceof PauseScreen)) return;
        if (SimGuest.isGuest(client)) {
            // A co-op guest has no builders: its way in is the Session page.
            Screens.getWidgets(screen).add(Button.builder(Component.literal(SESSION_LABEL),
                            btn -> McCompat.setScreen(client, new SimMultiplayerScreen(screen)))
                    .bounds(screen.width / 2 - WIDTH / 2, belowVanillaColumn(screen, null), WIDTH, 20).build());
            return;
        }
        if (!SimState.canAct(client)) return;
        if (SimHost.hosting()) guardQuit(client, screen);
        // Directly under the last vanilla button, at vanilla's width and spacing, read off the screen's own widgets.
        int width = WIDTH;
        int x = screen.width / 2 - width / 2;
        int y = belowVanillaColumn(screen, ownerScreen.get() == screen ? ownButton.get() : null);

        AbstractWidget existing = ownerScreen.get() == screen ? ownButton.get() : null;
        if (existing != null && Screens.getWidgets(screen).contains(existing)) {
            existing.setX(x);
            existing.setY(y);
            AbstractWidget next = nextButton.get();
            if (next != null && Screens.getWidgets(screen).contains(next)) {
                placeNext(screen, existing, next);
            }
            return;
        }

        // A vanilla Button so it matches the rest of the menu; in the boss sim it is "Change Phase".
        boolean inBoss = com.killer560.hub.bosssim.BossFight.phase() != com.killer560.hub.bosssim.BossFight.Phase.IDLE;
        Button button = Button.builder(
                        Component.literal(inBoss ? "Change Phase" : "Change Room"), btn -> {
                            if (inBoss) {
                                McCompat.setScreen(client, new com.killer560.hub.bosssim.BossStartScreen(screen));
                                return;
                            }
                            // Straight to the page used last (SimMenuNav remembers it); each page opens its own world,
                            // so nothing is torn down here. Load a Room before the menu was ever opened.
                            McCompat.setScreen(client, SimMenuNav.lastPage() == null
                                    ? SimMenuScreen.roomPicker(screen) : SimMenuNav.open(screen));
                        })
                .bounds(x, y, width, 20)
                .build();

        Screens.getWidgets(screen).add(button);
        ownerScreen = new WeakReference<>(screen);
        ownButton = new WeakReference<>(button);
        nextButton = new WeakReference<>(null);

        // All Rooms' next room, as /next; only while All Rooms is running.
        if (!SimRoomCycle.isActive()) return;
        Button next = Button.builder(Component.literal(NEXT_LABEL), btn -> {
                    if (SimRoomCycle.step(client, 1)) {
                        McCompat.setScreen(client, null);
                    } else {
                        btn.setMessage(Component.literal("That is the last room"));
                        btn.active = false;
                    }
                })
                .bounds(x, y + 20 + GAP, width, 20)
                .build();
        placeNext(screen, button, next);
        Screens.getWidgets(screen).add(next);
        nextButton = new WeakReference<>(next);
    }

    static final String NEXT_LABEL = "Next room (All Rooms)";

    static final String SESSION_LABEL = "Sim Session";

    /** While guests are in the room, Save and Quit asks first: leaving the world is the one path that drops them. */
    private static void guardQuit(Minecraft client, Screen screen) {
        Component label = net.minecraft.network.chat.CommonComponents.disconnectButtonLabel(true);
        var widgets = Screens.getWidgets(screen);
        for (int i = 0; i < widgets.size(); i++) {
            if (!(widgets.get(i) instanceof Button quit) || !label.equals(quit.getMessage())) continue;
            Button guarded = Button.builder(quit.getMessage(), btn -> {
                int n = SimHost.guests().size();
                if (n == 0) {
                    quit.onPress(new net.minecraft.client.input.KeyEvent(
                            com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, 0, 0));
                    return;
                }
                McCompat.setScreen(client, new net.minecraft.client.gui.screens.ConfirmScreen(ok -> {
                    McCompat.setScreen(client, screen);
                    if (ok) quit.onPress(new net.minecraft.client.input.KeyEvent(
                            com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, 0, 0));
                }, Component.literal("Leave the sim?"), Component.literal(SimMultiplayerScreen.disconnectWarning(n))));
            }).bounds(quit.getX(), quit.getY(), quit.getWidth(), quit.getHeight()).build();
            widgets.remove(i);
            widgets.add(guarded);
            return;
        }
    }

    private static WeakReference<AbstractWidget> nextButton = new WeakReference<>(null);

    /** Under Change Room when the screen is tall enough; otherwise both share its row at half width. */
    private static void placeNext(Screen screen, AbstractWidget change, AbstractWidget next) {
        int below = change.getY() + change.getHeight() + GAP;
        if (below + 20 <= screen.height - 2) {
            change.setWidth(WIDTH);
            change.setX(screen.width / 2 - WIDTH / 2);
            next.setWidth(WIDTH);
            next.setX(change.getX());
            next.setY(below);
            return;
        }
        int half = (WIDTH - GAP) / 2;
        change.setWidth(half);
        change.setX(screen.width / 2 - WIDTH / 2);
        next.setWidth(WIDTH - GAP - half);
        next.setX(change.getX() + half + GAP);
        next.setY(change.getY());
    }
}
