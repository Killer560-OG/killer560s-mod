package com.killer560.hub.proxy.mixin;

import com.killer560.hub.proxy.ProxyInstall;
import com.killer560.hub.proxy.config.ProxyConfig;
import io.netty.channel.Channel;
import io.netty.handler.proxy.ProxyHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Puts a SOCKS {@link ProxyHandler} at the head of the client's pipeline so the server connection is tunneled. Targets the anonymous
 * {@code ChannelInitializer} in {@code Connection#connect}: the {@code $1} ordinal must be re-verified after a Minecraft update.
 * {@code remap = false} because {@code initChannel} is a Netty method.
 */
@Mixin(targets = "net.minecraft.network.Connection$1")
public class ChannelInitializerMixin {

    @Inject(method = "initChannel", at = @At("HEAD"), remap = false)
    private void killer560smod$injectProxy(Channel channel, CallbackInfo ci) {
        // Universal proxy (shared by every instance) wins when it's on; otherwise this instance's own proxy.
        ProxyConfig config = ProxyConfig.effective();
        if (!config.isEnabled()) return;
        ProxyHandler handler = config.createHandler();
        if (handler == null) return;
        ProxyInstall.install(channel, handler);
    }
}
