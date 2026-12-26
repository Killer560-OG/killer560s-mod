package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.MenuStyle;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.shareextra.ShareExtra;
import com.killer560.hub.shareextra.ShareExtraConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Share Extra Data (Misc): the switch, the rows for your own name and for player names, what is collected now, the delete request and what is sent. */
public class ShareExtraDataTab extends BaseTab {

    public static final String NAME = "Share Extra Data";

    public ShareExtraDataTab() {
        super(NAME);
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        ShareExtraConfig cfg = ShareExtraConfig.getInstance();
        int y = contentY;
        widgets.add(onOffButton(NAME, cfg::isEnabled, ShareExtra::setEnabled, () -> { }, requestRebuild, contentX, y, contentWidth, 20));
        y += 24;
        if (cfg.isEnabled() || isSearchScan()) {
            widgets.add(onOffButton("Include Account Name And Linked Discord", cfg::isShareIdent, cfg::setShareIdent, cfg::save,
                    null, contentX, y, contentWidth, 20));
            y += 24;
            widgets.add(onOffButton("Include Player Names From Lobbies", cfg::isShareNames, cfg::setShareNames, cfg::save,
                    requestRebuild, contentX, y, contentWidth, 20));
            y += 24;
        }
        for (String s : ShareExtra.statusLines()) {
            y = text(widgets, "§e" + s, contentX, y, contentWidth);
        }
        y += 2;
        widgets.add(SettingsButtonWidget.builder(Component.literal("Delete My Uploaded Data"), b -> ShareExtra.requestDelete()
                .thenRun(() -> Minecraft.getInstance().execute(requestRebuild))).bounds(contentX, y, contentWidth, 20).build());
        y += 26;
        for (String line : LINES) {
            y = text(widgets, line, contentX, y, contentWidth);
        }
        return widgets;
    }

    private static int text(List<AbstractWidget> widgets, String line, int x, int y, int w) {
        String color = line.substring(0, 2);
        for (String part : MenuStyle.wrap(line.substring(2), Math.max(40, w - 2), 4)) {
            widgets.add(new StringWidget(x, y, w, 10, Component.literal(color + part), Minecraft.getInstance().font));
            y += 11;
        }
        return y;
    }

    /** What is and is never sent; kept to what {@code shareextra/ShareExtra} and its collectors really send. */
    public static final String[] LINES = {
            "§eWhat is sent:",
            "§7• only the data a signed request from killer560 asks for, like the dungeon maps you see (the map, floor and rooms)",
            "§7• the names of players in your Hypixel lobbies, unless that is off above: names only, stored without your name or random id",
            "§7• under a random id made on this PC, with your mod version and build; never your name unless you turn that on above",
            "§7• at most one upload a day per request",
            "§eIt never sends:",
            "§7• accounts, tokens, passwords, keys or emails",
            "§7• chat or your Proxy Client settings"
    };
}
