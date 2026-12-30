// Spring Framework's AOT engine on the application contexts of a project's tests, run by the
// rontolisp-maven-plugin's test goal in a JVM of its own through the JDK's source launcher,
// which compiles this file against the project's Spring TestContext framework:
//
//   java -cp <test class path> SpringTestAot.java <test classes> <sources> <resources> <classes>
//       <groupId> <artifactId> <test class>...
//
// TestAotProcessor finds the test classes that have a context below the directory of the
// test classes, through the JUnit Platform's launcher, and generates the bean definitions of
// each context. The ones inside no class named are left out. The generated sources, the
// reachability metadata of the runtime hints and the generated classes land in the three
// directories, each cleared first. The last line printed is how many classes there were.
//
// An interface a test class asks its context for that no bean is of is answered by a proxy
// the context makes where the test runs (ApplicationEvents), which the engine has no hint
// for: the interfaces a test class asks for are declared here.

import java.lang.reflect.Executable;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.aot.hint.RuntimeHints;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.test.context.aot.TestAotProcessor;
import org.springframework.test.context.aot.TestContextAotGenerator;

public class SpringTestAot extends TestAotProcessor {

    private final Set<String> named;

    private int found;

    SpringTestAot(Path testClasses, Settings settings, Set<String> named) {
        super(Set.of(testClasses), settings);
        this.named = named;
    }

    @Override
    protected void performAotProcessing() {
        List<Class<?>> classes = scanClasspathRoots().toList();
        TestContextAotGenerator generator = new TestContextAotGenerator(createFileSystemGeneratedFiles());
        generator.processAheadOfTime(classes.stream());
        RuntimeHints hints = generator.getRuntimeHints();
        classes.stream().flatMap(SpringTestAot::asked).distinct().forEach(hints.proxies()::registerJdkProxy);
        writeHints(hints);
    }

    private static Stream<Class<?>> asked(Class<?> type) {
        Stream<Class<?>> asked = Stream.empty();
        for (Class<?> each = type; each != null; each = each.getSuperclass()) {
            asked = Stream.concat(asked,
                    Stream.concat(
                            Stream.of(each.getDeclaredFields())
                                .filter(field -> AnnotatedElementUtils.hasAnnotation(field, Autowired.class))
                                .map(field -> field.getType()),
                            Stream.<Executable>concat(Stream.of(each.getDeclaredConstructors()),
                                    Stream.of(each.getDeclaredMethods()))
                                .flatMap(member -> Stream.of(member.getParameterTypes()))));
        }
        return asked.filter(each -> each.isInterface() && !each.getName().startsWith("java."));
    }

    @Override
    protected Stream<Class<?>> scanClasspathRoots() {
        List<Class<?>> classes = super.scanClasspathRoots().filter(this::isNamed).toList();
        this.found = classes.size();
        return classes.stream();
    }

    private boolean isNamed(Class<?> type) {
        for (Class<?> each = type; each != null; each = each.getEnclosingClass()) {
            if (this.named.contains(each.getName())) {
                return true;
            }
        }
        return false;
    }

    public static void main(String[] args) {
        Settings settings = Settings.builder()
            .sourceOutput(Path.of(args[1]))
            .resourceOutput(Path.of(args[2]))
            .classOutput(Path.of(args[3]))
            .groupId(args[4])
            .artifactId(args[5])
            .build();
        SpringTestAot engine = new SpringTestAot(Path.of(args[0]), settings,
                Set.copyOf(List.of(args).subList(6, args.length)));
        engine.process();
        System.out.println(engine.found);
    }

}
