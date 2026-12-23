package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.lowball.LowballConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Seller Highlight settings - see {@link com.killer560.hub.lowball.SellerHighlight}: the switch and the word list. */
public class SellerHighlightTab extends BaseTab {

    public SellerHighlightTab() {
        super("Seller Highlight");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        LowballConfig cfg = LowballConfig.getInstance();
        if (masterClosed(widgets, "Seller Highlight", cfg::isSellerHighlight, cfg::setSellerHighlight, cfg::save, requestRebuild,
                contentX, contentY, contentWidth)) {
            return widgets;
        }
        int boxX = boxLabel(widgets, "Words", contentX, contentY + 26, 18);
        CommitEditBox box = new CommitEditBox(Minecraft.getInstance().font, boxX, contentY + 26, contentX + contentWidth - boxX,
                18, Component.literal("Words"));
        box.setMaxLength(LowballConfig.MAX_WORDS_LENGTH);
        box.setValue(cfg.getSellerWords());
        box.setHint(Component.literal("§8" + LowballConfig.DEFAULT_SELLER_WORDS));
        box.applies(() -> {
            cfg.setSellerWords(box.getValue());
            cfg.save();
        });
        widgets.add(box);
        return widgets;
    }
}
