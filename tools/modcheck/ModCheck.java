import com.killer560.hub.modules.pack.ModuleSet;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * The build's module check (gradle task modcheck; docs/MODULES.md). Reads modules/*.json and every compiled class's
 * constant pool and reports: descriptor problems, classes no module owns, and references from a module to one it does
 * not require. Warn-only, except for a module whose descriptor says "strict": true, and for a mixin of a module left out
 * of some jars that calls a module which stays (exit 1).
 * The build compiles and calls it itself; by hand: java -cp <classes>;<gson> ModCheck.java <modules dir> <resources dir> <report> <classes dir>...
 */
public class ModCheck {

    private static final String ROOT = ModuleSet.CLASS_ROOT;

    public static void main(String[] args) throws IOException {
        if (!run(args)) {
            System.exit(1);
        }
    }

    /** False when the build must fail. */
    public static boolean run(String[] args) throws IOException {
        ModuleSet set = ModuleSet.load(Path.of(args[0]));
        List<String> problems = new ArrayList<>(set.problems());
        Map<String, Set<String>> refs = new TreeMap<>();
        for (int i = 3; i < args.length; i++) {
            Path base = Path.of(args[i], ROOT);
            if (!Files.isDirectory(base)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(base)) {
                walk.filter(f -> f.toString().endsWith(".class")).toList().parallelStream().forEach(p -> {
                    String rel = base.relativize(p).toString().replace('\\', '/');
                    Set<String> named = classRefs(p);
                    synchronized (refs) {
                        refs.computeIfAbsent(top(rel.substring(0, rel.length() - 6)), k -> new TreeSet<>()).addAll(named);
                    }
                });
            }
        }

        Map<String, String> owner = new HashMap<>();
        Set<String> unowned = new TreeSet<>();
        for (String c : refs.keySet()) {
            String id = set.ownerOfClass(c);
            if (id == null) {
                unowned.add(c.contains("/") ? c.substring(0, c.lastIndexOf('/')) : c);
            } else {
                owner.put(c, id);
            }
        }
        unowned.forEach(p -> problems.add("package " + p + " has no module: add a modules/<id>.json that claims it"));
        for (ModuleSet.Module m : set.modules()) {
            for (String c : m.classes()) {
                if (!refs.containsKey(c)) {
                    problems.add("modules/" + m.id() + ".json: owned class " + c + " does not exist");
                }
            }
            String entry = m.entry().replace('.', '/');
            if (!entry.isEmpty() && !(entry.startsWith(ROOT) && m.id().equals(owner.get(entry.substring(ROOT.length()))))) {
                problems.add("modules/" + m.id() + ".json: entry " + m.entry() + " is not a class of this module");
            }
        }

        // module pair -> referencing class -> the classes it names on the other side
        Map<String, Map<String, Set<String>>> undeclared = new TreeMap<>();
        Map<String, Set<String>> allowed = new HashMap<>();
        Map<String, Integer> classCount = new TreeMap<>();
        for (Map.Entry<String, Set<String>> e : refs.entrySet()) {
            String from = owner.get(e.getKey());
            if (from == null) {
                continue;
            }
            classCount.merge(from, 1, Integer::sum);
            Set<String> ok = allowed.computeIfAbsent(from, id -> new HashSet<>(set.closure(List.of(id), new ArrayList<>())));
            for (String ref : e.getValue()) {
                String to = owner.get(ref);
                if (to != null && !ok.contains(to)) {
                    undeclared.computeIfAbsent(from + " -> " + to, k -> new TreeMap<>())
                            .computeIfAbsent(e.getKey(), k -> new TreeSet<>()).add(ref);
                }
            }
        }

        Map<String, Integer> mixinCount = new TreeMap<>();
        try (Stream<Path> res = Files.list(Path.of(args[1]))) {
            for (Path p : res.filter(f -> f.getFileName().toString().endsWith(".mixins.json")).toList()) {
                String id = set.ownerOfMixinConfig(Files.readAllBytes(p));
                if (id == null) {
                    problems.add("mixin config " + p.getFileName() + " has no module");
                } else {
                    mixinCount.merge(id, 1, Integer::sum);
                }
            }
        }

        StringBuilder report = new StringBuilder("modcheck report\n\n");
        boolean fail = false;
        for (ModuleSet.Module m : set.modules()) {
            report.append(m.id()).append(": ").append(classCount.getOrDefault(m.id(), 0)).append(" classes, ")
                    .append(mixinCount.getOrDefault(m.id(), 0)).append(" mixin configs")
                    .append(m.strict() ? ", strict\n" : "\n");
        }
        report.append('\n');
        for (String p : problems) {
            report.append("PROBLEM ").append(p).append('\n');
            System.out.println("modcheck: WARN " + p);
        }
        for (Map.Entry<String, Map<String, Set<String>>> pair : undeclared.entrySet()) {
            String from = pair.getKey().substring(0, pair.getKey().indexOf(' '));
            String target = pair.getKey().substring(pair.getKey().lastIndexOf(' ') + 1);
            // A strict module may name an id it lists as optional; it asks Modules.installed first.
            boolean strict = set.get(from).strict() && !set.get(from).optional().contains(target);
            fail |= strict;
            int names = pair.getValue().values().stream().mapToInt(Set::size).sum();
            String line = pair.getKey() + ": " + pair.getValue().size() + " classes name " + names
                    + " classes of a module theirs does not require";
            System.out.println("modcheck: " + (strict ? "ERROR " : "WARN ") + line + (strict ? "" : " (warn-only)"));
            report.append('\n').append(line).append('\n');
            pair.getValue().forEach((c, to) -> report.append("  ").append(c).append(" -> ").append(String.join(", ", to)).append('\n'));
        }
        // A jar without a removed module loses its mixins, so none of them may feed a module that stays.
        for (Map.Entry<String, Set<String>> e : refs.entrySet()) {
            String from = owner.get(e.getKey());
            if (from == null || !e.getKey().contains("/mixin/") || set.get(from).omitFrom().isEmpty()) {
                continue;
            }
            for (String ref : e.getValue()) {
                String to = owner.get(ref);
                if (to != null && !to.equals("core") && set.get(to).omitFrom().isEmpty()) {
                    String line = e.getKey() + " (module " + from + ", left out of some jars) calls " + ref + " (module " + to
                            + "): move that hook into a mixin of " + to;
                    System.out.println("modcheck: ERROR " + line);
                    report.append("ERROR ").append(line).append('\n');
                    fail = true;
                }
            }
        }
        Path out = Path.of(args[2]);
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
        System.out.println("modcheck: " + refs.size() + " classes, " + set.modules().size() + " modules, "
                + problems.size() + " descriptor problems; report " + out);
        return !fail;
    }

