package io.github.sudoitir.rahdar.kernel.plugin.internal.validation;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.FieldRefEntry;
import java.lang.classfile.constantpool.InterfaceMethodRefEntry;
import java.lang.classfile.constantpool.InvokeDynamicEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodTypeEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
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
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Whether a plugin that was built for another release still fits this one: every type and member of Rahdar its classes name
 * has to be here, and every method Rahdar would call on them has to be implemented. The JVM finds the same only when the
 * code runs. Class files are read, never loaded, the plugin's and Rahdar's alike.
 */
final class ApiLinkChecks {

    private static final String HOST = "io/github/sudoitir/rahdar/";
    private static final String CONSTRUCTOR = "<init>";
    private static final String SWITCH_MAP = "$SwitchMap$";
    private static final String LAMBDAS = "java/lang/invoke/LambdaMetafactory";
    private static final Pattern HOST_TYPE = Pattern.compile("L(" + HOST + "[\\w/$]+)[;<]");
    private static final String API = PluginApi.class.getName();

    /** {@code kernel.core} depends on no module, so these cannot carry the annotation ({@link PluginApiTypes}). */
    private static final Set<String> CORE =
            Set.of(NotFoundException.class.getName(), ResourceForbiddenException.class.getName());

    /** Enough to see what is wrong, without a page of it. */
    private static final int SHOWN = 10;

    private record Method(boolean visible, boolean unimplemented, boolean implementing) {}

    /** What linking asks of a class. Members are keyed by name and descriptor. */
    private record Type(
            String name,
            String parent,
            List<String> interfaces,
            boolean isInterface,
            boolean isAbstract,
            boolean isFinal,
            boolean annotated,
            Map<String, Method> methods,
            Map<String, Boolean> fields) {}

    private record Member(String owner, String name, String descriptor, boolean ofInterface) {

        boolean field() {
            return !descriptor.startsWith("(");
        }
    }

    /** @param methods what it implements, as name and descriptor: the method and its bridges */
    private record Lambda(String type, Set<String> methods) {}

    private final ClassLoader host;
    private final Map<String, Type> own = new LinkedHashMap<>();
    private final Map<String, Optional<Type>> others = new HashMap<>();
    // What the plugin's classes name, each once: the class files themselves are not kept.
    private final Set<String> types = new HashSet<>();
    private final Set<Member> members = new HashSet<>();
    private final Set<Lambda> lambdas = new HashSet<>();

    private final Set<String> missing = new TreeSet<>();
    private final Set<String> internal = new TreeSet<>();

    ApiLinkChecks(ClassLoader host) {
        this.host = host;
    }

    /** @throws IllegalArgumentException when a class file cannot be read */
    void check(JarFile jar, List<String> entryNames, List<Violation> violations) throws IOException {
        for (String name : entryNames) {
            if (name.endsWith(".class") && !name.endsWith("module-info.class")) {
                try (InputStream in = jar.getInputStream(jar.getJarEntry(name))) {
                    ClassModel model = ClassFile.of().parse(in.readAllBytes());
                    collect(model);
                    own.putIfAbsent(model.thisClass().asInternalName(), read(model));
                }
            }
        }
        types.forEach(this::requireType);
        members.forEach(this::requireMember);
        lambdas.forEach(this::checkLambda);
        own.values().forEach(this::checkImplements);
        if (!missing.isEmpty()) {
            violations.add(new Violation(
                    "api-missing",
                    "The plugin does not fit this release, which lacks: " + shown(missing) + ".",
                    "Rebuild the plugin against this Rahdar's API and adapt it to what changed."));
        }
        if (!internal.isEmpty()) {
            violations.add(new Violation(
                    "api-internal",
                    "The plugin uses types outside the plugin API, which can change in any release: " + shown(internal)
                            + ".",
                    "Use a @PluginApi type instead, or ask for one.",
                    Violation.Severity.WARNING));
        }
    }

    private static String shown(Set<String> names) {
        String some = names.stream().limit(SHOWN).collect(Collectors.joining(", "));
        return names.size() > SHOWN ? some + " and " + (names.size() - SHOWN) + " more" : some;
    }

    // ---- what a class names ------------------------------------------------------------------------

