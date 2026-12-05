package com.killer560.hub.clicktranslate;

import com.killer560.hub.copychat.CopyChatFeature;
import com.killer560.hub.notify.ModOverlayMessage;
import com.killer560.hub.translate.TranslateFeature;
import com.killer560.hub.translate.TranslateLanguages;
import com.killer560.hub.util.ModChat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;
import com.killer560.hub.compat.McCompat;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Left-clicking a player chat message translates it. {@code ChatComponentMixin} wraps each message with a custom
 * {@link ClickEvent.Custom} carrying its plain text (no side table to go stale); {@code ChatScreenClickMixin} routes
 * that click to {@link #tryHandleClick}.
 */
public final class ClickTranslateFeature {

    private static final Logger LOGGER = ModLog.get("killer560smod-clicktranslate");
    private static final Identifier TRANSLATE_ID = Identifier.fromNamespaceAndPath("killer560smod", "translate_click");

    private static final ExecutorService EXECUTOR = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "killer560smod-click-translate");
        t.setDaemon(true);
        return t;
    });

    /** A line a player wrote: optional channel prefix and rank tags, a name, then ": " and the message. Server lines never match, so they are never wrapped. */
    static final java.util.regex.Pattern PLAYER_LINE = java.util.regex.Pattern.compile(
            "^(?:(?:Party|Guild|Co-op|Officer) > |From |To )?((?:\\[[^\\]]{1,24}\\] )*)[A-Za-z0-9_]{1,16}(?: [^\\s:]{1,3})?: \\S.*$");
    private static final java.util.Set<String> SERVER_TAGS = java.util.Set.of("[BOSS]", "[NPC]", "[SKYBLOCK]");

    static boolean isPlayerLine(String plain) {
        java.util.regex.Matcher m = PLAYER_LINE.matcher(plain);
        if (!m.matches()) {
            return false;
        }
        for (String tag : m.group(1).trim().split(" ")) {
            if (SERVER_TAGS.contains(tag)) {
                return false;
            }
        }
        return true;
    }

    public static Component wrap(Component message) {
        // Copy Chat finds the clicked line itself, so with Translate off a plain click on chat is vanilla's.
        if (!ClickTranslateConfig.getInstance().isEnabled()) {
            return message;
        }
        // Runs on the packet path for every chat line: a throw here would disconnect him, so nothing escapes.
        try {
            String plain = ChatFormatting.stripFormatting(message.getString());
            if (plain == null || plain.isBlank() || !isPlayerLine(plain)) {
                return message;
            }
            ClickEvent clickEvent = new ClickEvent.Custom(TRANSLATE_ID, Optional.of(StringTag.valueOf(plain)));
            return Component.empty().append(message).withStyle(style -> style.withClickEvent(clickEvent));
        } catch (RuntimeException e) {
            return message;
        }
    }

    /** @return true if {@code style}'s click event was one of ours and has been fully handled. */
    public static boolean tryHandleClick(Style style) {
        if (style == null || !(style.getClickEvent() instanceof ClickEvent.Custom custom)) {
            return false;
        }
        if (!TRANSLATE_ID.equals(custom.id())) {
            return false;
        }
        if (!(custom.payload().orElse(null) instanceof StringTag stringTag) || stringTag.value().isBlank()) {
            return true;
        }
        // Shift or Ctrl (Copy Chat's modifiers) never translates and the click is always consumed; Copy Chat handles
        // it earlier, at the head of ChatScreen.mouseClicked.
        if (CopyChatFeature.isCopyModifierDown()) {
            return true;
        }
        if (!ClickTranslateConfig.getInstance().isEnabled()) {
            // Translate is off: the click is still consumed rather than falling through to vanilla.
            return true;
        }
        // Strip formatting codes and the sender prefix before translating (they feed the translator noise and spoil
        // language detection); the prefix is reattached for display.
        String plain = ChatFormatting.stripFormatting(stringTag.value());
        int colonIdx = plain.indexOf(": ");
        String prefix = colonIdx >= 0 ? plain.substring(0, colonIdx + 2) : "";
        String content = colonIdx >= 0 ? plain.substring(colonIdx + 2) : plain;
        if (content.isBlank()) {
            return true;
        }

        Minecraft client = Minecraft.getInstance();
        String targetCode = ClickTranslateConfig.getInstance().getTargetLanguageCode();
        CompletableFuture.supplyAsync(() -> {
            try {
                return TranslateFeature.translateReadable(content, targetCode);
            } catch (Exception e) {
                LOGGER.warn("Click-to-translate failed", e);
                return (TranslateFeature.TranslationResult) null;
            }
        }, EXECUTOR).thenAccept(result -> client.execute(() -> {
            if (result == null) {
                ModOverlayMessage.show("§c[Killer560's Mod] Translation failed", 3000);
                return;
            }
            String fromCode = result.detectedLanguageCode();
            String fromSuffix = (fromCode == null || fromCode.isBlank())
                    ? "" : " §7(from " + TranslateLanguages.nameForCode(fromCode) + ")";
            String targetName = TranslateLanguages.nameForCode(targetCode);
            // Only the mod's own framing is themed; the translated prefix and text stay in the neutral body color.
            McCompat.chat(client).addClientSystemMessage(ModChat.line("Killer560's Mod → " + targetName,
                    ModChat.text(prefix + result.text()), ModChat.dim(fromSuffix)));
        }));
        return true;
    }

    private ClickTranslateFeature() {
    }
}
