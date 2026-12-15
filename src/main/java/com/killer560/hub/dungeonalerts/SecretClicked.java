package com.killer560.hub.dungeonalerts;

import com.killer560.hub.secrets.DungeonState;
import com.killer560.hub.util.ChatObserver;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.phys.AABB;
import com.killer560.hub.util.BlockOutline;

import java.util.ArrayList;
import java.util.List;

/**
 * Secret Clicked and the chest/lever sound mutes. Secret Clicked boxes every secret you collect for {@link #BOX_MS} (the
 * detections Secret Sound uses) and turns the box red, with an anvil sound, on Hypixel's whole "That chest is locked!" line
 * (a prefixed player message cannot forge it). Box On Every Secret (off) draws the gold box on a plain pickup too. Mute
 * Chest / Lever Sounds cancel those server sound packets in a dungeon ({@code DungeonAlertsPacketMixin}).
 */
public final class SecretClicked {

    static final long BOX_MS = 7000L;
    /** A locked line further than this after the click belongs to no box of ours. */
    private static final long LOCKED_WINDOW_MS = 1500L;
    private static volatile int soundsPassed;
    private static final String LOCKED_LINE = com.killer560.hub.util.ChestWindows.LOCKED_LINE;
    private static final float[] GOLD = {1.0f, 0.67f, 0.0f, 0.8f};
    private static final float[] RED = {1.0f, 0.2f, 0.2f, 0.8f};

    private static final class Box {
        final AABB aabb;
        final long atMs;
        boolean locked;

        Box(AABB aabb, long atMs) {
            this.aabb = aabb;
            this.atMs = atMs;
        }
    }

    private static final List<Box> boxes = new ArrayList<>();
    private static int boxesAdded = 0;
    private static int lockedMarked = 0;
    private static int lockedSounds = 0;
    private static long lastSecretMs = 0;
    private static int soundsMuted = 0;
    private static int boxesDrawnFrames = 0;

    private SecretClicked() {
    }

    static void register() {
        ChatObserver.subscribe(SecretClicked::onChat);
    }

    /** Whether Secret Sound's detections must run for this feature. */
    static boolean wanted() {
        return DungeonAlertsConfig.getInstance().isSecretClickedEnabled();
    }

    /** A secret was collected at {@code pos} (called by {@link SecretSound}'s detection). Render thread. */
    static void onSecret(BlockPos pos) {
        if (!wanted() || pos == null) {
            return;
        }
        long now = System.currentTimeMillis();
        lastSecretMs = now; // every click counts for the locked line, also one on a spot that already has a box
        for (Box b : boxes) {
            if (b.aabb.contains(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) && now - b.atMs < BOX_MS) {
                return;
            }
        }
        boxes.add(new Box(new AABB(pos), now));
        boxesAdded++;
    }

