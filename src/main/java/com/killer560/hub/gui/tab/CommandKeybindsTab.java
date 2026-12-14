package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.commandkeybinds.CommandKeybindsConfig;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Chat Keybinds: one switch, then one row per bind. See {@link com.killer560.hub.commandkeybinds.CommandKeybindsFeature}. */
public class CommandKeybindsTab extends KeyRowsTab {

    public CommandKeybindsTab() {
        super("Chat Keybinds");
    }

    @Override
    void applyCapture(Object row, int code) {
        ((CommandKeybindsConfig.Bind) row).key = code;
        CommandKeybindsConfig.getInstance().save();
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        CommandKeybindsConfig cfg = CommandKeybindsConfig.getInstance();
        if (masterClosed(widgets, "Chat Keybinds", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild, contentX, contentY, contentWidth)) {
            return widgets;
        }
        binds(widgets, cfg, contentX, contentY + 26, contentWidth, requestRebuild);
        return widgets;
    }

    private int binds(List<AbstractWidget> widgets, CommandKeybindsConfig cfg, int contentX, int y, int contentWidth,
                      Runnable requestRebuild) {
        var font = Minecraft.getInstance().font;
        widgets.add(SectionHeaders.row(contentX, y, contentWidth, "Key Binds", false));
        y += 16;
        widgets.add(SettingsButtonWidget.builder(Component.literal("+ Add Bind"), btn -> {
                    cfg.addBind();
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX, y, (contentWidth - GAP) / 2, 18).build());
        y += 24;

        int keyW = keyWidth(contentWidth);
        int textW = contentWidth - TOGGLE_W - keyW - DELETE_W - GAP * 3;
        for (CommandKeybindsConfig.Bind bind : new ArrayList<>(cfg.binds())) {
            int x = contentX;
            widgets.add(SettingsButtonWidget.builder(toggleText(bind.enabled), btn -> {
                        bind.enabled = !bind.enabled;
                        cfg.save();
                        btn.setMessage(toggleText(bind.enabled));
                    }).bounds(x, y, TOGGLE_W, 18).build());
            x += TOGGLE_W + GAP;

            widgets.add(SettingsButtonWidget.builder(keyText(bind, bind.key), btn -> {
                        capturing = bind;
                        btn.setMessage(Component.literal("Press any key..."));
                    }).bounds(x, y, keyW, 18).build());
            x += keyW + GAP;

            CommitEditBox textField = new CommitEditBox(font, x, y, textW, 18, Component.literal("Command or message"));
            textField.setMaxLength(200);
            textField.setValue(bind.text);
            textField.setHint(Component.literal("§8/pets  or  gg"));
            textField.setResponder(text -> {
                bind.text = text;
                cfg.save();
            });
            widgets.add(textField);
            CommitEditBox.withSet(widgets, textField);
            x += textW + GAP;

            widgets.add(SettingsButtonWidget.builder(Component.literal("§cDelete"), btn -> {
                        cfg.removeBind(bind);
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(x, y, DELETE_W, 18).build());
            y += 22;
        }

        if (cfg.binds().isEmpty()) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                    Component.literal("§7No binds yet - hit \"+ Add Bind\"."), font));
            y += 16;
        }
        return y;
    }
}
