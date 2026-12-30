package com.killer560.hub.proxy.mixin;

import com.killer560.hub.proxy.ProxyInstall;
import com.killer560.hub.proxy.config.ProxyConfig;
import java.net.InetSocketAddress;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.server.network.EventLoopGroupHolder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Vanilla retries a failed status ping with its own connection that skips {@code Connection$1}, so it would reach the
 * server with the real address. While the proxy is on, that retry does not happen.
 * <p>Priority above 1000: other mods overwrite this method at 1000, and Mixin refuses an injector of the same priority
 * there, which in a required config is a crash when the server list opens.
 */
@Mixin(value = ServerStatusPinger.class, priority = 1100)
public class LegacyPingMixin {

    @Inject(method = "pingLegacyServer", at = @At("HEAD"), cancellable = true)
    private void killer560smod$noDirectPing(InetSocketAddress address, ServerAddress server, ServerData data,
            EventLoopGroupHolder group, CallbackInfo ci) {
        ProxyConfig config = ProxyConfig.effective();
        if (config.isEnabled() && config.hasValidAddress() && !ProxyInstall.isLocal(address)) ci.cancel();
    }
}
