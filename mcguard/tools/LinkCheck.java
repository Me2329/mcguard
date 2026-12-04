import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.FieldModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.LoadableConstantEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodHandleEntry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewMultiArrayInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.reflect.AccessFlag;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Proves a plugin jar links against a given server API, the way the JVM would
 * resolve it at runtime.
 *
 * Usage: java LinkCheck.java plugin.jar --target NAME CLASSPATH [--skip PREFIX]... [--target ...]
 *
 * For every class in the plugin (minus skipped prefixes) it checks:
 *  - super class and interfaces exist, and a non-abstract class implements every abstract method
 *  - every class referenced by new / checkcast / instanceof / anewarray / ldc / catch exists
 *  - every invoked method and accessed field resolves (inherited members included) with the
 *    right owner kind (class vs interface) and the right static-ness
 *  - every method handle used by a lambda or method reference resolves
 * Anything that would throw NoClassDefFoundError, NoSuchMethodError, NoSuchFieldError,
 * IncompatibleClassChangeError or AbstractMethodError is reported. Exit code 1 on any failure.
 */
public final class LinkCheck {

    record Member(String name, String desc, boolean isStatic, boolean isAbstract, boolean isPrivate) { }

    static final class Info {
        final String name;
        final String superName;
        final List<String> interfaces;
        final boolean isInterface;
        final boolean isAbstract;
        final Map<String, Member> methods = new LinkedHashMap<>();
        final Map<String, Member> fields = new LinkedHashMap<>();

        Info(ClassModel cm) {
            name = cm.thisClass().asInternalName();
            superName = cm.superclass().map(ClassEntry::asInternalName).orElse(null);
            interfaces = cm.interfaces().stream().map(ClassEntry::asInternalName).toList();
            isInterface = cm.flags().has(AccessFlag.INTERFACE);
            isAbstract = cm.flags().has(AccessFlag.ABSTRACT);
            for (MethodModel m : cm.methods()) {
                String n = m.methodName().stringValue();
                String d = m.methodType().stringValue();
                methods.put(n + d, new Member(n, d, m.flags().has(AccessFlag.STATIC),
                        m.flags().has(AccessFlag.ABSTRACT), m.flags().has(AccessFlag.PRIVATE)));
            }
            for (FieldModel f : cm.fields()) {
                String n = f.fieldName().stringValue();
                String d = f.fieldType().stringValue();
                fields.put(n + ":" + d, new Member(n, d, f.flags().has(AccessFlag.STATIC), false,
                        f.flags().has(AccessFlag.PRIVATE)));
            }
        }
    }

    /** Resolves class files: plugin jar first, then the target API classpath, then the running JDK. */
    static final class Resolver implements AutoCloseable {
        private final Map<String, byte[]> plugin;
        private final List<JarFile> jars = new ArrayList<>();
        private final Map<String, Optional<Info>> cache = new HashMap<>();

        Resolver(Map<String, byte[]> plugin, String classpath) throws IOException {
            this.plugin = plugin;
            for (String p : classpath.split(java.io.File.pathSeparator)) {
                if (p.isBlank() || !p.endsWith(".jar")) continue;
                jars.add(new JarFile(p));
            }
        }

        Info get(String name) {
            return cache.computeIfAbsent(name, this::load).orElse(null);
        }

        private Optional<Info> load(String name) {
            try {
                byte[] b = plugin.get(name);
                if (b == null) {
                    for (JarFile j : jars) {
                        JarEntry e = j.getJarEntry(name + ".class");
                        if (e != null) {
                            try (InputStream in = j.getInputStream(e)) {
                                b = in.readAllBytes();
                            }
                            break;
                        }
                    }
                }
                if (b == null) {
                    try (InputStream in = ClassLoader.getSystemResourceAsStream(name + ".class")) {
                        if (in != null) b = in.readAllBytes();
                    }
                }
                return b == null ? Optional.empty() : Optional.of(new Info(ClassFile.of().parse(b)));
            } catch (IOException | IllegalArgumentException e) {
                throw new IllegalStateException("cannot read " + name + ": " + e, e);
            }
        }

