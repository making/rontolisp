// A controller that greets with a class it finds by a name computed from the request:
// GreeterRuntimeHints, which @ImportRuntimeHints names, declares the classes it may find.
package com.example;

import java.util.Locale;

import org.springframework.context.annotation.ImportRuntimeHints;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ImportRuntimeHints(GreeterRuntimeHints.class)
public class GreetingController {

    // GET /greet/english/Ann: com.example.greeters.English, made by its constructor
    @GetMapping("/greet/{language}/{name}")
    public String greet(@PathVariable String language, @PathVariable String name)
            throws ReflectiveOperationException {
        String type = "com.example.greeters." + language.substring(0, 1).toUpperCase(Locale.ROOT)
                + language.substring(1);
        Greeter greeter = (Greeter) Class.forName(type).getDeclaredConstructor().newInstance();
        return greeter.greet(name);
    }

    // GET /greet/esperanto/Ann: no such class
    @ExceptionHandler(ClassNotFoundException.class)
    public ResponseEntity<String> onNoGreeter(ClassNotFoundException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body("no greeter " + ex.getMessage());
    }

}
