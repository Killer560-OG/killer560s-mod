package com.killer560.hub.fastleap;

import com.killer560.hub.BuildVariant;
import com.killer560.hub.dungeonclass.DungeonClass;
import com.killer560.hub.fastleap.FastLeapConfig.LeapTarget;
import com.killer560.hub.util.ModChat;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;

/** /hee2 /aee2 /mee2 /bee2 /tee2 and /hee3 .. /tee3 (cheat build only, like Fast Leap): the letter is the class, the number
 *  picks the EE2 (S1 to S2) or EE3 (S2 to S3) leap; the leap's target becomes that class on every Set Class page while
 *  Targets is Set Class, or on the Universal page while it is Universal. */
public final class LeapClassCommands {
    private static final String LETTERS = "hambt";
    private static final DungeonClass[] CLASSES = {DungeonClass.HEALER, DungeonClass.ARCHER, DungeonClass.MAGE,
            DungeonClass.BERSERKER, DungeonClass.TANK};

    private LeapClassCommands() {
    }

    public static void register() {
        if (!BuildVariant.CHEAT_FEATURES_ENABLED) {
            return;
        }
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            for (int i = 0; i < CLASSES.length; i++) {
                for (int ee = 2; ee <= 3; ee++) {
                    DungeonClass c = CLASSES[i];
                    LeapTarget target = ee == 2 ? LeapTarget.S1 : LeapTarget.S2;
                    int num = ee;
                    dispatcher.register(ClientCommands.literal(LETTERS.charAt(i) + "ee" + ee).executes(ctx -> {
                        apply(target, c, num);
                        return 1;
                    }));
                }
            }
        });
    }

    /** Sets {@code target} to {@code clazz} for the Targets mode in use, saves, and says so in chat. */
    public static void apply(LeapTarget target, DungeonClass clazz, int ee) {
        FastLeapConfig cfg = FastLeapConfig.getInstance();
        boolean setClass = cfg.isUseClassTargets();
        if (setClass) {
            for (DungeonClass mine : DungeonClass.values()) {
                cfg.setClassTargetClass(target, mine, clazz);
            }
        } else {
            cfg.setTargetPickClass(target, clazz);
        }
        cfg.save();
        ModChat.send("Fast Leap", ModChat.text("EE" + ee + " leap -> "), ModChat.value(clazz.displayName()),
                ModChat.dim(setClass ? " (all Set Class pages)" : " (Universal)"));
    }
}