        @Override
        public void close() throws IOException {
            for (JarFile j : jars) j.close();
        }
    }

    static final class Checker {
        final Resolver r;
        final Set<String> problems = new TreeSet<>();
        int refs;
        String where = "";

        Checker(Resolver r) {
            this.r = r;
        }

        void fail(String msg) {
            problems.add(msg + "  [in " + where + "]");
        }

        /** @return the element class of an internal name or array descriptor, or null for primitive arrays */
        static String elementClass(String name) {
            if (!name.startsWith("[")) return name;
            String e = name.replaceFirst("^\\[+", "");
            return e.startsWith("L") && e.endsWith(";") ? e.substring(1, e.length() - 1) : null;
        }

        Info requireClass(String name) {
            refs++;
            String c = elementClass(name);
            if (c == null) return null;
            Info i = r.get(c);
            if (i == null) fail("NoClassDefFoundError: " + c.replace('/', '.'));
            return i;
        }

        /** Every class and interface above {@code start}, interfaces included, in JVM search order. */
        List<Info> superInterfaces(Info start) {
            List<Info> out = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            ArrayDeque<Info> todo = new ArrayDeque<>();
            for (Info c = start; c != null; c = c.superName == null ? null : r.get(c.superName)) {
                for (String n : c.interfaces) {
                    Info i = r.get(n);
                    if (i != null) todo.add(i);
                }
            }
            while (!todo.isEmpty()) {
                Info i = todo.poll();
                if (!seen.add(i.name)) continue;
                out.add(i);
                for (String n : i.interfaces) {
                    Info s = r.get(n);
                    if (s != null) todo.add(s);
                }
            }
            return out;
        }

        Member findMethod(Info owner, String name, String desc, boolean interfaceRef) {
            String key = name + desc;
            if (!interfaceRef) {
                for (Info c = owner; c != null; c = c.superName == null ? null : r.get(c.superName)) {
                    Member m = c.methods.get(key);
                    if (m != null) return m;
                }
            } else {
                Member m = owner.methods.get(key);
                if (m != null) return m;
                Info object = r.get("java/lang/Object");
                if (object != null) {
                    m = object.methods.get(key);
                    if (m != null && !m.isStatic() && !m.isPrivate()) return m;
                }
            }
            if (name.equals("<init>") || name.equals("<clinit>")) return null;
            Member fallback = null;
            for (Info i : superInterfaces(owner)) {
                Member m = i.methods.get(key);
                if (m == null || m.isPrivate() || m.isStatic()) continue;
                if (!m.isAbstract()) return m;
                if (fallback == null) fallback = m;
            }
            return fallback;
        }

        Member findField(Info owner, String name, String desc) {
            String key = name + ":" + desc;
            for (Info c = owner; c != null; c = c.superName == null ? null : r.get(c.superName)) {
                Member f = c.fields.get(key);
                if (f != null) return f;
                for (Info i : superInterfaces(c)) {
                    f = i.fields.get(key);
                    if (f != null) return f;
                }
            }
            return null;
        }

        static boolean signaturePolymorphic(String owner) {
            return owner.equals("java/lang/invoke/MethodHandle") || owner.equals("java/lang/invoke/VarHandle");
        }

        void checkMethod(String owner, String name, String desc, boolean interfaceRef, Boolean mustBeStatic) {
            String c = elementClass(owner);
            if (c == null || owner.startsWith("[")) {
                refs++;
                return; // array methods (clone etc.) always link
            }
            Info o = requireClass(c);
            if (o == null) return;
            String sig = c.replace('/', '.') + "." + name + desc;
            if (interfaceRef != o.isInterface) {
                fail("IncompatibleClassChangeError: " + sig + " expects " + (interfaceRef ? "an interface" : "a class")
                        + " but " + c.replace('/', '.') + " is " + (o.isInterface ? "an interface" : "a class"));
                return;
            }
            Member m = findMethod(o, name, desc, interfaceRef);
            if (m == null) {
                if (signaturePolymorphic(c)) return;
                fail("NoSuchMethodError: " + sig);
                return;
            }
            if (mustBeStatic != null && m.isStatic() != mustBeStatic) {
                fail("IncompatibleClassChangeError: " + sig + " is " + (m.isStatic() ? "" : "not ") + "static");
            }
        }

