package com.killer560.hub.ragaxe;

import com.killer560.hub.util.ModChat;
import com.killer560.hub.util.PerTickServerClock;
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
 * The one Ragnarock cast detector and the three timers it drives. Your right click with a {@code RAGNAROCK_AXE} starts the channel (damage
 * inside it cancels the cast) and the cooldown. When the channel is through, Hypixel plays a wolf <i>death</i> sound at pitch exactly
 * {@value #CAST_PITCH}: there the strength buff starts, and damage no longer ends it. Channel and buff last {@link #CHANNEL_TICKS} and
 * {@link #BUFF_TICKS} server ticks, so a slow server stretches them; the cooldown is real time, 20 s before the Mage reduction, and
 * Hypixel's "on cooldown for Ns" line corrects it.
 */
public final class RagAxeState {

    static final long CHANNEL_MS = 3_000L;
    private static final long CHANNEL_TICKS = CHANNEL_MS / 50L;
    private static final long BUFF_TICKS = 200L;
    /** The latest the sound comes after the channel's end (your ping). */
    private static final long SOUND_LATE_TICKS = 40L;
    private static final long COOLDOWN_MS = 20_000L;
    /** Hypixel's refusal of a click is here by then: no channel is shown before. */
    private static final long REFUSED_BY_MS = 250L;
    private static final Pattern ON_COOLDOWN = Pattern.compile("^This ability is on cooldown for (\\d{1,3})s\\.$");
    /** The ability's own wolf-death sound pitch. */
    private static final float CAST_PITCH = 1.4920635f;
    private static final Pattern CANCEL =
            Pattern.compile("Ragnarock was cancelled due to (?:being hit|taking damage)!");
    private static final Pattern STRENGTH = Pattern.compile("Strength: \\+(\\d{1,9})");

    /** Your last right click with the axe. */
    private static long clickMs = 0L;
    /** The click whose channel runs (0 = none), its server tick, and the axe's strength then. */
    private static long castMs = 0L;
    private static long castTick = 0L;
    private static int castStrength = 0;
    private static long buffEndTick = 0L;
    private static long cooldownEndMs = 0L;
    private static boolean endAlerted = false;
    private static boolean readyAlerted = false;

    private RagAxeState() {
    }

    static void reset() {
        clickMs = 0L;
        castMs = 0L;
        buffEndTick = 0L;
        cooldownEndMs = 0L;
        endAlerted = false;
        readyAlerted = false;
    }

    /** Your right click: with the axe in hand it starts a channel, unless the cooldown (known to a second after a refusal) still runs. */
    static void onUse() {
        if (!RagAxeConfig.getInstance().isEnabled() || !holdsAxe()) return;
        clickMs = System.currentTimeMillis();
        if (castMs > 0 || clickMs < cooldownEndMs - 1_000L) return;
        castMs = clickMs;
        castTick = PerTickServerClock.now();
        castStrength = loreStrength(Minecraft.getInstance().player.getMainHandItem());
    }

    /** From {@code DungeonAlertsPackets.onSound} (main thread, already Skyblock-gated). */
    static void onSoundPacket(ClientboundSoundPacket packet) {
        RagAxeConfig cfg = RagAxeConfig.getInstance();
        LocalPlayer player = Minecraft.getInstance().player;
        if (!cfg.isEnabled() || player == null || packet.getPitch() != CAST_PITCH) return;
        // After your own click the axe may be put away already: the sound is one ping behind the channel's end.
        if (castMs == 0 && !holdsAxe() || !isWolfDeath(packet.getSound().value().location())) return;
        int strength = (int) ((castMs > 0 ? castStrength : loreStrength(player.getMainHandItem())) * 1.5);
        endCast(castMs > 0 ? castMs : System.currentTimeMillis() - CHANNEL_MS);
        buffEndTick = PerTickServerClock.now() + BUFF_TICKS;
        endAlerted = false;
        if (cfg.isCastAlert()) {
            RagAxeFeature.alert("§aCasted Rag");
        }
        if (cfg.isStrengthMessage()) {
            ModChat.send("Ragnarock", ModChat.text("Gained strength: "), ModChat.value(String.valueOf(strength)));
            if (cfg.isAnnounceStrength()) {
                RagAxeFeature.sendPartyChat("Gained strength from Ragnarock: " + strength);
            }
        }
    }

    /** The channel is over: its cooldown has run since the click. */
    private static void endCast(long clicked) {
        cooldownEndMs = clicked + cooldownMs();
        readyAlerted = false;
        castMs = 0L;
    }

    /** Cancel line: the channel is gone, its cooldown runs on; an earlier cast's buff stays. */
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
        if (castMs > 0) endCast(castMs);
        if (cfg.isCancelAlert()) {
            RagAxeFeature.alert("§cRagnarock Canceled!");
        }
    }

    /** The server refused a click with the axe in hand and says what is left, rounded up to a second. */
    private static void correctCooldown(long leftMs) {
        long now = System.currentTimeMillis();
        // With no fresh click of the axe it is the last item's line, one ping behind your swap.
        if (!holdsAxe() || now - clickMs > 1_000L) return;
        long end = now + leftMs;
        if (castMs > 0 && near(castMs + cooldownMs(), end)) return; // one more click inside the channel
        castMs = 0L;
        if (near(cooldownEndMs, end)) return;
        cooldownEndMs = end;
        readyAlerted = false;
    }

    private static boolean near(long timer, long said) { return Math.abs(said - 500L - timer) <= 1_000L; }

    private static long cooldownMs() {
        return (long) (COOLDOWN_MS * com.killer560.hub.leapmenu.PartyTracker.mageCooldownMultiplier());
    }

    static void tick() {
        RagAxeConfig cfg = RagAxeConfig.getInstance();
        if (!cfg.isEnabled() || !SkyblockGate.allows()) return;
        // Put away inside the channel, or no sound at its end: no buff from that cast.
        if (castMs > 0 && (channelTicks() > 0 ? !holdsAxe() : channelTicks() < -SOUND_LATE_TICKS)) castMs = 0L;
        if (!endAlerted && buffEndTick > 0 && PerTickServerClock.now() >= buffEndTick) {
            endAlerted = true;
            if (cfg.isEndAlert()) {
                RagAxeFeature.alert("§cRagnarock Ended");
            }
        }
        if (!readyAlerted && cooldownEndMs > 0 && cooldownRemainingMs() == 0) {
            readyAlerted = true;
            if (cfg.isReadyAlert()) {
                RagAxeFeature.alert("§aRagnarock Ready");
            }
        }
    }

    // HUD queries: ms left, 0 = inactive

    public static long channelRemainingMs() {
        return castMs == 0 || System.currentTimeMillis() - castMs < REFUSED_BY_MS ? 0L : Math.max(0L, channelTicks() * 50L);
    }

    public static long buffRemainingMs() { return Math.max(0L, (buffEndTick - PerTickServerClock.now()) * 50L); }

    public static long cooldownRemainingMs() { return Math.max(0L, cooldownEndMs - System.currentTimeMillis()); }

    /** Server ticks the channel still runs; below 0 it is through. */
    private static long channelTicks() { return castTick + CHANNEL_TICKS - PerTickServerClock.now(); }

    private static boolean isWolfDeath(Identifier id) {
        for (WolfSoundVariant variant : SoundEvents.WOLF_SOUNDS.values()) {
            if (variant.adultSounds().deathSound().value().location().equals(id)) return true;
        }
        return false;
    }

    private static boolean holdsAxe() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && "RAGNAROCK_AXE".equals(skyblockId(player.getMainHandItem()));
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
