package com.killer560.hub.bridge;

import com.killer560.hub.gui.SettingTooltips;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.gui.tab.BaseTab;
import com.killer560.hub.util.ModChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** The Cross-Mod Bridge settings block for the Party Interop tab: master toggle, one toggle per mod, live status lines. */
public final class BridgeSettingsBlock {

    private static final int LINE_HEIGHT = 11;

    private static final String STATUS_TIP = "Shows what each connection is doing right now and, when it is idle, why: Devonian "
            + "(room secret counts), Odin (Melody progress) and Odin Map (found secrets and room places). If Devonian's "
            + "sign-in failed, turn its switch off and on to try again. A last line lists everyone's Melody progress, "
            + "yours included, while any is known.";

    private BridgeSettingsBlock() {
    }

    /** Adds the block's widgets at {@code y}. @return the y just below the block. */
    public static int addWidgets(List<AbstractWidget> widgets, int x, int y, int width, Runnable requestRebuild) {
        BridgeConfig cfg = BridgeConfig.getInstance();
        widgets.add(SettingsButtonWidget.builder(onOff("Cross-Mod Bridge", cfg.isEnabled()), btn -> {
                    cfg.setEnabled(!cfg.isEnabled());
                    cfg.save();
                    BridgeFeature.onSettingsChanged();
                    requestRebuild.run();
                }).bounds(x, y, 220, 18).build());
        y += 22;
        if (!cfg.isEnabled() && !BaseTab.isSearchScan()) {
            return y;
        }
        widgets.add(SettingsButtonWidget.builder(onOff("Devonian Bridge", cfg.isDevonian()), btn -> {
                    cfg.setDevonian(!cfg.isDevonian());
                    cfg.save();
                    BridgeFeature.onSettingsChanged();
                    btn.setMessage(onOff("Devonian Bridge", cfg.isDevonian()));
                }).bounds(x, y, 220, 18).build());
        y += 22;
        widgets.add(SettingsButtonWidget.builder(onOff("Odin Bridge", cfg.isOdin()), btn -> {
                    cfg.setOdin(!cfg.isOdin());
                    cfg.save();
                    BridgeFeature.onSettingsChanged();
                    btn.setMessage(onOff("Odin Bridge", cfg.isOdin()));
                }).bounds(x, y, 220, 18).build());
        y += 22;
        int lines = BridgeFeature.adapters().size() + (MelodyIntel.snapshot().isEmpty() ? 0 : 1);
        LiveText status = new LiveText(x, y + 4, width, LINE_HEIGHT * lines, BridgeSettingsBlock::status);
        SettingTooltips.live(status, () -> STATUS_TIP); // it has no label to look a hover text up by
        widgets.add(status);
        return y + 4 + LINE_HEIGHT * lines;
    }

    private static List<Component> status() {
        List<Component> lines = new ArrayList<>();
        for (SocketAdapter adapter : BridgeFeature.adapters()) {
            BridgeStatus s = adapter.status();
            String detail = adapter.statusDetail();
            lines.add(ModChat.colored(adapter.displayName() + ": ", ModChat.TEXT)
                    .append(ModChat.colored(s.label, s.colour))
                    .append(detail == null || detail.isEmpty() ? Component.empty() : ModChat.dim(" - " + detail)));
        }
        List<MelodyIntel.Progress> melody = MelodyIntel.snapshot();
        if (!melody.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (MelodyIntel.Progress p : melody) {
                if (!sb.isEmpty()) {
                    sb.append(", ");
                }
                int pct = p.percent();
                sb.append(p.player()).append(' ').append(pct < 0 ? "?" : pct + "%");
            }
            lines.add(ModChat.colored("Melody progress: ", ModChat.TEXT).append(ModChat.value(sb.toString())));
        }
        return lines;
    }

    private static Component onOff(String label, boolean value) {
        return Component.literal(label + ": " + (value ? "§aON" : "§cOFF"));
    }

    /** Re-read every frame - statuses change while the screen is open. Inert: takes no clicks or focus. */
    private static final class LiveText extends AbstractWidget {

        private final Supplier<List<Component>> lines;

        private LiveText(int x, int y, int width, int height, Supplier<List<Component>> lines) {
            super(x, y, width, height, Component.empty());
            this.lines = lines;
            this.active = false;
        }

        @Override
        protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            int y = getY();
            for (Component line : lines.get()) {
                graphics.text(Minecraft.getInstance().font, line, getX(), y, 0xFFFFFFFF);
                y += LINE_HEIGHT;
            }
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput output) {
            output.add(NarratedElementType.TITLE, Component.literal("Cross-Mod Bridge status"));
        }
    }
}
