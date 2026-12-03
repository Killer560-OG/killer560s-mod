package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.SectionHeaders;
import com.killer560.hub.qol.MentionAlertConfig;
import com.killer560.hub.qol.MentionAlertFeature;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Chat Mention Alert settings - see {@link MentionAlertFeature}. */
public class MentionAlertTab extends BaseTab {

    public MentionAlertTab() {
        super("Chat Mention Alert");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> w = new ArrayList<>();
        MentionAlertConfig cfg = MentionAlertConfig.getInstance();
        if (masterClosed(w, "Chat Mention Alert", cfg::isEnabledRaw, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return w;
        }
        int y = contentY + 24;
        int half = (contentWidth - 4) / 2;
        int colB = contentX + half + 4;
        w.add(SectionHeaders.row(contentX, y, contentWidth, "Channels", false));
        y += 14;
        w.add(onOffButton("Party Chat", cfg::isParty, cfg::setParty, cfg::save, null, contentX, y, half, 18));
        w.add(onOffButton("Guild Chat", cfg::isGuild, cfg::setGuild, cfg::save, null, colB, y, half, 18));
        y += 22;
        w.add(onOffButton("Co-op Chat", cfg::isCoop, cfg::setCoop, cfg::save, null, contentX, y, half, 18));
        w.add(onOffButton("Private Messages", cfg::isPrivateMessages, cfg::setPrivateMessages, cfg::save, null,
                colB, y, half, 18));
        y += 22;
        w.add(onOffButton("All Chat", cfg::isAllChat, cfg::setAllChat, cfg::save, null, contentX, y, half, 18));
        y += 22;
        w.add(SectionHeaders.row(contentX, y, contentWidth, "Alert", false));
        y += 14;
        w.add(onOffButton("Mention Title", cfg::isTitle, cfg::setTitle, cfg::save, null, contentX, y, half, 18));
        w.add(onOffButton("Mention Sound", cfg::isSound, cfg::setSound, cfg::save, null, colB, y, half, 18));
        y += 22;
        w.add(new StringWidget(contentX, y, contentWidth, 12,
                Component.literal("§7Extra Words (comma separated, besides your name):"),
                Minecraft.getInstance().font));
        y += 14;
        CommitEditBox words = new CommitEditBox(Minecraft.getInstance().font, contentX, y, contentWidth, 18,
                Component.literal("Extra Words"));
        words.setMaxLength(MentionAlertConfig.MAX_WORDS_LENGTH);
        words.setValue(cfg.getExtraWords());
        words.setResponder(s -> {
            cfg.setExtraWords(s);
            cfg.save();
        });
        w.add(words);
        CommitEditBox.withSet(w, words);
        return w;
    }
}
