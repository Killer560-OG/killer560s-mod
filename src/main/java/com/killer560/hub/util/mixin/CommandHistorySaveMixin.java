package com.killer560.hub.util.mixin;

import com.killer560.hub.shared.SharedWriter;
import java.nio.file.Path;
import net.minecraft.client.CommandHistory;
import net.minecraft.util.ArrayListDeque;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Sending a command writes command_history.txt off the render thread (a loaded disk blocked it 15 s). */
@Mixin(CommandHistory.class)
public abstract class CommandHistorySaveMixin {

    @Shadow @Final private Path commandsPath;
    @Shadow @Final private ArrayListDeque<String> lastCommands;

    @Inject(method = "save", at = @At("HEAD"), cancellable = true)
    private void killer560smod$saveAsync(CallbackInfo ci) {
        ci.cancel();
        SharedWriter.writeFile(commandsPath, String.join("\n", lastCommands) + (lastCommands.isEmpty() ? "" : "\n"));
    }
}
