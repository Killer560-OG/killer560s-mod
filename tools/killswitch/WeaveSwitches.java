import java.io.IOException;
import java.lang.classfile.ClassBuilder;
import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Run by compileJava: every read and write of a settings class's on/off field goes through killswitch/Switch, so a
 * blocked setting is off for every reader, whatever set it. A method that reads or writes the settings file sees the
 * player's own value. So does a settings class's {@code isX(key)}: one switch per key of its table.
 *   java WeaveSwitches.java CLASSES_DIR COMPILE_CLASSPATH
 */
public class WeaveSwitches {
    static final String PKG = "com/killer560/hub/";
    static final Set<String> FILE_HELPERS = Set.of(PKG + "util/ConfigJson", PKG + "util/BoolFields");
    static final ClassDesc SWITCH = ClassDesc.of("com.killer560.hub.killswitch.Switch");
    static final ClassDesc Z = ConstantDescs.CD_boolean;
    static final MethodTypeDesc READ = MethodTypeDesc.of(Z, Z, SWITCH);
    static final MethodTypeDesc WRITE = MethodTypeDesc.of(Z, Z, Z, SWITCH);
    static final DirectMethodHandleDesc OF = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, SWITCH, "of",
            MethodTypeDesc.of(SWITCH, ConstantDescs.CD_MethodHandles_Lookup, ConstantDescs.CD_String, ConstantDescs.CD_Class,
                    ConstantDescs.CD_String));
    static final ClassDesc BOX = ConstantDescs.CD_Boolean;
    static final MethodTypeDesc READ_BOX = MethodTypeDesc.of(BOX, BOX, SWITCH);
    static final MethodTypeDesc WRITE_BOX = MethodTypeDesc.of(BOX, BOX, BOX, SWITCH);
    static final MethodTypeDesc WRITE_KEYED = MethodTypeDesc.of(Z, Z, Z, ConstantDescs.CD_Object, ConstantDescs.CD_String);
    static final MethodTypeDesc READ_KEYED = MethodTypeDesc.of(Z, Z, ConstantDescs.CD_Object, ConstantDescs.CD_String);
    /** Switches of the moment, kept in no file: once blocked they stay off. */
    static final Map<String, Set<String>> RUNTIME = Map.of(PKG + "autosecret/DungeonsAutopilot", Set.of("on"),
            PKG + "ap3/Ap3Executor", Set.of("testMode"));
    /** State beside the settings, not a setting. */
    static final Set<String> STATE = Set.of("loaded", "onSkyblock");
    /** One class for many files: it asks Switch.readKeyed itself, with its file's name. */
    static final String SHARED = PKG + "islands/IslandConfig";
    /** Table getters kept outside a settings class, by class. */
    static final Map<String, Set<String>> TABLES = Map.of(PKG + "hud/HudTextStyle", Set.of("shadow", "background"));
    static final String MARK = "killer560$woven";

    /** Settings class to its on/off fields. */
    static final Map<String, Set<String>> SWITCHES = new HashMap<>();
    /** Settings classes several features extend: a switch there is one per feature, by the object's class. */
    static final Set<String> BASES = new HashSet<>();
    static final Set<String> SETTINGS = new HashSet<>();
    static int reads, writes, scopes, keyed;

    public static void main(String[] args) throws IOException {
        Path root = Path.of(args[0]);
        List<URL> urls = new ArrayList<>();
        urls.add(root.toUri().toURL());
        for (String p : args[1].split(java.io.File.pathSeparator)) {
            urls.add(Path.of(p).toUri().toURL());
        }
        ClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
        ClassFile cf = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
                ClassHierarchyResolver.ofResourceParsing(loader).orElse(ClassHierarchyResolver.defaultResolver())));
        Map<Path, ClassModel> all = new TreeMap<>();
        try (Stream<Path> files = Files.walk(root.resolve(PKG))) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".class"))::iterator) {
                all.put(p, cf.parse(Files.readAllBytes(p)));
            }
        }
        for (ClassModel m : all.values()) {
            String name = m.thisClass().asInternalName();
            if (!name.startsWith(PKG + "killswitch/") && !FILE_HELPERS.contains(name)
                    && (name.matches(".*Config(Base)?") || m.methods().stream().anyMatch(WeaveSwitches::usesFile))) {
                SETTINGS.add(name);
                Set<String> fields = new HashSet<>();
                for (FieldModel f : m.fields()) {
                    if ((f.fieldType().equalsString("Z") || f.fieldType().equalsString(BOX.descriptorString())) && !f.flags().has(AccessFlag.FINAL) && !f.flags().has(AccessFlag.SYNTHETIC)
                            && !STATE.contains(f.fieldName().stringValue())) {
                        fields.add(f.fieldName().stringValue());
                    }
                }
                if (m.flags().has(AccessFlag.ABSTRACT)) {
                    BASES.add(name);
                }
                if (!fields.isEmpty()) {
                    SWITCHES.put(name, fields);
                }
            }
        }
        SWITCHES.putAll(RUNTIME);
        int classes = 0;
        for (Map.Entry<Path, ClassModel> e : all.entrySet()) {
            ClassModel m = e.getValue();
            if (m.fields().stream().anyMatch(f -> f.fieldName().equalsString(MARK)) || !touches(m)) {
                continue;
            }
            String name = m.thisClass().asInternalName();
            if (name.contains("/mixin/")) {
                throw new IllegalStateException(name + " reads a settings field directly; a mixin must use its getter");
            }
            Files.write(e.getKey(), cf.transformClass(m, (b, el) -> element(m, name, b, el)));
            classes++;
        }
        System.out.println("[killswitch] " + SWITCHES.values().stream().mapToInt(Set::size).sum() + " on/off fields in "
                + SWITCHES.size() + " settings classes; woven now: " + classes + " classes, " + reads + " reads, " + writes
                + " writes, " + scopes + " file methods, " + keyed + " table getters");
    }

    static boolean usesFile(MethodModel m) {
        return m.code().map(c -> c.elementStream().anyMatch(e -> e instanceof InvokeInstruction i
                && FILE_HELPERS.contains(i.owner().asInternalName()))).orElse(false);
    }

    static boolean switchField(CodeElement e) {
        return e instanceof FieldInstruction f
                && SWITCHES.getOrDefault(f.owner().asInternalName(), Set.of()).contains(f.name().stringValue());
    }

    static boolean touches(ClassModel m) {
        return SWITCHES.containsKey(m.thisClass().asInternalName()) || SETTINGS.contains(m.thisClass().asInternalName())
                || TABLES.containsKey(m.thisClass().asInternalName()) || m.methods().stream().anyMatch(x -> x.code()
                .map(c -> c.elementStream().anyMatch(WeaveSwitches::switchField)).orElse(false));
    }

    /** {@code boolean isX(key)} of a settings class, the key a name, a number or one of the mod's enums. */
    static boolean keyedGetter(String owner, MethodModel x) {
        MethodTypeDesc t = x.methodTypeSymbol();
        String name = x.methodName().stringValue();
        if (TABLES.getOrDefault(owner, Set.of()).contains(name)) {
            return true;
        }
        if (!SETTINGS.contains(owner) || owner.equals(SHARED) || !t.returnType().equals(Z) || t.parameterCount() != 1
                || !name.matches("(is|on|get|shows|uses).*") || usesFile(x)) {
            return false;
        }
        String key = t.parameterType(0).descriptorString();
        return key.equals("I") || key.equals("Ljava/lang/String;") || key.startsWith("L" + PKG);
    }

    static void element(ClassModel m, String owner, ClassBuilder b, ClassElement el) {
        if (el == m.fields().stream().findFirst().orElse(null)) {
            b.withField(MARK, Z, ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC);
        }
        if (!(el instanceof MethodModel x) || x.code().isEmpty()) {
            b.with(el);
            return;
        }
        String name = x.methodName().stringValue();
        CodeModel code = x.code().get();
        if (keyedGetter(owner, x)) {
            keyed++;
            int slot = x.flags().has(AccessFlag.STATIC) ? 0 : 1;
            boolean number = x.methodTypeSymbol().parameterType(0).equals(ConstantDescs.CD_int);
            b.transformMethod(x, (mb, me) -> {
                if (!(me instanceof CodeModel)) {
                    mb.with(me);
                    return;
                }
                mb.withCode(cb -> code.forEach(c -> {
                    if (c instanceof ReturnInstruction) {
                        if (number) {
                            cb.iload(slot).invokestatic(ConstantDescs.CD_Integer, "valueOf",
                                    MethodTypeDesc.of(ConstantDescs.CD_Integer, ConstantDescs.CD_int));
                        } else {
                            cb.aload(slot);
                        }
                        cb.ldc(owner.substring(PKG.length()) + "#" + name).invokestatic(SWITCH, "readKeyed", READ_KEYED);
                    }
                    instruction(cb, c, owner, name);
                }));
            });
            return;
        }
        if (!SETTINGS.contains(owner) || name.startsWith("<") || name.startsWith("lambda$") || name.startsWith("on") || !usesFile(x)) {
            b.transformMethod(x, (mb, me) -> {
                if (me instanceof CodeModel) {
                    mb.withCode(cb -> code.forEach(c -> instruction(cb, c, owner, name)));
                } else {
                    mb.with(me);
                }
            });
            return;
        }
        // name() { fileBegin(); try { name$file(); } finally { fileEnd(); } }
        scopes++;
        MethodTypeDesc type = x.methodTypeSymbol();
        boolean isStatic = x.flags().has(AccessFlag.STATIC);
        String inner = name + "$file";
        b.withMethod(inner, type, ClassFile.ACC_PRIVATE | ClassFile.ACC_SYNTHETIC | (isStatic ? ClassFile.ACC_STATIC : 0),
                mb -> mb.withCode(cb -> code.forEach(c -> instruction(cb, c, owner, name))));
        b.transformMethod(x, (mb, me) -> {
            if (!(me instanceof CodeModel)) {
                mb.with(me);
                return;
            }
            mb.withCode(cb -> {
                cb.invokestatic(SWITCH, "fileBegin", ConstantDescs.MTD_void);
                cb.trying(t -> {
                    if (!isStatic) {
                        t.aload(0);
                    }
                    for (int i = 0; i < type.parameterCount(); i++) {
                        t.loadLocal(TypeKind.from(type.parameterType(i)), t.parameterSlot(i));
                    }
                    if (isStatic) {
                        t.invokestatic(m.thisClass().asSymbol(), inner, type);
                    } else {
                        t.invokespecial(m.thisClass().asSymbol(), inner, type);
                    }
                    t.invokestatic(SWITCH, "fileEnd", ConstantDescs.MTD_void);
                    t.return_(TypeKind.from(type.returnType()));
                }, c -> c.catchingAll(h -> h.invokestatic(SWITCH, "fileEnd", ConstantDescs.MTD_void).athrow()));
            });
        });
    }

    static void instruction(CodeBuilder cb, CodeElement e, String owner, String method) {
        if (!switchField(e)) {
            cb.with(e);
            return;
        }
        FieldInstruction f = (FieldInstruction) e;
        String cls = f.owner().asInternalName();
        DynamicConstantDesc<?> id = DynamicConstantDesc.ofNamed(OF, RUNTIME.containsKey(cls) ? "runtime" : "s", SWITCH, cls.substring(PKG.length()) + "#" + f.name().stringValue());
        boolean box = !f.type().equalsString("Z");
        ClassDesc type = box ? BOX : Z;
        if (BASES.contains(cls) && !method.startsWith("<")) {
            String key = cls.substring(PKG.length()) + "#" + f.name().stringValue();
            if (f.opcode() == Opcode.GETFIELD && !box) {
                cb.dup().with(e).swap().invokevirtual(ConstantDescs.CD_Object, "getClass", MethodTypeDesc.of(ConstantDescs.CD_Class))
                        .ldc(key).invokestatic(SWITCH, "readKeyed", READ_KEYED);
                reads++;
            } else if (f.opcode() == Opcode.PUTFIELD && !box) {
                cb.swap().dup_x1().dup().getfield(f.owner().asSymbol(), f.name().stringValue(), Z).swap()
                        .invokevirtual(ConstantDescs.CD_Object, "getClass", MethodTypeDesc.of(ConstantDescs.CD_Class))
                        .ldc(key).invokestatic(SWITCH, "writeKeyed", WRITE_KEYED).with(e);
                writes++;
            } else {
                throw new IllegalStateException(key + ": a switch of a shared settings class must be a plain boolean of the object");
            }
            return;
        }
        if (f.opcode() == Opcode.GETFIELD || f.opcode() == Opcode.GETSTATIC) {
            cb.with(e).loadConstant(id).invokestatic(SWITCH, "read", box ? READ_BOX : READ);
            reads++;
            return;
        }
        // A new settings object starts from its defaults, and a static one from its initializer.
        if (method.startsWith("<") && owner.equals(cls)) {
            cb.with(e);
            return;
        }
        if (f.opcode() == Opcode.PUTFIELD) {
            cb.swap().dup_x1().getfield(f.owner().asSymbol(), f.name().stringValue(), type);
        } else {
            cb.getstatic(f.owner().asSymbol(), f.name().stringValue(), type);
        }
        cb.loadConstant(id).invokestatic(SWITCH, "write", box ? WRITE_BOX : WRITE).with(e);
        writes++;
    }
}
