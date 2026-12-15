package com.killer560.hub.ragaxe;

import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.SkyblockGate;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.animal.wolf.WolfSoundVariant;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one Ragnarock cast detector and the three timers it drives: a wolf <i>death</i> sound at pitch exactly {@value #CAST_PITCH} while holding a
 * {@code RAGNAROCK_AXE}. {@link #CHANNEL_MS} 3000 is the wind-up (damage inside it cancels the buff), {@link #BUFF_MS} 10000 the strength buff.
 * The cooldown is the base 20 s after the Mage reduction; Hypixel's "on cooldown for Ns" line corrects it.
 * Whether the cast sound marks the channel START (the default) or the buff is unverified; {@link RagAxeConfig#isSoundIsBuffStart()} flips it.
 */
public final class RagAxeState {

    static final long CHANNEL_MS = 3_000L;
    static final long BUFF_MS = 10_000L;
    private static final long COOLDOWN_MS = 20_000L;
    private static final Pattern ON_COOLDOWN = Pattern.compile("^This ability is on cooldown for (\\d{1,3})s\\.$");
    /** The ability's own wolf-death sound pitch. */
    private static final float CAST_PITCH = 1.4920635f;
    private static final Pattern CANCEL =
            Pattern.compile("Ragnarock was cancelled due to (?:being hit|taking damage)!");
    private static final Pattern STRENGTH = Pattern.compile("Strength: \\+(\\d{1,9})");

    private static long buffStartMs = 0L;
    private static long buffEndMs = 0L;
    private static long cooldownEndMs = 0L;
    private static boolean partyAnnounced = false;
    private static boolean endAlerted = false;
    private static boolean readyAlerted = false;

    private RagAxeState() {
    }

    static void reset() {
        buffStartMs = 0L;
        buffEndMs = 0L;
        cooldownEndMs = 0L;
        partyAnnounced = false;
        endAlerted = false;
        readyAlerted = false;
    }


    /** From {@code DungeonAlertsPackets.onSound} (main thread, already Skyblock-gated). */
    static void onSoundPacket(ClientboundSoundPacket packet) {
        RagAxeConfig cfg = RagAxeConfig.getInstance();
        LocalPlayer player = Minecraft.getInstance().player;
        if (!cfg.isEnabled() || player == null || packet.getPitch() != CAST_PITCH) return;
        ItemStack held = player.getMainHandItem();
        if (!"RAGNAROCK_AXE".equals(skyblockId(held)) || !isWolfDeath(packet.getSound().value().location())) return;
        long now = System.currentTimeMillis();
        int strength = (int) (loreStrength(held) * 1.5);
        buffStartMs = cfg.isSoundIsBuffStart() ? now : now + CHANNEL_MS;
        buffEndMs = buffStartMs + BUFF_MS;
        cooldownEndMs = now + (long) (COOLDOWN_MS * com.killer560.hub.leapmenu.PartyTracker.mageCooldownMultiplier());
        partyAnnounced = false;
        endAlerted = false;
        readyAlerted = false;
        if (cfg.isCastAlert()) {
            RagAxeFeature.alert("§aCasted Rag");
        }
        // Said at the cast, not when the channel ends: the number is known from the axe's lore already.
        if (cfg.isStrengthMessage()) {
            ModChat.send("Ragnarock", ModChat.text("Gained strength: "), ModChat.value(String.valueOf(strength)));
            if (cfg.isAnnounceStrength()) {
                partyAnnounced = true;
                RagAxeFeature.sendPartyChat("Gained strength from Ragnarock: " + strength);
            }
        }
    }

    /** Cancel line: the channel (and the buff) is gone; the cooldown started at the cast and keeps running. */
    static void onChat(String plain) {
        RagAxeConfig cfg = RagAxeConfig.getInstance();
        // Deliberately NOT gated on isCancelAlert(): that setting only controls the title/sound. The state
        // clear has to happen either way, or a canceled rag would still run the buff and end timers.
        if (!cfg.isEnabled()) return;
        Matcher cooldown = ON_COOLDOWN.matcher(plain);
        if (cooldown.matches()) {
            correctCooldown(Long.parseLong(cooldown.group(1)) * 1000L);
            return;
        }
        if (!CANCEL.matcher(plain).matches()) return;
        buffStartMs = 0L;
        buffEndMs = 0L;
        endAlerted = true;
        if (partyAnnounced) {
            partyAnnounced = false;
            RagAxeFeature.sendPartyChat("Ragnarock canceled");
        }
        if (cfg.isCancelAlert()) {
            RagAxeFeature.alert("§cRagnarock Canceled!");
        }
    }


    /** The server's own remaining time, when it answers a click with the axe in hand and the timer is off by over a second. */
    private static void correctCooldown(long leftMs) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || !"RAGNAROCK_AXE".equals(skyblockId(player.getMainHandItem()))) return;
        if (Math.abs(cooldownRemainingMs() - leftMs) <= 1_000L) return;
        cooldownEndMs = System.currentTimeMillis() + leftMs;
        readyAlerted = false;
    }

    static void tick() {
        RagAxeConfig cfg = RagAxeConfig.getInstance();
        if (!cfg.isEnabled() || !SkyblockGate.allows()) return;
        long now = System.currentTimeMillis();
        if (!endAlerted && buffEndMs > 0 && now >= buffEndMs) {
            endAlerted = true;
            if (cfg.isEndAlert()) {
                RagAxeFeature.alert("§cRagnarock Ended");
            }
        }
        if (!readyAlerted && cooldownEndMs > 0 && now >= cooldownEndMs) {
            readyAlerted = true;
            if (cfg.isReadyAlert()) {
                RagAxeFeature.alert("§aRagnarock Ready");
            }
        }
    }

    // HUD queries: ms left, 0 = inactive

    public static long channelRemainingMs() {
        long left = buffStartMs - System.currentTimeMillis();
        return buffStartMs > 0 && left > 0 ? left : 0L;
    }

    public static long buffRemainingMs() {
        long now = System.currentTimeMillis();
        return buffEndMs <= 0 || now < buffStartMs || now >= buffEndMs ? 0L : buffEndMs - now;
    }

    public static long cooldownRemainingMs() {
        long left = cooldownEndMs - System.currentTimeMillis();
        return cooldownEndMs > 0 && left > 0 ? left : 0L;
    }

    private static boolean isWolfDeath(Identifier id) {
        for (WolfSoundVariant variant : SoundEvents.WOLF_SOUNDS.values()) {
            if (variant.adultSounds().deathSound().value().location().equals(id)) return true;
        }
        return false;
    }

    private static String skyblockId(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = com.killer560.hub.util.ItemNbt.view(data);
        return tag.getStringOr("id", null);
    }

    /** The buff is 1.5x the axe's own "Strength: +N" lore line. */
    private static int loreStrength(ItemStack stack) {
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null) return 0;
        for (Component line : lore.lines()) {
            String plain = ChatFormatting.stripFormatting(line.getString());
            if (plain != null && plain.startsWith("Strength:")) {
                Matcher m = STRENGTH.matcher(plain);
                return m.find() ? Integer.parseInt(m.group(1)) : 0;
            }
        }
        return 0;
    }
}