    private void collect(ClassModel model) {
        boolean guarded = model.fields().stream()
                .anyMatch(f -> f.fieldName().stringValue().startsWith(SWITCH_MAP));
        for (PoolEntry entry : model.constantPool()) {
            switch (entry) {
                case ClassEntry type -> types.add(type.asInternalName());
                case FieldRefEntry field when guarded -> {
                    // The compiler's own table for a switch over an enum lives with a constant that is gone.
                }
                case MemberRefEntry member ->
                    members.add(new Member(
                            member.owner().asInternalName(),
                            member.name().stringValue(),
                            member.type().stringValue(),
                            member instanceof InterfaceMethodRefEntry));
                case InvokeDynamicEntry call -> collectLambda(call);
                // Descriptors, generic signatures and annotations are all kept as text.
                case Utf8Entry text ->
                    HOST_TYPE.matcher(text.stringValue()).results().forEach(m -> types.add(m.group(1)));
                default -> {
                    // names nothing of Rahdar's
                }
            }
        }
    }

    private void collectLambda(InvokeDynamicEntry call) {
        ClassDesc made = MethodTypeDesc.ofDescriptor(call.type().stringValue()).returnType();
        boolean lambda = call.bootstrap()
                .bootstrapMethod()
                .reference()
                .owner()
                .asInternalName()
                .equals(LAMBDAS);
        if (lambda && made.isClassOrInterface()) {
            String type = made.descriptorString();
            lambdas.add(new Lambda(
                    type.substring(1, type.length() - 1),
                    call.bootstrap().arguments().stream()
                            .filter(MethodTypeEntry.class::isInstance)
                            .map(t -> call.name().stringValue()
                                    + ((MethodTypeEntry) t).descriptor().stringValue())
                            .collect(Collectors.toSet())));
        }
    }

    private void requireType(String name) {
        if (!name.startsWith(HOST) || own.containsKey(name)) {
            return;
        }
        if (type(name).isEmpty()) {
            missing.add(display(name));
        } else if (!isApi(name)) {
            internal.add(display(name));
        }
    }

    private void requireMember(Member member) {
        String owner = member.owner();
        if (owner.startsWith("[") || type(owner).isEmpty()) {
            return; // an array's own methods, or a type that is reported or that is not Rahdar's
        }
        String key = member.name() + member.descriptor();
        boolean field = member.field();
        if (!field
                && isHost(owner)
                && member.ofInterface() != type(owner).orElseThrow().isInterface()) {
            missing.add(display(owner) + (member.ofInterface() ? " as an interface" : " as a class"));
            return;
        }
        boolean constructor = CONSTRUCTOR.equals(member.name());
        Set<String> line = constructor ? Set.of(owner) : lineage(owner);
        if (line.stream().noneMatch(ApiLinkChecks::isHost)) {
            return;
        }
        boolean unknown = false;
        for (String name : line) {
            Optional<Type> type = type(name);
            unknown |= type.isEmpty();
            if (type.isPresent() && has(type.get(), key, field)) {
                return;
            }
        }
        if (!unknown) {
            missing.add(display(owner) + "." + member.name() + (field ? "" : parameters(member.descriptor())));
        }
    }

    private boolean has(Type type, String key, boolean field) {
        if (own.containsKey(type.name())) {
            return field ? type.fields().containsKey(key) : type.methods().containsKey(key);
        }
        return field
                ? type.fields().getOrDefault(key, false)
                : type.methods().containsKey(key) && type.methods().get(key).visible();
    }

    // ---- what Rahdar calls on a class ----------------------------------------------------------------

    private void checkImplements(Type type) {
        if (type.parent() != null
                && isHost(type.parent())
                && !own.containsKey(type.parent())
                && type(type.parent()).filter(Type::isFinal).isPresent()) {
            missing.add(display(type.parent()) + " as a class to extend");
        }
        if (type.isAbstract() || type.isInterface()) {
            return;
        }
        owed(type.name(), Set.of()).forEach(method -> missing.add(display(type.name()) + " implementing " + method));
    }

    /** A lambda is one method, so an interface that asks for a second no longer takes one. */
    private void checkLambda(Lambda lambda) {
        if (isHost(lambda.type())
                && type(lambda.type()).filter(Type::isInterface).isPresent()) {
            owed(lambda.type(), lambda.methods()).forEach(method -> missing.add("a lambda implementing " + method));
        }
    }

