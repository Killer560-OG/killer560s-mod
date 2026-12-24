package com.killer560.hub.ragaxe;

import com.killer560.hub.util.FeatureGuard;
import com.killer560.hub.hud.BasicHud;
import com.killer560.hub.hud.HudEditorScreen;
import com.killer560.hub.hud.HudSeen;
import com.killer560.hub.hud.HudVisibility;
import com.killer560.hub.hud.HudElement;
import com.killer560.hub.hud.HudElementRegistry;
import com.killer560.hub.util.ChatObserver;
import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PerTickServerClock;
import com.killer560.hub.util.SkyblockGate;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import org.slf4j.Logger;
import com.killer560.hub.util.ModLog;

import java.util.List;
import java.util.Locale;
import com.killer560.hub.compat.McCompat;
import com.killer560.hub.gui.ThemeAccent;

/**
 * Rag Axe: Ragnarock cast detection, channel / buff / cooldown timers and the built-in "rag now" prompts for F7-M7 and F5/M5.
 * {@code ragnarock_timer} and {@code ragnarock_m7_alert} keep their HUD ids so existing editor positions survive. Everything ships OFF;
 * informational only, nothing is sent to the server except the optional party-chat strength line.
 */
public final class RagAxeFeature {

    static final Logger LOGGER = ModLog.get("killer560smod-ragaxe");

    /** The exact delays/pitches for the M7 rag cue (vol 0.25). */
    private static final long[] CUE_DELAYS_MS = {0L, 120L, 240L, 400L, 520L, 640L, 780L};
    private static final float[] CUE_PITCHES = {1.22f, 1.13f, 1.29f, 1.60f, 1.60f, 1.72f, 1.89f};
    /** How long the "rag" text stays up. */
    private static final int PROMPT_TICKS = 40;

    private static int promptTicks = 0;
    private static long cueStartMs = -1L;
    private static int cuePlayed = 0;
    private static Object lastLevel = null;

    private RagAxeFeature() {
    }

