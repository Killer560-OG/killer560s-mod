package com.killer560.hub.fastleap;

import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.fastleap.I4LeapConfig.BackupType;
import com.killer560.hub.fastleap.I4LeapConfig.TargetType;
import com.killer560.hub.util.ModChat;
import net.minecraft.core.BlockPos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I4 leap out, an independent feature. Auto: your own "&lt;you&gt; completed a device!" line while standing in the pre4 box in the F7/M7 boss. Fast Leap: left-click a Spirit Leap in the pre4 box (see {@link FastLeapFeature#onLeftClick()}). Target: a Class, a Player name, or Melody (the last "Name:" in a party line with a Melody progress token such as "1/3" or "33%"), with a Class/Player backup when no melody player is known, they cannot be leapt to or are not in the leap menu. Prevent Inputs: while Auto i4 is on and you are on the i4 pad (x 62-65, z 34-37, |y-127| &lt; 0.5) after the device started, until it completes or you step off, movement keys are held up and mouse clicks, scrolling and camera look are canceled; after an auto/fast i4 leap is requested the block stays until the leap finishes, which runs with {@link LeapManager}'s "block inputs".
 */
public final class I4LeapFeature {

    private static final AABB PRE4_BOX = new AABB(62.0, 127.0, 34.0, 65.0, 130.0, 37.0);
    // The reference I4Helper.devBlocks (same wall as i4sensors)
    private static final List<BlockPos> DEV_BLOCKS = List.of(
            new BlockPos(68, 130, 50), new BlockPos(66, 130, 50), new BlockPos(64, 130, 50),
            new BlockPos(68, 128, 50), new BlockPos(66, 128, 50), new BlockPos(64, 128, 50),
            new BlockPos(68, 126, 50), new BlockPos(66, 126, 50), new BlockPos(64, 126, 50));
    // The 3-row Melody of 0.27.2 is announced as 1/3, 2/3, 33%, 66%/67% - both sets are accepted.
    // "34%" is the reference 1.2.9 MelodyDisplay's ceil(1 * 33.33), which it accepts beside 33%/66%/67%.
    private static final Set<String> MELODY_PROGRESS = Set.of("1/3", "2/3", "33%", "34%", "66%", "67%",
            "1/4", "2/4", "3/4", "25%", "50%", "75%");
    /**
     * The SENDER of a party line, anchored at the line start with Hypixel's party prefix and an optional rank tag. Matching the last name-shaped token anywhere would read the message body, so anyone in public chat typing "Party is 50% done ask Healer_IGN:" could steer the melody target, which drives an automated Spirit Leap in P3.
     */
    private static final Pattern MELODY_PARTY_LINE = Pattern.compile(
            "^Party > (?:\\[[^\\]]+\\] )?([A-Za-z0-9_]{1,16}): (.*)$");
    // The reference deviceDoneRegex, plus an optional suffix (the Terminal Splits appends times)
    private static final Pattern DEVICE_DONE_REGEX = Pattern.compile("^([A-Za-z0-9_]{1,16}) completed a device! \\((.*?)\\)(?:\\s.*)?$");
    private static final int RELIGHT_GRACE_TICKS = 40;
    // Safety: no lit target for this long = stop treating the device as running, so a missed completion line can
    // never keep the player's inputs blocked on the pad.
    private static final int IDLE_DONE_TICKS = 60;

    private static String melodyTarget = null;
    private static boolean deviceStarted = false;
    private static boolean deviceCompleted = false;
    private static int ticksSinceCompleted = 0;
    private static int ticksSinceLit = 0;
    private static boolean lastAnyLit = false;
    private static boolean awaitingLeap = false;

    private I4LeapFeature() {
    }

    static void onWorldChange() {
        melodyTarget = null;
        deviceStarted = false;
        deviceCompleted = false;
        lastAnyLit = false;
        awaitingLeap = false;
    }

    static void onChat(String unformatted) {
        I4LeapConfig cfg = I4LeapConfig.getInstance();
        if (!cfg.isEnabled() || !Floor7Tracker.inF7Boss()) {
            return;
        }
        if (cfg.getTargetType() == TargetType.MELODY) {
            Matcher party = MELODY_PARTY_LINE.matcher(unformatted);
            // The reference ignores a progress line ending in ")"; not copied here, because this mod's own announcement used to end in ")" and friends on older jars would stop counting.
            if (party.matches()) {
                String sender = party.group(1);
                String body = party.group(2);
                for (String token : MELODY_PROGRESS) {
                    if (body.contains(token)) {
                        if (!sender.equalsIgnoreCase(Teammates.selfName())) {
                            melodyTarget = sender;
                            FastLeapFeature.LOGGER.info("[I4Leap] Melody player: {}", sender);
                        }
                        break;
                    }
                }
            }
        }
        Matcher done = DEVICE_DONE_REGEX.matcher(unformatted);
        if (!done.matches() || !done.group(1).equals(Teammates.selfName())) {
            return;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null && isOnPad(player.position())) {
            deviceCompleted = true;
            ticksSinceCompleted = 0;
        }
        if (cfg.isAuto() && isAtPre4()) {
            FastLeapFeature.LOGGER.info("[I4Leap] Own device completed at pre4 -> i4 leap");
            leapToTarget();
        }
    }

    static void tick(Minecraft client) {
        LocalPlayer player = client.player;
        if (awaitingLeap && !LeapManager.isBusy()) {
            awaitingLeap = false;
        }
        if (player == null || client.level == null || !Floor7Tracker.inF7Boss() || !isOnPad(player.position())) {
            deviceStarted = false;
            deviceCompleted = false;
            lastAnyLit = false;
            ticksSinceLit = 0;
            return;
        }
        boolean anyLit = false;
        for (BlockPos pos : DEV_BLOCKS) {
            if (client.level.getBlockState(pos).is(Blocks.EMERALD_BLOCK)) {
                anyLit = true;
                break;
            }
        }
        if (anyLit) {
            deviceStarted = true;
            ticksSinceLit = 0;
        } else if (deviceStarted && !deviceCompleted && ++ticksSinceLit > IDLE_DONE_TICKS) {
            FastLeapFeature.LOGGER.info("[I4Leap] No lit target for {} ticks - treating the device as done", IDLE_DONE_TICKS);
            deviceCompleted = true;
            ticksSinceCompleted = RELIGHT_GRACE_TICKS + 1;
        }
        if (deviceCompleted) {
            ticksSinceCompleted++;
            // a finished device lighting up again (p3sim restart without leaving the pad) is a new attempt
            if (anyLit && !lastAnyLit && ticksSinceCompleted > RELIGHT_GRACE_TICKS) {
                deviceCompleted = false;
            }
        }
        lastAnyLit = anyLit;
    }

    /** True when a left click with a Spirit Leap should do the i4 fast leap. */
    static boolean wantsFastLeap() {
        I4LeapConfig cfg = I4LeapConfig.getInstance();
        return cfg.isEnabled() && cfg.isFastLeap() && isAtPre4();
    }

    /** "Prevent Inputs" state (movement keys, clicks, scroll, camera). The device-running part applies only while Auto i4 is on: otherwise the player must shoot and could never finish the device or leave the pad (a hard lock). */
    public static boolean blocksInput() {
        I4LeapConfig cfg = I4LeapConfig.getInstance();
        if (!cfg.isEnabled() || !cfg.isPreventInputs()) {
            return false;
        }
        return awaitingLeap || autoI4StillShooting();
    }

    /** The device on your pad has started and not completed while Auto i4 is on (it still has shots to do). */
    static boolean autoI4StillShooting() {
        return deviceStarted && !deviceCompleted
                && com.killer560.hub.modules.Modules.installed("i4sensors")
                && com.killer560.hub.i4sensors.I4SensorsConfig.getInstance().isAutoI4Enabled();
    }

    /** The reference {@code leapToPre4Target}. */
    static void leapToTarget() {
        I4LeapConfig cfg = I4LeapConfig.getInstance();
        boolean block = cfg.isPreventInputs();
        switch (cfg.getTargetType()) {
            case CLASS -> {
                DungeonClass clazz = cfg.getTargetClass();
                if (clazz == null) {
                    ModChat.send("I4 Leap", ModChat.bad("No target class set"));
                    return;
                }
                LeapManager.leap(clazz, block, false, false);
            }
            case PLAYER -> {
                if (cfg.getTargetName().isBlank()) {
                    ModChat.send("I4 Leap", ModChat.bad("No target player set"));
                    return;
                }
                LeapManager.leap(cfg.getTargetName(), block, false, false);
            }
            default -> {
                LeapManager.Target backup = resolveBackup(cfg);
                String melody = melodyTarget;
                if (melody != null) {
                    LeapManager.leap(melody, backup, block, false, false);
                } else if (backup != null) {
                    FastLeapFeature.LOGGER.info("[I4Leap] No melody player known - using backup {}", backup.name());
                    LeapManager.leap(backup.name(), block, false, false);
                } else {
                    ModChat.send("I4 Leap", ModChat.text("No melody player known and no backup set"));
                    return;
                }
            }
        }
        awaitingLeap = LeapManager.isBusy();
    }

    private static LeapManager.Target resolveBackup(I4LeapConfig cfg) {
        if (cfg.getBackupType() == BackupType.CLASS) {
            return cfg.getBackupClass() == null ? null : LeapManager.resolveClass(cfg.getBackupClass());
        }
        return cfg.getBackupName().isBlank() ? null : LeapManager.resolveName(cfg.getBackupName());
    }

    private static boolean isAtPre4() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player != null && Floor7Tracker.inF7Boss() && PRE4_BOX.contains(player.position());
    }

    private static boolean isOnPad(Vec3 p) {
        return Math.abs(p.y - 127.0) < 0.5 && p.x >= 62.0 && p.x <= 65.0 && p.z >= 34.0 && p.z <= 37.0;
    }
}
