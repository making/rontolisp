// The runtime hints of a program's own RuntimeHintsRegistrars as reachability metadata,
// run by the rontolisp-maven-plugin's runtime-hints goal in a JVM of its own through the
// JDK's source launcher, which compiles this file against the program's Spring Framework:
//
//   java -cp <runtime class path> SpringHints.java <classes> <resources> <groupId> <artifactId>
//
// The registrars are those <classes>/META-INF/spring/aot.factories lists under the
// RuntimeHintsRegistrar key, as Spring Framework's jars list their own, and those an
// @ImportRuntimeHints names on a class of <classes> or on a method of one: what Spring's
// AOT engine reads of the program, without the engine, and none of the registrars of the
// jars. The hints land in <resources>/META-INF/native-image/<groupId>/<artifactId>/
// reachability-metadata.json, Spring's own writer's, as the engine writes them; no hint,
// no file. It prints the registrars it ran.

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.nativex.FileNativeConfigurationWriter;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.AnnotationAttributes;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.util.StringUtils;

public class SpringHints {

    /** spring-context's, named so a program of spring-core alone runs this too. */
    private static final String IMPORT_RUNTIME_HINTS = "org.springframework.context.annotation.ImportRuntimeHints";

    public static void main(String[] args) throws Exception {
        Path classes = Path.of(args[0]);
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        Set<String> registrars = new LinkedHashSet<>(listed(classes.resolve("META-INF/spring/aot.factories")));
        for (Class<?> type : types(classes, loader)) {
            imported(type, registrars);
            Method[] methods;
            try {
                methods = type.getDeclaredMethods();
            }
            catch (LinkageError ex) {
                // a signature naming a class the class path lacks
                continue;
            }
            for (Method method : methods) {
                imported(method, registrars);
            }
        }
        RuntimeHints hints = new RuntimeHints();
        for (String name : registrars) {
            Class<?> type = ClassUtils.forName(name, loader);
            ((RuntimeHintsRegistrar) ReflectionUtils.accessibleConstructor(type).newInstance())
                .registerHints(hints, loader);
            System.out.println("Runtime hints of " + type.getName());
        }
        if (registrars.isEmpty()) {
            System.out.println("No RuntimeHintsRegistrar in " + classes);
        }
        new FileNativeConfigurationWriter(Path.of(args[1]), args[2], args[3]).write(hints);
    }

    /** The registrars an aot.factories lists, in its order; none where there is none. */
    private static List<String> listed(Path factories) throws IOException {
        if (!Files.isRegularFile(factories)) {
            return List.of();
        }
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(factories)) {
            properties.load(in);
        }
        return Stream
            .of(StringUtils.commaDelimitedListToStringArray(
                    properties.getProperty(RuntimeHintsRegistrar.class.getName(), "")))
            .map(String::strip)
            .filter(name -> !name.isEmpty())
            .toList();
    }

    /** The classes of the directory, unloaded those the class path cannot load. */
    private static List<Class<?>> types(Path classes, ClassLoader loader) throws IOException {
        List<Path> files;
        try (Stream<Path> tree = Files.walk(classes)) {
            files = tree.filter(file -> file.toString().endsWith(".class")).sorted().toList();
        }
        List<Class<?>> types = new java.util.ArrayList<>();
        for (Path file : files) {
            String name = classes.relativize(file).toString().replace(java.io.File.separatorChar, '.');
            name = name.substring(0, name.length() - ".class".length());
            if (name.endsWith("package-info") || name.endsWith("module-info")) {
                continue;
            }
            try {
                types.add(Class.forName(name, false, loader));
            }
            catch (ClassNotFoundException | LinkageError ex) {
                // a class the class path cannot load names no registrar the engine reads
            }
        }
        return types;
    }

    /** The registrars an @ImportRuntimeHints on the element names, meta-annotations too. */
    private static void imported(AnnotatedElement element, Set<String> registrars) {
        AnnotationAttributes attributes = AnnotatedElementUtils.findMergedAnnotationAttributes(element,
                IMPORT_RUNTIME_HINTS, true, false);
        if (attributes != null) {
            for (String name : attributes.getStringArray("value")) {
                registrars.add(name);
            }
        }
    }

}