        void checkField(String owner, String name, String desc, boolean mustBeStatic) {
            Info o = requireClass(owner);
            if (o == null) return;
            Member f = findField(o, name, desc);
            String sig = owner.replace('/', '.') + "." + name + " : " + desc;
            if (f == null) {
                fail("NoSuchFieldError: " + sig);
            } else if (f.isStatic() != mustBeStatic) {
                fail("IncompatibleClassChangeError: field " + sig + " is " + (f.isStatic() ? "" : "not ") + "static");
            }
        }

        void checkHandle(MethodHandleEntry h) {
            MemberRefEntry ref = h.reference();
            String owner = ref.owner().asInternalName();
            String name = ref.name().stringValue();
            String type = ref.type().stringValue();
            switch (h.kind()) {
                case 1, 3 -> checkField(owner, name, type, false);
                case 2, 4 -> checkField(owner, name, type, true);
                case 5, 8 -> checkMethod(owner, name, type, false, false);
                case 9 -> checkMethod(owner, name, type, true, false);
                case 6, 7 -> {
                    Info o = r.get(owner);
                    boolean itf = o != null && o.isInterface;
                    checkMethod(owner, name, type, itf, h.kind() == 6);
                }
                default -> refs++;
            }
        }

        void checkConstant(LoadableConstantEntry e) {
            if (e instanceof ClassEntry ce) requireClass(ce.asInternalName());
            else if (e instanceof MethodHandleEntry mh) checkHandle(mh);
        }

        void checkClass(ClassModel cm) {
            Info self = new Info(cm);
            where = self.name.replace('/', '.');
            if (self.superName != null) {
                Info s = requireClass(self.superName);
                if (s != null && s.isInterface) fail("IncompatibleClassChangeError: superclass " + s.name + " is an interface");
            }
            for (String i : self.interfaces) {
                Info ii = requireClass(i);
                if (ii != null && !ii.isInterface) fail("IncompatibleClassChangeError: " + i + " is not an interface");
            }
            if (!self.isInterface && !self.isAbstract) checkImplemented(self);

            for (MethodModel m : cm.methods()) {
                where = self.name.replace('/', '.') + "#" + m.methodName().stringValue();
                Optional<CodeModel> code = m.code();
                if (code.isEmpty()) continue;
                for (CodeElement e : code.get()) {
                    switch (e) {
                        case InvokeInstruction ii -> {
                            Opcode op = ii.opcode();
                            Boolean isStatic = op == Opcode.INVOKESTATIC ? Boolean.TRUE : Boolean.FALSE;
                            checkMethod(ii.owner().asInternalName(), ii.name().stringValue(),
                                    ii.type().stringValue(), ii.isInterface(), isStatic);
                        }
                        case FieldInstruction fi -> checkField(fi.owner().asInternalName(), fi.name().stringValue(),
                                fi.type().stringValue(), fi.opcode() == Opcode.GETSTATIC || fi.opcode() == Opcode.PUTSTATIC);
                        case NewObjectInstruction ni -> requireClass(ni.className().asInternalName());
                        case TypeCheckInstruction ti -> requireClass(ti.type().asInternalName());
                        case NewReferenceArrayInstruction na -> requireClass(na.componentType().asInternalName());
                        case NewMultiArrayInstruction nm -> requireClass(nm.arrayType().asInternalName());
                        case ConstantInstruction.LoadConstantInstruction lc -> checkConstant(lc.constantEntry());
                        case InvokeDynamicInstruction id -> {
                            var bsm = id.invokedynamic().bootstrap();
                            checkHandle(bsm.bootstrapMethod());
                            for (LoadableConstantEntry a : bsm.arguments()) checkConstant(a);
                        }
                        case ExceptionCatch ec -> ec.catchType().ifPresent(t -> requireClass(t.asInternalName()));
                        default -> { }
                    }
                }
            }
        }

