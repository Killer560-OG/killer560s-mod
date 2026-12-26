package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.livemap.LiveMapConfig;
import com.killer560.hub.util.KeyUtil;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Interactive Map - the full-screen map opened with a key. Room/door colors and checkmarks are shared with the HUD map ({@link LiveMapTab});
 * only what is specific to this screen is here. <b>Cheat build only</b>: clicking a room teleports and can start the secret route, so the tab
 * is added behind {@code BuildVariant.CHEAT_FEATURES_ENABLED} with the red title. Worker count: {@code EtherwarpPathfinder.threadsFor}.
 */
public class InteractiveMapTab extends BaseTab implements KeyCaptureTab {

    private enum KeyTarget { OPEN, START, LOCKED_DOOR, GO_SECRET }

    private KeyTarget capturing = null;

    public InteractiveMapTab() {
        super("Interactive Map");
    }

    /** Only added to its category behind {@code BuildVariant.CHEAT_FEATURES_ENABLED} - red title. */
    @Override
    public boolean isCheatOnly() {
        return true;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        if (!com.killer560.hub.BuildVariant.CHEAT_FEATURES_ENABLED) {
            return widgets;
        }
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        int gap = 8;
        int colW = (contentWidth - gap) / 2;
        int colB = contentX + colW + gap;
        int y = contentY;

        widgets.add(SettingsButtonWidget.builder(LiveMapTab.onOff("Interactive Map", cfg.isInteractiveMapEnabledRaw()), btn -> {
                    cfg.setInteractiveMapEnabled(!cfg.isInteractiveMapEnabledRaw());
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, contentWidth, 20).build());
        y += 24;
        if (cfg.isInteractiveMapEnabledRaw() || isSearchScan()) {
            // The room-labels option sits at the top, next to the Open Key.
            widgets.add(keyButton("Open Key", KeyTarget.OPEN, cfg.getOpenKeyCode(), contentX, y, colW));
            // The SAME setting as the Dungeon Map tab's Room Labels: changing it here changes the HUD map, and the other way round.
            widgets.add(onOffButton("Room Labels", cfg::isRoomLabelsOn, cfg::setRoomLabelsOn, cfg::save, requestRebuild,
                    colB, y, colW, 18));
            y += 20;
            if (cfg.isRoomLabelsOn() || isSearchScan()) {
                widgets.add(LiveMapTab.cycle("Label Style", LiveMapConfig.ROOM_LABEL_STYLES, cfg::getRoomLabelStyle,
                        cfg::setRoomLabelStyle, cfg, colB, y, colW));
            }
            widgets.add(SettingsButtonWidget.cycling(mapModeText(cfg), (btn, dir) -> {
                        cfg.setCloseOnRepress(!cfg.isCloseOnRepress());
                        cfg.save();
                        btn.setMessage(mapModeText(cfg));
                    }).bounds(contentX, y, colW, 18).build());
            y += 20;
            widgets.add(LiveMapTab.slider("Map Scale", cfg::getMapScale, v -> cfg.setMapScale((float) v), 1, 10, "",
                    cfg, contentX, y, colW));
            widgets.add(LiveMapTab.cycle("Player Names", LiveMapConfig.PLAYER_NAME_MODES, cfg::getPlayerNames,
                    cfg::setPlayerNames, cfg, colB, y, colW));
            y += 20;
            widgets.add(LiveMapTab.toggle("Class Colors", cfg::isClassBorderColour, cfg::setClassBorderColour,
                    cfg, contentX, y, colW));
            widgets.add(LiveMapTab.toggle("Extra Info", cfg::isShowExtraInfo, cfg::setShowExtraInfo,
                    cfg, colB, y, colW));
            y += 24;

            // ---------------------------------------------------------------- automation: no on/off of its own; it runs whenever Interactive Map is on.
            widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Automation", true));
            y += 16;
            // The start and locked-door binds take a mouse button too (see supportsMouseCapture()/onMouseCaptured below).
            widgets.add(keyButton("Start Key", KeyTarget.START, cfg.getStartKeyCode(), contentX, y, colW));
            widgets.add(keyButton("Locked Door Key", KeyTarget.LOCKED_DOOR, cfg.getLockedDoorKeyCode(), colB, y, colW));
            y += 20;
            // A third bind for go to a room and secret it, and a double-press toggle beside it: the same action reached two ways.
            widgets.add(keyButton("Go + Secret Key", KeyTarget.GO_SECRET, cfg.getGoSecretKeyCode(), contentX, y, colW));
            widgets.add(LiveMapTab.toggle("Double-Press Secrets", cfg::isMapDoublePressStartNode,
                    cfg::setMapDoublePressStartNode, cfg, colB, y, colW));
            y += 20;
            widgets.add(LiveMapTab.toggle("Face Door on Arrival", cfg::isFaceDoorOnArrival, cfg::setFaceDoorOnArrival,
                    cfg, contentX, y, colW));
            widgets.add(LiveMapTab.toggle("Keep Chunks Loaded", cfg::isKeepChunksLoadedRaw, cfg::setKeepChunksLoaded,
                    cfg, colB, y, colW));
            y += 20;
            // No Path Threads setting: the search sizes its own worker count off the room path (EtherwarpPathfinder.threadsFor),
            // so Path Timeout takes the full row.
            widgets.add(LiveMapTab.slider("Path Timeout", () -> cfg.getTimeoutMs() / 1000.0,
                    v -> cfg.setTimeoutMs((int) Math.round(v * 10) * 100), 0.2, 1.0, " s", cfg, contentX, y, colW));
            // Ticks per etherwarp: 1 is a hop every tick.
            widgets.add(LiveMapTab.slider("Ticks Between Etherwarps", cfg::getEtherwarpTickGap,
                    v -> cfg.setEtherwarpTickGap((int) Math.round(v)), LiveMapConfig.MIN_ETHERWARP_TICK_GAP,
                    LiveMapConfig.MAX_ETHERWARP_TICK_GAP, " ticks", cfg, colB, y, colW));
            y += 20;
            // Double-press a room to path to its start node and start secreting; a press on another room mid-path re-targets.
            // Both halves are toggles because each changes what an ordinary press did.
            widgets.add(LiveMapTab.toggle("Retarget Mid-Path", cfg::isMapRetargetMidPath, cfg::setMapRetargetMidPath,
                    cfg, contentX, y, colW));
            // Shown whether or not Double-Press Secrets is on: the window is also what stops two quick presses
            // on the same room from reading as two separate goals, so it is never dead weight.
            widgets.add(LiveMapTab.slider("Double-Press Window", cfg::getMapDoublePressMs,
                    v -> cfg.setMapDoublePressMs((int) (Math.round(v / 50.0) * 50)), 150, 1000, " ms",
                    cfg, colB, y, colW));
            y += 24;

            widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Etherwarp Path", true));
            y += 16;
            widgets.add(LiveMapTab.toggle("Show Etherwarp Path", cfg::isShowEtherwarpPathRaw, cfg::setShowEtherwarpPath,
                    cfg, contentX, y, contentWidth));
            y += 24;
        }

        com.killer560.hub.gui.ScreenThemes.append(widgets, com.killer560.hub.livemap.InteractiveMapScreen.THEME_ID,
                contentX, contentWidth, y);
        dependents(widgets, requestRebuild, "Interactive Map", "*");
        return widgets;
    }

    private AbstractWidget keyButton(String label, KeyTarget target, int code, int x, int y, int w) {
        Component text = capturing == target ? Component.literal(label + ": Press any key...") : keyText(label, code);
        return SettingsButtonWidget.builder(text, btn -> {
                    capturing = target;
                    btn.setMessage(Component.literal(label + ": Press any key..."));
                }).bounds(x, y, w, 18).build();
    }

    /** Like {@link LiveMapTab#keyText}, but through {@link KeyUtil#bindDisplayName} so a mouse-button code (negative, see
     *  {@link KeyUtil#MOUSE_CODE_BASE}) shows "Left Button"/"Right Button"/... instead of "Not Set". */
    private static Component keyText(String label, int code) {
        return Component.literal(label + ": §b" + KeyUtil.bindDisplayName(code));
    }

    private static Component mapModeText(LiveMapConfig cfg) {
        // Hold/Toggle: the open key is held to keep the map open, or pressed once to open it and again to close it.
        return Component.literal("Map Mode: " + (cfg.isCloseOnRepress() ? "Toggle" : "Hold"));
    }

    @Override
    public boolean isListeningForKey() {
        return capturing != null;
    }

    @Override
    public void cancelKeyCapture() {
        capturing = null;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        LiveMapConfig cfg = LiveMapConfig.getInstance();
        int code = keyCode == com.killer560.hub.util.Keys.ESCAPE ? KeyUtil.NONE : keyCode;
        applyCapture(cfg, code);
    }

    /** Open/Start/Locked Door/Blood Rush keys all go through the same capture, so mouse buttons are accepted in this one place. */
    @Override
    public boolean supportsMouseCapture() {
        return true;
    }

    @Override
    public void onMouseCaptured(int button) {
        applyCapture(LiveMapConfig.getInstance(), KeyUtil.codeForMouseButton(button));
    }

    private void applyCapture(LiveMapConfig cfg, int code) {
        if (capturing != null) {
            switch (capturing) {
                case OPEN -> cfg.setOpenKeyCode(code);
                case START -> cfg.setStartKeyCode(code);
                case LOCKED_DOOR -> cfg.setLockedDoorKeyCode(code);
                case GO_SECRET -> cfg.setGoSecretKeyCode(code);
            }
        }
        capturing = null;
        cfg.save();
    }
}
