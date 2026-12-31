package com.killer560.hub.bugreport;

import com.killer560.hub.util.EventRing;
import com.killer560.hub.util.ModLog;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.network.Connection;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.io.InputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Names what in the client can have kept a click on an entity from going out: the last class that read the packet, and
 * every mixin able to cancel on the way it takes. Worked out once per stage, off the render thread, and only after a
 * click was lost.
 */
final class ClickBlame {

    private static final Logger LOGGER = ModLog.get("killer560smod-events");
    private static final String OURS = "com.killer560.hub.";
    /** By stage: [0] no packet was made, [1] the packet was made and dropped. */
    private static final String[] HOOKS = new String[2];

    private ClickBlame() {
    }

    /** Client thread. {@code reader} is the last class seen reading the packet, or null; {@code log} puts it in the game log too. */
    static void lost(boolean packetMade, int entity, String what, String reader, boolean log) {
        int stage = packetMade ? 1 : 0;
        Thread.startVirtualThread(() -> {
            String hooks = hooks(stage);
            String line = what + (reader == null ? "" : ", last read by " + reader) + ", can be canceled by " + hooks;
            EventRing.rec(EventRing.K_OUT, packetMade ? 11 : 12, entity, EventRing.text(line), 0, 0);
            if (log) LOGGER.info("[EventLog] a click on entity {} {}: {}", entity, packetMade ? "was not sent" : "made no packet", line);
        });
    }

    private static synchronized String hooks(int stage) {
        if (HOOKS[stage] == null) {
            Set<String> out = new LinkedHashSet<>();
            try {
                if (stage == 0) {
                    listeners(out, UseEntityCallback.EVENT);
                    listeners(out, AttackEntityCallback.EVENT);
                    mixins(out, Minecraft.class, Set.of("startUseItem", "startAttack"));
                    mixins(out, MultiPlayerGameMode.class, Set.of("interact", "attack"));
                }
                mixins(out, ClientCommonPacketListenerImpl.class, Set.of("send"));
                mixins(out, Connection.class, Set.of("send", "sendPacket", "doSendPacket"));
            } catch (Throwable t) { // a class of another mod that does not load here must not lose the rest
                out.add("(cut short: " + t + ")");
            }
            // other mods' first, ours last and short: a report's event line keeps only its first 220 letters
            List<String> named = new ArrayList<>();
            out.stream().filter(n -> !n.startsWith(OURS)).forEach(named::add);
            out.stream().filter(n -> n.startsWith(OURS)).map(n -> "our " + n.substring(n.lastIndexOf('.') + 1)).forEach(named::add);
            HOOKS[stage] = named.isEmpty() ? "nothing known" : String.join(", ", named);
        }
        return HOOKS[stage];
    }

    /** The mixins merged into {@code target} that can stop one of {@code methods}: read from their own class files. */
    private static void mixins(Set<String> out, Class<?> target, Set<String> methods) {
        Set<String> seen = new HashSet<>();
        for (Method m : target.getDeclaredMethods()) {
            MixinMerged merged = m.getAnnotation(MixinMerged.class);
            if (merged == null || !seen.add(merged.mixin()) || merged.mixin().startsWith("net.fabricmc.") || merged.mixin().startsWith("com.killer560.hub.bugreport.")) {
                continue;
            }
            try (InputStream in = target.getClassLoader().getResourceAsStream(merged.mixin().replace('.', '/') + ".class")) {
                if (in == null) {
                    continue;
                }
                ClassNode node = new ClassNode();
                new ClassReader(in).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
                if (node.methods.stream().anyMatch(n -> stops(n, methods))) {
                    out.add(merged.mixin());
                }
            } catch (java.io.IOException | RuntimeException unreadable) {
                out.add(merged.mixin() + " (unread)");
            }
        }
    }

    private static boolean stops(MethodNode m, Set<String> methods) {
        if (m.visibleAnnotations == null) {
            return false;
        }
        for (AnnotationNode a : m.visibleAnnotations) {
            String kind = Type.getType(a.desc).getClassName();
            kind = kind.substring(kind.lastIndexOf('.') + 1);
            boolean stops = switch (kind) {
                case "Inject" -> Boolean.TRUE.equals(value(a, "cancellable"));
                case "Redirect", "WrapOperation", "WrapMethod", "WrapWithCondition", "Overwrite" -> true;
                default -> false;
            };
            if (stops && (kind.equals("Overwrite") ? methods.contains(m.name) : names(value(a, "method"), methods))) {
                return true;
            }
        }
        return false;
    }

    private static boolean names(Object targets, Set<String> methods) {
        return targets instanceof List<?> l && l.stream().map(String::valueOf)
                .map(s -> s.substring(s.lastIndexOf(';', Math.max(0, s.indexOf('('))) + 1).replaceAll("[(*].*", ""))
                .anyMatch(methods::contains);
    }

    private static Object value(AnnotationNode a, String key) {
        for (int i = 0; a.values != null && i + 1 < a.values.size(); i += 2) {
            if (key.equals(a.values.get(i))) {
                return a.values.get(i + 1);
            }
        }
        return null;
    }

    /** The classes behind a Fabric event's listeners; Fabric has no way to ask for them. */
    private static void listeners(Set<String> out, Object event) throws ReflectiveOperationException {
        Field f = event.getClass().getDeclaredField("handlers");
        f.setAccessible(true);
        Object handlers = f.get(event);
        for (int i = 0; i < Array.getLength(handlers); i++) {
            String name = Array.get(handlers, i).getClass().getName().replaceAll("\\$\\$Lambda.*", "");
            if (!name.startsWith("net.fabricmc.")) {
                out.add(name);
            }
        }
    }

    /** The first class on the stack outside Minecraft, the loader and this package: who is reading the packet now. */
    static String caller() {
        return StackWalker.getInstance().walk(s -> s.map(StackWalker.StackFrame::getClassName)
                .filter(n -> !n.startsWith("net.minecraft.") && !n.startsWith("java.") && !n.startsWith("jdk.") && !n.startsWith("kotlin.")
                        && !n.startsWith("com.killer560.hub.bugreport."))
                .findFirst().orElse(null));
    }
}
