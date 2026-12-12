// Spring Framework's AOT engine on a program's configuration class, run by the
// rontolisp-maven-plugin's process-aot goal in a JVM of its own through the JDK's source
// launcher, which compiles this file against the program's Spring Framework:
//
//   java -cp <runtime class path> SpringAot.java <main class> <sources> <resources> <classes> <groupId> <artifactId>
//
// The class is registered on a GenericApplicationContext, which ContextAotProcessor
// refreshes for AOT processing: the generated sources, the reachability metadata of the
// runtime hints and the generated classes land in the three directories, each cleared
// first. The last line printed is the ApplicationContextInitializer's name.

import java.nio.file.Path;

import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.aot.ContextAotProcessor;
import org.springframework.context.support.GenericApplicationContext;

public class SpringAot extends ContextAotProcessor {

    SpringAot(Class<?> application, Settings settings) {
        super(application, settings);
    }

    @Override
    protected GenericApplicationContext prepareApplicationContext(Class<?> application) {
        GenericApplicationContext context = new GenericApplicationContext();
        new AnnotatedBeanDefinitionReader(context).register(application);
        return context;
    }

    public static void main(String[] args) throws Exception {
        Settings settings = Settings.builder()
            .sourceOutput(Path.of(args[1]))
            .resourceOutput(Path.of(args[2]))
            .classOutput(Path.of(args[3]))
            .groupId(args[4])
            .artifactId(args[5])
            .build();
        Class<?> application = Class.forName(args[0], false, Thread.currentThread().getContextClassLoader());
        System.out.println(new SpringAot(application, settings).process());
    }

}
