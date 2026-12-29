package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.voicetotext.VoiceToTextConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Voice To Text settings, see {@link com.killer560.hub.voicetotext.VoiceToTextFeature}'s class doc for the risk this
 *  feature carries (an unverified native speech-recognition library): test it before trusting it live. */
public class VoiceToTextTab extends BaseTab implements KeyCaptureTab {

    private boolean capturingKey = false;

    public VoiceToTextTab() {
        super("Voice To Text");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        VoiceToTextConfig cfg = VoiceToTextConfig.getInstance();

        int gap = 8;
        int col2W = (contentWidth - gap) / 2;
        int col2aX = contentX;
        int col2bX = contentX + col2W + gap;

        if (masterClosed(widgets, "Voice To Text", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        // Two-column rows grouped by topic; explanations live in the hover tooltips (SettingTooltipsData).
        boolean pushToTalk = cfg.getMode() == VoiceToTextConfig.Mode.PUSH_TO_TALK;
        widgets.add(SettingsButtonWidget.cycling(modeText(cfg), (btn, dir) -> {
                    cfg.setMode(SettingsButtonWidget.step(cfg.getMode(), dir));
                    cfg.save();
                    requestRebuild.run();
                }).bounds(col2aX, y, pushToTalk ? col2W : contentWidth, 18).build());
        if (pushToTalk || isSearchScan()) {
            Component keyLabel = capturingKey ? Component.literal("Press any key...") : keyText(cfg);
            widgets.add(SettingsButtonWidget.builder(keyLabel, btn -> {
                        capturingKey = true;
                        btn.setMessage(Component.literal("Press any key..."));
                    }).bounds(col2bX, y, col2W, 18).build());
        }
        y += 22;

        widgets.add(SettingsButtonWidget.cycling(micText(cfg), (btn, dir) -> {
                    // Cycles Default -> each device that can record -> Default; re-listed on every click, so a headset plugged in with the menu open shows up.
                    java.util.List<String> mics = com.killer560.hub.voicetotext.VoiceToTextFeature.microphones();
                    int at = SettingsButtonWidget.step(mics.indexOf(cfg.getMicrophone()) + 1, dir, mics.size() + 1);
                    cfg.setMicrophone(at == 0 ? "" : mics.get(at - 1));
                    cfg.save();
                    btn.setMessage(micText(cfg));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        // Cycles ChatDestination (Party, Guild, All Chat, Co-op, Plain), the same enum and order as the Spotify lyrics destination button.
        widgets.add(SettingsButtonWidget.cycling(sendToText(cfg), (btn, dir) -> {
                    cfg.setChatDestination(dir > 0 ? cfg.getChatDestination().next() : cfg.getChatDestination().previous());
                    cfg.save();
                    btn.setMessage(sendToText(cfg));
                }).bounds(contentX, y, contentWidth, 18).build());
        y += 22;

        if (!pushToTalk || isSearchScan()) {
            // Open Mic's end-of-speech pause, 0.3 s to 3.0 s in 0.1 s steps.
            int min = VoiceToTextConfig.MIN_OPEN_MIC_SILENCE_MS;
            int range = VoiceToTextConfig.MAX_OPEN_MIC_SILENCE_MS - min;
            widgets.add(new com.killer560.hub.gui.ThemedSliderButton(contentX, y, contentWidth, 18, silenceText(cfg),
                    (cfg.getOpenMicSilenceMs() - min) / (double) range) {
                @Override
                protected void updateMessage() {
                    setMessage(silenceText(cfg));
                }

                @Override
                protected void applyValue() {
                    cfg.setOpenMicSilenceMs(min + (int) Math.round(this.value * range / 100.0) * 100);
                    saveOnRelease(() -> cfg.save());
                }
            });
            y += 22;
        }
        // Show Status On HUD: off hides Listening / Transcribing / download percent / the sent line above the hotbar. A failure still shows.
        widgets.add(onOffButton("Show Status On HUD", cfg::isShowStatusHud, cfg::setShowStatusHud, cfg::save,
                null, contentX, y, contentWidth, 18));
        y += 22;
        y += 2;

        return widgets;
    }

    private static Component silenceText(VoiceToTextConfig cfg) {
        return Component.literal(String.format(java.util.Locale.ROOT, "Silence Before Send: §b%.1f s",
                cfg.getOpenMicSilenceMs() / 1000.0));
    }

    private static Component sendToText(VoiceToTextConfig cfg) {
        return Component.literal("Send to: §b" + cfg.getChatDestination().displayName);
    }

    private static Component modeText(VoiceToTextConfig cfg) {
        return Component.literal("Mode: §b" + cfg.getMode().label);
    }

    private static Component micText(VoiceToTextConfig cfg) {
        String m = cfg.getMicrophone();
        return Component.literal("Microphone: §b" + (m.isEmpty() ? "System Default" : m));
    }

    private static Component keyText(VoiceToTextConfig cfg) {
        String name = com.killer560.hub.util.KeyUtil.bindDisplayName(cfg.getPushToTalkKeyCode());
        return Component.literal("Push-to-Talk Key: §b" + name);
    }

    @Override
    public boolean isListeningForKey() {
        return capturingKey;
    }

    @Override
    public void cancelKeyCapture() {
        capturingKey = false;
    }

    @Override
    public void onKeyCaptured(int keyCode) {
        capturingKey = false;
        VoiceToTextConfig cfg = VoiceToTextConfig.getInstance();
        cfg.setPushToTalkKeyCode(keyCode == com.killer560.hub.util.Keys.ESCAPE ? -1 : keyCode);
        cfg.save();
    }
}
