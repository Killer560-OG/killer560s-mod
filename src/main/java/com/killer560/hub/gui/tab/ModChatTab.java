package com.killer560.hub.gui.tab;

import com.killer560.hub.modchat.ModChatConfig;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Mod Chat settings - see {@link com.killer560.hub.modchat.ModChatFeature}. Messages go over the mod's own
 *  relay, never over Hypixel chat, so non-mod-users cannot see them. */
public class ModChatTab extends BaseTab {

    public ModChatTab() {
        super("Mod Chat");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        int y = contentY;
        ModChatConfig cfg = ModChatConfig.getInstance();

        if (masterClosed(widgets, "Mod Chat", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, 220)) {
            return widgets;
        }
        y += 26;

        widgets.add(onOffButton("Log To Chat", cfg::isLogToChat, cfg::setLogToChat, cfg::save,
                null, contentX, y, 220, 18));
        y += 22;
        widgets.add(onOffButton("When Muted Send To Mod Chat", cfg::isMutedToModChat, cfg::setMutedToModChat, cfg::save,
                null, contentX, y, 220, 18));
        y += 26;
        var font = net.minecraft.client.Minecraft.getInstance().font;
        for (String line : new String[]{"/kc <message>: every mod user, anywhere",
                "/kc msg <name> <message>: a private message",
                "/kc r <message>: reply to the last one",
                "/kc ignore <name>: hide a player, /kc unignore <name>"}) {
            widgets.add(new net.minecraft.client.gui.components.StringWidget(contentX, y, font.width(line), 10,
                    Component.literal(line).withStyle(net.minecraft.ChatFormatting.GRAY), font));
            y += 11;
        }


        return widgets;
    }
}