    private static String top(String rel) {
        int nested = rel.indexOf('$');
        return nested < 0 ? rel : rel.substring(0, nested);
    }

    /** The mod's own top-level classes a class file names in its constant pool. */
    private static Set<String> classRefs(Path file) {
        Set<String> out = new HashSet<>();
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(file)))) {
            in.skipBytes(8);
            int count = in.readUnsignedShort();
            String[] utf = new String[count];
            int[] classIndex = new int[count];
            int classes = 0;
            for (int i = 1; i < count; i++) {
                int tag = in.readUnsignedByte();
                switch (tag) {
                    case 1 -> utf[i] = in.readUTF();
                    case 7 -> classIndex[classes++] = in.readUnsignedShort();
                    case 8, 16, 19, 20 -> in.skipBytes(2);
                    case 15 -> in.skipBytes(3);
                    case 3, 4, 9, 10, 11, 12, 17, 18 -> in.skipBytes(4);
                    case 5, 6 -> {
                        in.skipBytes(8);
                        i++;
                    }
                    default -> throw new IOException("unknown constant tag " + tag + " in " + file);
                }
            }
            for (int i = 0; i < classes; i++) {
                String name = utf[classIndex[i]];
                int at = name.indexOf(ROOT);
                if (at == 0 || (at > 0 && name.charAt(at - 1) == 'L' && name.startsWith("["))) {
                    out.add(top(name.substring(at + ROOT.length()).replace(";", "")));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }
}
