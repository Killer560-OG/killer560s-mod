package com.killer560.hub.gui.tab;

import com.killer560.hub.gui.CommitEditBox;
import com.killer560.hub.gui.ColorPickerScreen;
import com.killer560.hub.gui.SettingsButtonWidget;
import com.killer560.hub.namechanger.NameAnimation;
import com.killer560.hub.namechanger.NameChangerConfig;
import com.killer560.hub.namechanger.NameChangerFeature;
import com.killer560.hub.namechanger.NameColor;
import com.killer560.hub.namechanger.NameRank;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.ArrayList;
import java.util.List;
import com.killer560.hub.compat.McCompat;

/** Name Changer settings, see {@link NameChangerFeature}: your own display name (color, fade, a color per letter, reset) and an
 *  editable "real name -> display name" list (like {@link PosmsgTab}). Purely visual: nothing sent to the server changes. */
public class NameChangerTab extends BaseTab {

    private boolean letterColoursOpen = false;

    public NameChangerTab() {
        super("Name Changer");
    }

    @Override
    public List<AbstractWidget> buildWidgets(int contentX, int contentY, int contentWidth, Runnable requestRebuild) {
        List<AbstractWidget> widgets = new ArrayList<>();
        NameChangerConfig cfg = NameChangerConfig.getInstance();
        var font = Minecraft.getInstance().font;
        int y = contentY;
        int gap = 8;
        int halfW = (contentWidth - gap) / 2;

        if (masterClosed(widgets, "Name Changer", cfg::isEnabled, cfg::setEnabled, cfg::save, requestRebuild,
                contentX, y, contentWidth)) {
            return widgets;
        }
        y += 26;

        widgets.add(onOffButton("Change My Name", cfg::isOwnNameEnabled, cfg::setOwnNameEnabled, cfg::save,
                null, contentX, y, halfW, 18));
        widgets.add(SettingsButtonWidget.builder(Component.literal("Reset Name to Default"), btn -> {
                    cfg.resetOwnNameCosmetics();
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX + halfW + gap, y, halfW, 18).build());
        y += 24;

        dependents(widgets, requestRebuild, "Change My Name", cfg.isOwnNameEnabled(), "Reset Name to Default");
        if (cfg.isOwnNameEnabled() || isSearchScan()) {
            int colorW = 80;
            y = boxLabelAbove(widgets, "My Display Name", contentX, y, contentWidth);
            CommitEditBox ownField = new CommitEditBox(font, contentX, y, contentWidth - colorW - gap, 18,
                    Component.literal("My Display Name"));
            ownField.setMaxLength(64);
            ownField.setValue(cfg.getOwnDisplayName());
            ownField.setHint(Component.literal("§8My display name"));
            // Preview of the name as painted in game; built here so the responder can reach it, added below the fade row.
            StringWidget preview = new StringWidget(contentX, 0, contentWidth, 12, previewLine(), font);
            ownField.setResponder(text -> {
                cfg.setOwnDisplayName(text);
                cfg.save();
                preview.setMessage(previewLine());
            });
            widgets.add(ownField);
            ownField.enterRunsResponder();
            widgets.add(colorButton(contentX + contentWidth - colorW, y, colorW, "My Name Color", cfg.getOwnColor(),
                    argb -> {
                        cfg.setOwnColor(argb);
                        cfg.save();
                        preview.setMessage(previewLine());
                    }));
            y += 24;

            // Rank: the [MVP++] tag in front of your name. Left click steps forward through Keep Original / None / the Hypixel ranks / Custom, right click back.
            int rankW = (contentWidth - gap) / 2;
            widgets.add(SettingsButtonWidget.cycling(rankText(cfg), (btn, dir) -> {
                        cfg.setOwnRank(SettingsButtonWidget.step(cfg.getOwnRank(), dir));
                        cfg.save();
                        requestRebuild.run();
                    }).bounds(contentX, y, rankW, 18).build());
            if (cfg.getOwnRank() != NameRank.Preset.DEFAULT && cfg.getOwnRank() != NameRank.Preset.NONE || isSearchScan()) {
                widgets.add(SettingsButtonWidget.cycling(rankColorText("Rank Color", cfg.getOwnRankColor()), (btn, dir) -> {
                            cfg.setOwnRankColor(stepColor(cfg.getOwnRankColor(), dir));
                            cfg.save();
                            preview.setMessage(previewLine());
                            btn.setMessage(rankColorText("Rank Color", cfg.getOwnRankColor()));
                        }).bounds(contentX + rankW + gap, y, contentWidth - rankW - gap, 18).build());
            }
            y += 24;
            if (cfg.getOwnRank() == NameRank.Preset.CUSTOM || isSearchScan()) {
                CommitEditBox rankField = new CommitEditBox(font, contentX, y, contentWidth, 18,
                        Component.literal("Rank text"));
                rankField.setMaxLength(NameRank.MAX_TEXT);
                rankField.setValue(cfg.getOwnRankCustomText());
                rankField.setHint(Component.literal("§8Rank text, e.g. KING++"));
                rankField.setResponder(text -> {
                    cfg.setOwnRankCustomText(text);
                    cfg.save();
                    preview.setMessage(previewLine());
                });
                widgets.add(rankField);
                rankField.enterRunsResponder();
                y += 24;
                widgets.add(SettingsButtonWidget.cycling(rankColorText("Plus Color", cfg.getOwnRankPlusColor()), (btn, dir) -> {
                            cfg.setOwnRankPlusColor(stepColor(cfg.getOwnRankPlusColor(), dir));
                            cfg.save();
                            preview.setMessage(previewLine());
                            btn.setMessage(rankColorText("Plus Color", cfg.getOwnRankPlusColor()));
                        }).bounds(contentX, y, contentWidth, 18).build());
                y += 24;
            }

            // Bold Name: also shared with Share if Supporter (NameChangerFeature#ownStyled).
            widgets.add(onOffButton("Bold Name", cfg::isOwnBold, cfg::setOwnBold, () -> { cfg.save(); preview.setMessage(previewLine()); }, null, contentX, y, contentWidth, 18));
            y += 24;

            // Text Shadow: your name drawn with a drop shadow everywhere, name tags included.
            widgets.add(onOffButton("Text Shadow", cfg::isOwnShadow, cfg::setOwnShadow, () -> { cfg.save(); preview.setMessage(previewLine()); }, null, contentX, y, contentWidth, 18));
            y += 24;

            // Fade Color: a second color endpoint that makes the name a per-letter gradient (NameColor#buildFade).
            // Only the local render sees the gradient - SupportersAutoShare only ever shares the FROM color
            // (My Name Color above), since the relay's own contract has no true-color field to carry it.
            int fadeToggleW = cfg.isOwnColorFadeEnabled() ? Math.min(100, (contentWidth - gap) / 2) : contentWidth;
            widgets.add(onOffButton("Fade Color", cfg::isOwnColorFadeEnabled, cfg::setOwnColorFadeEnabled, cfg::save,
                    requestRebuild, contentX, y, fadeToggleW, 18));
            if (cfg.isOwnColorFadeEnabled() || isSearchScan()) {
                widgets.add(colorButton(contentX + fadeToggleW + gap, y, contentWidth - fadeToggleW - gap,
                        "Fade To Color", cfg.getOwnColorFadeTo(), argb -> {
                            cfg.setOwnColorFadeTo(argb);
                            cfg.save();
                            preview.setMessage(previewLine());
                        }));
            }
            y += 24;

            // Name Animation: only for a name with a fade or letter colors; shared by Share if Supporter (NameAnimation).
            if (cfg.isOwnColorFadeEnabled() || cfg.hasOwnCharColors() || isSearchScan()) {
                int animW = (contentWidth - gap) / 2;
                widgets.add(SettingsButtonWidget.cycling(animationText(cfg), (btn, dir) -> {
                            cfg.setOwnAnimation(SettingsButtonWidget.step(cfg.getOwnAnimation(), dir));
                            cfg.save();
                            requestRebuild.run();
                        }).bounds(contentX, y, animW, 18).build());
                widgets.add(SettingsButtonWidget.cycling(speedText(cfg), (btn, dir) -> {
                            cfg.setOwnAnimationSpeed(SettingsButtonWidget.step(cfg.getOwnAnimationSpeed(),
                                    NameAnimation.SPEED_STEP, NameAnimation.MIN_SPEED, NameAnimation.MAX_SPEED, dir));
                            cfg.save();
                            requestRebuild.run();
                        }).bounds(contentX + animW + gap, y, contentWidth - animW - gap, 18).build());
                y += 24;
            }
            preview.setY(y);
            widgets.add(preview);
            y += 16;

            y = buildLetterColours(widgets, cfg, contentX, y, contentWidth, font, requestRebuild);
        }

        widgets.add(onOffButton("Custom Renames", cfg::isMappingsEnabled, cfg::setMappingsEnabled, cfg::save,
                null, contentX, y, halfW, 18));
        widgets.add(SettingsButtonWidget.builder(Component.literal("+ Add Rename"), btn -> {
                    cfg.addMapping();
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX + halfW + gap, y, halfW, 18).build());
        y += 24;

        if (cfg.isMappingsEnabled() || isSearchScan()) {
            int deleteW = 50;
            int swatchW = 20;
            int fieldW = (contentWidth - deleteW - swatchW - gap * 3 - 14) / 2;
            for (NameChangerConfig.Mapping m : new ArrayList<>(cfg.mappings())) {
                int x = contentX;
                CommitEditBox realField = new CommitEditBox(font, x, y, fieldW, 18, Component.literal("Real IGN"));
                realField.setMaxLength(16);
                realField.setValue(m.real);
                realField.setHint(Component.literal("§8Real IGN"));
                realField.setResponder(text -> {
                    m.real = text;
                    cfg.save();
                });
                widgets.add(realField);
                realField.enterRunsResponder();
                x += fieldW + gap / 2;

                widgets.add(new StringWidget(x, y + 3, 14, 12, Component.literal("§7->"), font));
                x += 14 + gap / 2;

                CommitEditBox displayField = new CommitEditBox(font, x, y, fieldW, 18, Component.literal("Shown as"));
                displayField.setMaxLength(64);
                displayField.setValue(m.display);
                displayField.setHint(Component.literal("§8Shown as"));
                displayField.setResponder(text -> {
                    m.display = text;
                    cfg.save();
                });
                widgets.add(displayField);
                displayField.enterRunsResponder();
                x += fieldW + gap;

                widgets.add(colorButton(x, y, swatchW, "Rename Color", m.color, argb -> {
                    m.color = argb;
                    cfg.save();
                }));
                x += swatchW + gap;

                widgets.add(SettingsButtonWidget.builder(Component.literal("§cDelete"), btn -> {
                            cfg.removeMapping(m);
                            cfg.save();
                            requestRebuild.run();
                        }).bounds(x, y, deleteW, 18).build());
                y += 22;
            }
            if (cfg.mappings().isEmpty()) {
                widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                        Component.literal("§7No renames yet - hit \"+ Add Rename\"."), font));
                y += 14;
            }
        }
        dependents(widgets, requestRebuild, "Custom Renames", cfg.isMappingsEnabled(), "+ Add Rename");

        return widgets;
    }