    /** Rahdar's methods that nothing in the type's line implements, as {@code Type.name(parameters)}. */
    private Set<String> owed(String name, Set<String> alsoImplemented) {
        Set<String> line = lineage(name);
        if (line.stream().anyMatch(n -> type(n).isEmpty())) {
            return Set.of();
        }
        List<Type> types = line.stream().map(n -> type(n).orElseThrow()).toList();
        Set<String> implemented = types.stream()
                .flatMap(t -> t.methods().entrySet().stream())
                .filter(m -> m.getValue().implementing())
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        Set<String> owed = new TreeSet<>();
        types.stream()
                .filter(t -> isHost(t.name()) && !own.containsKey(t.name()))
                .forEach(t -> t.methods().forEach((key, method) -> {
                    if (method.unimplemented() && !implemented.contains(key) && !alsoImplemented.contains(key)) {
                        owed.add(display(t.name()) + "." + key.substring(0, key.indexOf('('))
                                + parameters(key.substring(key.indexOf('('))));
                    }
                }));
        return owed;
    }

    // ---- reading classes -----------------------------------------------------------------------------

    /** The type, its parents and all their interfaces, nearest first. */
    private Set<String> lineage(String name) {
        Set<String> line = new LinkedHashSet<>();
        List<String> open = new ArrayList<>(List.of(name));
        while (!open.isEmpty()) {
            String next = open.removeFirst();
            if (line.add(next)) {
                type(next).ifPresent(t -> {
                    if (t.parent() != null) {
                        open.addFirst(t.parent());
                    } else {
                        open.add("java/lang/Object");
                    }
                    open.addAll(t.interfaces());
                });
            }
        }
        return line;
    }

    private Optional<Type> type(String name) {
        Type mine = own.get(name);
        return mine != null ? Optional.of(mine) : others.computeIfAbsent(name, this::load);
    }

    private Optional<Type> load(String name) {
        try (InputStream in = host.getResourceAsStream(name + ".class")) {
            return in == null
                    ? Optional.empty()
                    : Optional.of(read(ClassFile.of().parse(in.readAllBytes())));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Type read(ClassModel model) {
        Map<String, Method> methods = new HashMap<>();
        model.methods()
                .forEach(m -> methods.put(
                        m.methodName().stringValue() + m.methodType().stringValue(),
                        new Method(
                                visible(m.flags().flagsMask()),
                                unimplemented(m.flags().flagsMask()),
                                implementing(m.flags().flagsMask()))));
        Map<String, Boolean> fields = new HashMap<>();
        model.fields()
                .forEach(f -> fields.put(
                        f.fieldName().stringValue() + f.fieldType().stringValue(),
                        visible(f.flags().flagsMask())));
        return new Type(
                model.thisClass().asInternalName(),
                model.superclass().map(ClassEntry::asInternalName).orElse(null),
                model.interfaces().stream().map(ClassEntry::asInternalName).toList(),
                model.flags().has(AccessFlag.INTERFACE),
                model.flags().has(AccessFlag.ABSTRACT),
                model.flags().has(AccessFlag.FINAL),
                model.findAttribute(Attributes.runtimeVisibleAnnotations()).stream()
                        .flatMap(a -> a.annotations().stream())
                        .anyMatch(a -> a.className().stringValue().equals("L" + API.replace('.', '/') + ";")),
                methods,
                fields);
    }

    // The bits, not AccessFlags.flags(): that throws on one this Java has no name for, such as an old strictfp.
    private static boolean visible(int flags) {
        return (flags & (ClassFile.ACC_PUBLIC | ClassFile.ACC_PROTECTED)) != 0;
    }

    private static boolean unimplemented(int flags) {
        return (flags & ClassFile.ACC_ABSTRACT) != 0;
    }

    /** Whether it can stand in for an abstract method: a private or static one of the same name cannot. */
    private static boolean implementing(int flags) {
        return (flags & (ClassFile.ACC_ABSTRACT | ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC)) == 0;
    }

    /** The annotation on the type, or on one it is nested in. */
    private boolean isApi(String name) {
        for (String outer = name; ; outer = outer.substring(0, outer.lastIndexOf('$'))) {
            if (CORE.contains(outer.replace('/', '.'))
                    || type(outer).filter(Type::annotated).isPresent()) {
                return true;
            }
            if (outer.indexOf('$') < 0) {
                return false;
            }
        }
    }

    private static boolean isHost(String name) {
        return name.startsWith(HOST);
    }

    private static String display(String name) {
        return name.substring(name.lastIndexOf('/') + 1).replace('$', '.');
    }

    private static String parameters(String descriptor) {
        return Stream.of(MethodTypeDesc.ofDescriptor(descriptor).parameterArray())
                .map(ClassDesc::displayName)
                .collect(Collectors.joining(", ", "(", ")"));
    }
}