    public static void register() {
        RagAxeConfig.getInstance();
        PerTickServerClock.register();
        RagAxePrompts.register();
        RagAxePrompts.reset();
        ChatObserver.subscribe(RagAxeFeature::onChat);
        UseItemCallback.EVENT.register((player, level, hand) -> onUse(player));
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> onUse(player));
        ClientTickEvents.END_CLIENT_TICK.register(FeatureGuard.end("RagAxeFeature", client -> tick(client)));
        for (HudElement element : hudElements()) {
            net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry.addLast(
                    Identifier.fromNamespaceAndPath("killer560smod", "ragaxe_" + element.id()),
                    (graphics, deltaTracker) -> drawInGame(graphics, element));
        }
        LOGGER.debug("[RagAxe] Registered (master and all prompts default OFF)");
    }

    /** The lead registers these into this mod's {@link HudElementRegistry} so the HUD editor can move them. */
    public static List<HudElement> hudElements() { return List.of(TIMERS_HUD, PROMPT_HUD); }

    private static InteractionResult onUse(Player player) {
        if (player == Minecraft.getInstance().player) RagAxeState.onUse();
        return InteractionResult.PASS;
    }

    private static void onChat(Component message) {
        if (!RagAxeConfig.getInstance().isEnabled()) return;
        // Stripped once for both readers.
        String plain = ChatObserver.strip(message).trim();
        RagAxeState.onChat(plain);
        RagAxePrompts.onChat(plain);
    }

    private static void tick(Minecraft client) {
        if (client.level != lastLevel) {
            lastLevel = client.level;
            RagAxeState.reset();
            RagAxePrompts.reset();
            promptTicks = 0;
            cueStartMs = -1L;
        }
        if (promptTicks > 0) {
            promptTicks--;
        }
        if (cueStartMs >= 0) {
            long elapsed = System.currentTimeMillis() - cueStartMs;
            while (cuePlayed < CUE_DELAYS_MS.length && elapsed >= CUE_DELAYS_MS[cuePlayed]) {
                playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 0.25f, CUE_PITCHES[cuePlayed]);
                cuePlayed++;
            }
            if (cuePlayed >= CUE_DELAYS_MS.length) {
                cueStartMs = -1L;
            }
        }
        RagAxeState.tick();
        RagAxePrompts.clientTick();
    }

    /** Entry point from {@code dungeonalerts.DungeonAlertsPackets.onSound} (main thread, Skyblock-gated).
     *  Routed through that existing bridge on purpose - one sound-packet mixin for the whole mod. */
    public static void onSoundPacket(ClientboundSoundPacket packet) { RagAxeState.onSoundPacket(packet); }


    static void showPrompt(String what, boolean sound, boolean title) {
        promptTicks = PROMPT_TICKS;
        if (sound) {
            cueStartMs = System.currentTimeMillis();
            cuePlayed = 0;
        }
        if (title) {
            showTitle(RagAxeConfig.getInstance().getPromptText(), "", 0, PROMPT_TICKS, 5);
        }
    }

    /** The {@code alert}: title, 0/20/5 ticks, NOTE_BLOCK_PLING vol 1 pitch 1. */
    static void alert(String title) {
        showTitle(title, "", 0, 20, 5);
        playSound(SoundEvents.NOTE_BLOCK_PLING.value(), 1f, 1f);
    }

    private static void showTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        Minecraft client = Minecraft.getInstance();
        McCompat.setTimes(client, fadeIn, stay, fadeOut);
        McCompat.setTitle(client, Component.literal(title));
        McCompat.setSubtitle(client, Component.literal(subtitle));
    }

    private static void playSound(SoundEvent sound, float volume, float pitch) {
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> client.getSoundManager().play(SimpleSoundInstance.forUI(sound, pitch, volume)));
    }

    static void sendPartyChat(String message) {
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) {
            com.killer560.hub.util.OutgoingChat.command("pc " + message);
        }
    }


    private static boolean editorOpen() { return McCompat.screen(Minecraft.getInstance()) instanceof HudEditorScreen; }

    private static void drawInGame(GuiGraphicsExtractor graphics, HudElement element) {
        Minecraft client = Minecraft.getInstance();
        // menuOpen(), not "screen != null": chat must not hide these, the HUD editor still does.
        if (client.player == null || HudVisibility.menuOpen() || McCompat.hudHidden(client) || !SkyblockGate.allows()
                || !element.isEnabledInSettings()) {
            // Off: its render draws nothing, so do not resolve its position and pose every frame either.
            return;
        }
        HudElementRegistry.drawAt(graphics, element);
    }

    /** Up to three optional lines, each its own setting: channel wind-up, buff remaining, cooldown remaining. */
    public static final HudElement TIMERS_HUD = new BasicHud("ragnarock_timer", "Ragnarock Timers", 10, 100) {
        /** The rows drawn right now as {label, value}; render() and the box both read it. */
        private java.util.List<String[]> rows() {
            RagAxeConfig cfg = RagAxeConfig.getInstance();
            boolean example = editorOpen();
            java.util.List<String[]> out = new java.util.ArrayList<>(3);
            if (!example && !cfg.isEnabled()) return out;
            if (cfg.isChannelTimer()) {
                addRow(out, "Rag in: ", example ? 2_400L : RagAxeState.channelRemainingMs());
            }
            if (cfg.isBuffTimer()) {
                addRow(out, "Ragnarock: ", example ? 7_300L : RagAxeState.buffRemainingMs());
            }
            if (cfg.isCooldownTimer()) {
                addRow(out, "Rag CD: ", example ? 12_100L : RagAxeState.cooldownRemainingMs());
            }
            return out;
        }

        private void addRow(java.util.List<String[]> out, String label, long left) {
            if (left > 0) {
                out.add(new String[]{label, String.format(Locale.US, "%.1fs", left / 1000.0)});
            }
        }

        @Override
        public int width() {
            Font font = Minecraft.getInstance().font;
            int w = 1;
            for (String[] r : rows()) {
                w = Math.max(w, 1 + font.width(r[0]) + font.width(r[1]));
            }
            return w;
        }

        @Override
        public int height() {
            // Rows sit one unit in from the corner (the +1 in line()).
            return 1 + com.killer560.hub.hud.HudText.height(rows().size(), 10);
        }

        @Override
        public boolean isEnabledInSettings() { return RagAxeConfig.getInstance().isEnabled(); }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            java.util.List<String[]> rows = rows();
            for (int row = 0; row < rows.size(); row++) {
                line(graphics, x, y + row * 10, rows.get(row)[0], rows.get(row)[1]);
            }
            // All three rows are optional, so the row count is the only honest "did anything land on screen" answer.
            if (!rows.isEmpty()) {
                HudSeen.markDrawn(id());
            }
        }

        private void line(GuiGraphicsExtractor graphics, int x, int y, String label, String value) {
            Font font = Minecraft.getInstance().font;
            graphics.text(font, label, x + 1, y + 1, ThemeAccent.onDark(ThemeAccent.accent(0xFF000000 | ModChat.ORANGE)), true);
            graphics.text(font, value, x + 1 + font.width(label), y + 1, ThemeAccent.onDark(ThemeAccent.light(0xFF000000 | ModChat.LIGHT_ORANGE)), true);
        }
    };

    /** The centered "rag" text, now driven by every prompt rather than just the Wither King line. */
    public static final HudElement PROMPT_HUD = new HudElement() {
        @Override
        public String id() { return "ragnarock_m7_alert"; }

        @Override
        public String displayName() { return "Rag Prompt"; }

        @Override
        public int defaultX() { return Minecraft.getInstance().getWindow().getGuiScaledWidth() / 2 - 10; }

        @Override
        public int defaultY() {
            int h = Minecraft.getInstance().getWindow().getGuiScaledHeight();
            // The 0.444h is Room Alerts' default row; one text line lower so the two centered alerts don't stack.
            return (int) (h / 2f - h * 0.056f) + 12;
        }

        @Override
        public int width() {
            // The prompt text as drawn, one unit in from the corner.
            return 1 + Minecraft.getInstance().font.width(RagAxeConfig.getInstance().getPromptText());
        }

        @Override
        public int height() { return 1 + com.killer560.hub.hud.HudText.ROW; }

        @Override
        public boolean isEnabledInSettings() {
            // Setting only - F7/M7 is the draw stamp's half of the answer.
            return RagAxeConfig.getInstance().isEnabled();
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y) {
            RagAxeConfig cfg = RagAxeConfig.getInstance();
            boolean example = editorOpen();
            if (!example && (promptTicks <= 0 || !cfg.isEnabled())) return;
            HudSeen.markDrawn(id());
            graphics.text(Minecraft.getInstance().font, cfg.getPromptText(), x + 1, y + 1, 0xFFFFFFFF, true);
        }
    };
}