        /** A concrete class must implement every abstract method it inherits (else AbstractMethodError). */
        void checkImplemented(Info self) {
            Map<String, Member> concrete = new HashMap<>();
            Map<String, String> abstracts = new LinkedHashMap<>();
            for (Info c = self; c != null; c = c.superName == null ? null : r.get(c.superName)) {
                for (Member m : c.methods.values()) {
                    if (m.isStatic() || m.isPrivate()) continue;
                    String key = m.name() + m.desc();
                    if (m.isAbstract()) {
                        if (!concrete.containsKey(key)) abstracts.putIfAbsent(key, c.name);
                    } else {
                        concrete.putIfAbsent(key, m);
                    }
                }
            }
            Set<String> defaults = new LinkedHashSet<>();
            for (Info i : superInterfaces(self)) {
                for (Member m : i.methods.values()) {
                    if (m.isStatic() || m.isPrivate()) continue;
                    String key = m.name() + m.desc();
                    if (m.isAbstract()) abstracts.putIfAbsent(key, i.name);
                    else defaults.add(key);
                }
            }
            for (Map.Entry<String, String> a : abstracts.entrySet()) {
                if (concrete.containsKey(a.getKey()) || defaults.contains(a.getKey())) continue;
                fail("AbstractMethodError: " + self.name.replace('/', '.') + " does not implement "
                        + a.getValue().replace('/', '.') + "." + a.getKey());
            }
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 4) {
            System.err.println("usage: LinkCheck plugin.jar --target NAME CLASSPATH [--skip PREFIX]...");
            System.exit(2);
        }
        Map<String, byte[]> plugin = new LinkedHashMap<>();
        try (JarFile jar = new JarFile(args[0])) {
            var en = jar.entries();
            while (en.hasMoreElements()) {
                JarEntry e = en.nextElement();
                String n = e.getName();
                if (!n.endsWith(".class") || n.startsWith("META-INF/")) continue;
                try (InputStream in = jar.getInputStream(e)) {
                    plugin.put(n.substring(0, n.length() - 6), in.readAllBytes());
                }
            }
        }
        record Target(String name, String cp, List<String> skip) { }
        List<Target> targets = new ArrayList<>();
        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--target" -> {
                    targets.add(new Target(args[i + 1], args[i + 2], new ArrayList<>()));
                    i += 2;
                }
                case "--skip" -> {
                    if (targets.isEmpty()) throw new IllegalArgumentException("--skip before --target");
                    targets.get(targets.size() - 1).skip().add(args[++i]);
                }
                default -> throw new IllegalArgumentException("unknown argument " + args[i]);
            }
        }
        System.out.println("LinkCheck: " + plugin.size() + " plugin classes, " + targets.size() + " targets, JDK "
                + Runtime.version());
        int failedTargets = 0;
        for (Target t : targets) {
            try (Resolver r = new Resolver(plugin, t.cp())) {
                Checker c = new Checker(r);
                int classes = 0;
                for (Map.Entry<String, byte[]> e : plugin.entrySet()) {
                    if (t.skip().stream().anyMatch(e.getKey()::startsWith)) continue;
                    classes++;
                    c.checkClass(ClassFile.of().parse(e.getValue()));
                }
                if (c.problems.isEmpty()) {
                    System.out.printf("  OK    %-16s %4d classes, %6d references%n", t.name(), classes, c.refs);
                } else {
                    failedTargets++;
                    System.out.printf("  FAIL  %-16s %d problem(s):%n", t.name(), c.problems.size());
                    c.problems.forEach(p -> System.out.println("        " + p));
                }
            }
        }
        if (failedTargets > 0) {
            System.out.println("LinkCheck FAILED on " + failedTargets + " target(s).");
            System.exit(1);
        }
        System.out.println("LinkCheck passed on every target.");
    }
}
