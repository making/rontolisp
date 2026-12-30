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

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.springframework.test.context.aot.TestAotProcessor;

public class SpringTestAot extends TestAotProcessor {

    private final Set<String> named;

    private int found;

    SpringTestAot(Path testClasses, Settings settings, Set<String> named) {
        super(Set.of(testClasses), settings);
        this.named = named;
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
