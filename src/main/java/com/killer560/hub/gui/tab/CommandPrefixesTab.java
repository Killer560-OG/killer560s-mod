package com.killer560.hub.gui.tab;

import com.killer560.hub.commandprefix.CommandPrefixConfig;
import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.gui.SettingsButtonWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Command Prefixes: which names open the mod's main command, the alternate command character and the custom open command. See {@link com.killer560.hub.commandprefix.CommandPrefixFeature}. */
public class CommandPrefixesTab extends BaseTab {

    private static final int ROW = 20;
    private static final int GAP = 24;

    public CommandPrefixesTab() {
        super("Command Prefixes");
    }

    /** The four names, the alternate prefix and the open command each run alone, so the card is ON while any is on. */
    @Override
    public List<SettingsButtonWidget> masterToggles(List<AbstractWidget> built) {
        List<SettingsButtonWidget> out = new ArrayList<>(switchRows(built, "/killer560", "/k", "/k5", "/k560"));
        out.addAll(switchRows(built, "Alternate Prefix", "Custom Open Command"));
        return out;
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        CommandPrefixConfig cfg = CommandPrefixConfig.getInstance();
        int y = contentY;
        for (String name : CommandPrefixConfig.NAMES) {
            w.add(onOffButton("/" + name, () -> cfg.isNameOn(name), on -> cfg.setNameOn(name, on), cfg::save, null,
                    contentX, y, contentWidth, ROW));
            y += GAP;
        }
        w.add(onOffButton("Alternate Prefix", cfg::isAltOn, cfg::setAltOn, cfg::save, requestRebuild,
                contentX, y, contentWidth, ROW));
        y += GAP;
        if (cfg.isAltOn() || isSearchScan()) {
            w.add(onOffButton("Prefix Key Opens Chat", cfg::isOpensChat, cfg::setOpensChat, cfg::save, null,
                    contentX, y, contentWidth, ROW));
            y += GAP;
            w.add(SettingsButtonWidget.cycling(charText(cfg), (btn, dir) -> {
                String[] p = CommandPrefixConfig.PRESETS;
                cfg.setAltChar(p[SettingsButtonWidget.step(java.util.Arrays.asList(p).indexOf(cfg.altChar()), dir, p.length)]);
                cfg.save();
                if (requestRebuild != null) {
                    requestRebuild.run();
                }
            }).bounds(contentX, y, contentWidth, ROW).build());
            y += GAP;
        }
        w.add(onOffButton("Custom Open Command", cfg::isOpenOn, cfg::setOpenOn, cfg::save, requestRebuild,
                contentX, y, contentWidth, ROW));
        y += GAP;
        if (!cfg.isOpenOn() && !isSearchScan()) {
            return w;
        }
        y = boxLabelAbove(w, "Custom Open Command", contentX, y, contentWidth);
        CommitEditBox box = new CommitEditBox(Minecraft.getInstance().font, contentX, y, contentWidth, ROW,
                Component.literal("Custom Open Command"));
        box.setMaxLength(64);
        box.setValue(cfg.openCommand());
        box.appliesOnFinish(() -> {
            String refused = cfg.setOpenCommand(box.getValue());
            if (refused == null) {
                cfg.save();
                box.setValue(cfg.openCommand());
            } else {
                box.rejected();
                ModOverlayMessage.show("§c[Command Prefixes] " + refused, 3000);
            }
        });
        w.add(box);
        return w;
    }

    private static Component charText(CommandPrefixConfig cfg) {
        return Component.literal("Character: " + cfg.altChar());
    }
}