    private static Component rankText(NameChangerConfig cfg) {
        return Component.literal("Rank: " + cfg.getOwnRank().label);
    }

    /** "Rank Color: ■" in the picked color, or "Rank Color: Rank's Own" when none is picked. */
    private static Component rankColorText(String label, int argb) {
        if (argb == NameColor.NONE) {
            return Component.literal(label + ": Rank's Own");
        }
        return Component.literal(label + ": ").append(Component.literal("■").withStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(argb & 0xFFFFFF))));
    }

    /** The next of "the rank's own" and the 16 chat colors, {@code dir} steps from {@code current}. */
    static int stepColor(int current, int dir) {
        int n = NameRank.COLOR_CODES.length() + 1;
        int index = 0;
        for (int i = 1; i < n; i++) {
            if (NameColor.argbForCode(NameRank.COLOR_CODES.charAt(i - 1)) == current) {
                index = i;
            }
        }
        int next = SettingsButtonWidget.step(index, dir, n);
        return next == 0 ? NameColor.NONE : NameColor.argbForCode(NameRank.COLOR_CODES.charAt(next - 1));
    }

    private static Component animationText(NameChangerConfig cfg) {
        return Component.literal("Name Animation: " + cfg.getOwnAnimation().label);
    }

    private static Component speedText(NameChangerConfig cfg) {
        return Component.literal("Animation Speed: " + NameAnimation.speedLabel(cfg.getOwnAnimationSpeed()));
    }

    /**
     * "Letter Colors": one swatch per letter of your display name in its current color; click one to pick its color. A dropdown, so opening
     * it lays the row out for the name as typed (rebuilding the tab on every keystroke would throw the focus out of the name box).
     */
    private int buildLetterColours(List<AbstractWidget> widgets, NameChangerConfig cfg, int contentX, int y,
                                   int contentWidth, net.minecraft.client.gui.Font font, Runnable requestRebuild) {
        y = CollapsibleSection.header(widgets, contentX, y - 4, contentWidth, "Letter Colors", false,
                letterColoursOpen, () -> {
                    letterColoursOpen = !letterColoursOpen;
                    requestRebuild.run();
                });
        if (!letterColoursOpen) {
            return y;
        }
        // Indexed exactly as NameChangerFeature.ownStyled colors it: &-codes become §-codes, which are not letters.
        String text = NameChangerFeature.colorize(cfg.getOwnDisplayName());
        int letters = Math.min(NameColor.visibleLetters(text), NameChangerConfig.MAX_CHAR_COLORS);
        if (letters == 0) {
            widgets.add(new StringWidget(contentX, y, contentWidth, 12,
                    Component.literal("§7Type a display name above first."), font));
            return y + 16;
        }
        int clearW = 130;
        widgets.add(new StringWidget(contentX, y + 3, contentWidth - clearW - 8, 12,
                Component.literal("§7Click a letter to color it"), font));
        widgets.add(SettingsButtonWidget.builder(Component.literal("Clear Letter Colors"), btn -> {
                    cfg.clearOwnCharColors();
                    cfg.save();
                    requestRebuild.run();
                }).bounds(contentX + contentWidth - clearW, y, clearW, 18).build());
        y += 22;
        int cell = 18;
        int step = cell + 2;
        int perRow = Math.max(1, (contentWidth + 2) / step);
        List<Integer> codePoints = new ArrayList<>();
        for (int i = 0; i < text.length(); ) {
            if (text.charAt(i) == '§' && i + 1 < text.length()) {
                i += 2;
                continue;
            }
            int cp = text.codePointAt(i);
            codePoints.add(cp);
            i += Character.charCount(cp);
        }
        int idx = 0;
        for (int cp : codePoints) {
            if (idx >= letters) {
                break;
            }
            final int letter = idx;
            String ch = new String(Character.toChars(cp));
            int x = contentX + (letter % perRow) * step;
            int rowY = y + (letter / perRow) * step;
            int own = cfg.getOwnCharColor(letter);
            int shown = own != NameColor.NONE ? own : (cfg.getOwnColor() == NameColor.NONE ? 0xFFFFFFFF : cfg.getOwnColor());
            widgets.add(SettingsButtonWidget.builder(letterLabel(ch, shown), btn -> {
                Minecraft client = Minecraft.getInstance();
                McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), "Letter " + (letter + 1),
                        shown, 0xFFFFFFFF, picked -> {
                    cfg.setOwnCharColor(letter, picked);
                    cfg.save();
                    btn.setMessage(letterLabel(ch, picked));
                }));
            }).bounds(x, rowY, cell, cell).build());
            idx++;
        }
        int rows = (letters + perRow - 1) / perRow;
        return y + rows * step + 4;
    }

    private static Component previewLine() {
        return Component.literal("§7Preview: §r").append(NameChangerFeature.ownPreview());
    }

    private static Component letterLabel(String ch, int argb) {
        return Component.literal(ch).withStyle(Style.EMPTY.withColor(TextColor.fromRgb(argb & 0xFFFFFF)));
    }

    /** Color button for a name. The picker is free-form ARGB, but a replaced name travels as a legacy-coded string, so the pick
     *  snaps to the nearest of Minecraft's 16 chat colors (see {@link NameColor}). */
    private static AbstractWidget colorButton(int x, int y, int width, String title, int argb,
                                              java.util.function.IntConsumer setter) {
        return SettingsButtonWidget.builder(swatch(argb, width), btn -> {
            Minecraft client = Minecraft.getInstance();
            McCompat.setScreen(client, new ColorPickerScreen(McCompat.screen(client), title,
                    argb == NameColor.NONE ? 0xFFFFFFFF : argb, 0xFFFFFFFF, picked -> {
                setter.accept(picked);
                btn.setMessage(swatch(picked, width));
            }));
        }).bounds(x, y, width, 18).build();
    }

    private static Component swatch(int argb, int width) {
        int shown = argb == NameColor.NONE ? 0xFFFFFFFF : argb;
        Component block = Component.literal("■").withStyle(
                Style.EMPTY.withColor(TextColor.fromRgb(shown & 0xFFFFFF)));
        return width >= 40
                ? Component.literal("Color: ").append(block)
                : Component.empty().append(block);
    }
}
