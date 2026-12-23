package com.killer560.hub.util;

import com.killer560.hub.compat.McRender;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * A GUI pipeline drawn with one of the mod's own shaders, {@code shaders/core/<name>.vsh} and {@code .fsh}. It is never
 * registered with {@code RenderPipelines}: vanilla treats every registered pipeline as required, so one shader that is
 * missing or does not compile or link (a driver, a resource pack, another mod) fails the whole resource reload and the
 * game never starts. Here the pipeline is built on first use and compiled once per shader reload; while that fails
 * {@link #get} answers null, logged once, and the caller draws its plain version.
 */
public final class SafePipeline {

    private static final Logger LOGGER = ModLog.get("killer560smod-shaders");
    private static final List<SafePipeline> ALL = new CopyOnWriteArrayList<>();
    /** Vanilla's shader reloads so far ({@code util.mixin.ShaderReloadMixin}); each drops every compiled pipeline. */
    private static int reloads;

    private final String name;
    private final String fallback;
    private final Supplier<RenderPipeline.Builder> base;
    private RenderPipeline pipeline;
    private RenderPipeline usable;
    private int checked = -1;
    private boolean logged;
    /** Null until first used; read by a crashing thread. */
    private volatile String state;

    /** {@code fallback} ends the log line (what the player gets instead); {@code base} is the builder before its location and shaders. */
    public SafePipeline(String name, String fallback, Supplier<RenderPipeline.Builder> base) {
        this.name = name;
        this.fallback = fallback;
        this.base = base;
        ALL.add(this);
    }

    /** A textured GUI quad (position, UV, color). */
    public static SafePipeline textured(String name, String fallback) {
        return new SafePipeline(name, fallback, () -> RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET));
    }

    public static void shadersReloaded() {
        reloads++;
    }

    /** The pipeline while its shader works under the current resources, else null. Render thread; one int compare a frame. */
    public RenderPipeline get() {
        if (checked != reloads) {
            check();
        }
        return usable;
    }

    private void check() {
        checked = reloads;
        usable = null;
        String why;
        try {
            if (FabricLoader.getInstance().isModLoaded("vulkanmod")) {
                state = "off: VulkanMod";
                if (!logged) {
                    logged = true;
                    LOGGER.info("[Shaders] {} is off with VulkanMod; {}", name, fallback);
                }
                return;
            }
            if (pipeline == null) {
                Identifier shader = Identifier.fromNamespaceAndPath("killer560smod", "core/" + name);
                pipeline = base.get().withLocation(Identifier.fromNamespaceAndPath("killer560smod", "pipeline/" + name))
                        .withVertexShader(shader).withFragmentShader(shader).build();
            }
            // Set before compiling: a crash report written from inside the compile then says which shader it was.
            state = "compiling";
            if (McRender.pipelineCompiles(pipeline)) {
                usable = pipeline;
                state = "compiled";
                return;
            }
            why = "it is missing or did not compile or link (the first shader error above says which)";
        } catch (RuntimeException | LinkageError e) {
            why = e.toString();
        }
        state = "off: " + (why.length() > 200 ? why.substring(0, 200) : why);
        if (!logged) {
            logged = true;
            // ERROR on purpose: a release build's logger drops everything below it, and this line is the only trace.
            LOGGER.error("[Shaders] {} is off on Minecraft {}: {}; {}", name, minecraft(), why, fallback);
        }
    }

    /** Every own shader used so far and how it stands, for a crash report; empty when none was used. */
    public static String report() {
        StringBuilder sb = new StringBuilder();
        for (SafePipeline p : ALL) {
            String s = p.state;
            if (s != null) {
                sb.append(sb.isEmpty() ? "Minecraft " + minecraft() : "").append("\n\t").append(p.name).append(": ").append(s);
            }
        }
        return sb.toString();
    }

    /** The running game's version, not the one this jar was built for. */
    private static String minecraft() {
        return FabricLoader.getInstance().getModContainer("minecraft")
                .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("unknown");
    }
}
