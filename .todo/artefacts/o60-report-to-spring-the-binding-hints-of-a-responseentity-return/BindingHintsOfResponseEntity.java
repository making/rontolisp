// The reflection hints of a handler method returning ResponseEntity<String>, in a
// @RestController and in a @Controller (ControllerMappingReflectiveProcessor, through
// @RequestMapping's @Reflective):
//
//   java -cp <spring-web and what it needs> BindingHintsOfResponseEntity.java
//
import java.util.TreeSet;

import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.annotation.ReflectiveRuntimeHintsRegistrar;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

public class BindingHintsOfResponseEntity {

    @RestController
    static class Rest {

        @GetMapping("/")
        ResponseEntity<String> hello() {
            return ResponseEntity.ok("hello");
        }

    }

    @Controller
    static class Plain {

        @GetMapping("/")
        ResponseEntity<String> hello() {
            return ResponseEntity.ok("hello");
        }

    }

    public static void main(String[] args) {
        for (Class<?> controller : new Class<?>[] { Rest.class, Plain.class }) {
            RuntimeHints hints = new RuntimeHints();
            new ReflectiveRuntimeHintsRegistrar().registerRuntimeHints(hints, controller);
            TreeSet<String> types = new TreeSet<>();
            hints.reflection().typeHints().forEach(hint -> types.add(hint.getType().getName()));
            System.out.println(controller.getSimpleName() + ": " + types.size() + " types");
            types.forEach(type -> System.out.println("  " + type));
        }
    }

}