    private static void onChat(Component message) {
        if (!wanted() || !DungeonState.isInDungeon() || boxes.isEmpty()) {
            return;
        }
        if (!LOCKED_LINE.equals(ChatObserver.strip(message).trim())) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastSecretMs > LOCKED_WINDOW_MS) {
            return;
        }
        // Every locked line is one more click on a locked chest: the sound plays each time, the box turns red once.
        Box last = boxes.get(boxes.size() - 1);
        if (!last.locked) {
            last.locked = true;
            lockedMarked++;
        }
        playLocked();
    }

    /** The locked-chest sound (Secret Clicked's setting), played once per locked line. */
    static void playLocked() {
        if (wanted() && DungeonAlertsConfig.getInstance().isSecretClickedLockedSound()) {
            lockedSounds++;
            DungeonAlertsFeature.playSound(SoundEvents.ANVIL_LAND, 0.6f, 1.0f);
        }
    }

    static void onWorldRender(LevelRenderContext context) {
        if (boxes.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        boxes.removeIf(b -> now - b.atMs > BOX_MS);
        if (!wanted() || !DungeonState.isInDungeon()) {
            return;
        }
        boolean everySecret = DungeonAlertsConfig.getInstance().isSecretClickedTakenBox();
        boolean precise = DungeonAlertsConfig.getInstance().isSecretClickedPrecise();
        boolean any = false;
        for (Box b : boxes) {
            if (!b.locked && !everySecret) {
                continue; // a secret simply taken shows nothing - see the class doc
            }
            any = true;
            float[] c = b.locked ? RED : GOLD;
            BlockPos exact = precise ? BlockPos.containing(b.aabb.minX, b.aabb.minY, b.aabb.minZ) : null;
            if (com.killer560.hub.util.BoxStyles.SECRET_CLICKED.drawsFill()) {
                BlockOutline.renderFill(context, exact, b.aabb, c[0], c[1], c[2], com.killer560.hub.util.BoxStyles.SECRET_CLICKED.fillAlpha(c[3] * 0.35f));
            }
            if (com.killer560.hub.util.BoxStyles.SECRET_CLICKED.drawsOutline()) BlockOutline.renderLines(context, exact, b.aabb, c[0], c[1], c[2], c[3], 2f);
        }
        if (any) {
            boxesDrawnFrames++;
        }
    }

    static void onWorldChange() {
        boxes.clear();
    }

    /** True to drop this sound packet: a chest or lever sound in a dungeon with its mute on. Render thread. */
    static boolean shouldMute(ClientboundSoundPacket packet) {
        DungeonAlertsConfig cfg = DungeonAlertsConfig.getInstance();
        if (!cfg.isMuteChestSounds() && !cfg.isMuteLeverSounds()) {
            return false;
        }
        if (!DungeonState.isInDungeon() || !com.killer560.hub.util.SkyblockGate.allows()) {
            return false;
        }
        // By id, not identity: a sound sent inline (a direct holder) decodes to a new SoundEvent object.
        net.minecraft.resources.Identifier id = packet.getSound().value().location();
        boolean chest = id.equals(SoundEvents.CHEST_OPEN.location()) || id.equals(SoundEvents.CHEST_CLOSE.location());
        boolean lever = id.equals(SoundEvents.LEVER_CLICK.location());
        if ((chest && cfg.isMuteChestSounds()) || (lever && cfg.isMuteLeverSounds())) {
            // Only the sound OF a chest or lever: Hypixel's "random.click" arrives as block.lever.click and is also the dungeon
            // start countdown's tick, played at the player, not at a lever.
            if (!blockAtSoundIs(packet, chest)) {
                soundsPassed++;
                return false;
            }
            soundsMuted++;
            return true;
        }
        return false;
    }

    /** Whether the block the sound was played in is a chest ({@code chest}) or a lever; a sound is played at its center. */
    private static boolean blockAtSoundIs(ClientboundSoundPacket packet, boolean chest) {
        net.minecraft.client.multiplayer.ClientLevel level = net.minecraft.client.Minecraft.getInstance().level;
        if (level == null) {
            return false;
        }
        BlockPos pos = BlockPos.containing(packet.getX(), packet.getY(), packet.getZ());
        net.minecraft.world.level.block.Block b = level.getBlockState(pos).getBlock();
        return chest ? b instanceof net.minecraft.world.level.block.ChestBlock
                : b instanceof net.minecraft.world.level.block.LeverBlock;
    }

    /** For the testkit: chest/lever sounds let through because no chest or lever was where they played. */
    public static int soundsPassed() {
        return soundsPassed;
    }

    /** For the testkit: boxes added since the client started. */
    public static int boxesAdded() {
        return boxesAdded;
    }

    /** For the testkit: boxes turned red by the locked line. */
    public static int lockedMarked() {
        return lockedMarked;
    }

    /** For the testkit: locked-chest sounds played. */
    public static int lockedSounds() {
        return lockedSounds;
    }

    /** For the testkit: sound packets muted. */
    public static int soundsMuted() {
        return soundsMuted;
    }

    /** For the testkit: frames in which at least one box was drawn. */
    public static int boxesDrawnFrames() {
        return boxesDrawnFrames;
    }

    /** For the testkit: boxes alive now, and how many of them are red. */
    public static String liveBoxes() {
        int red = 0;
        for (Box b : boxes) {
            if (b.locked) {
                red++;
            }
        }
        return boxes.size() + "/" + red;
    }
}
