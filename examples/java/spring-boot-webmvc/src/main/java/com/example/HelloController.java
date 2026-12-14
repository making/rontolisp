// A controller of Spring MVC's annotations: a property of application.properties, a path
// variable, query parameters with a default and a conversion, a record written and read as
// JSON, and an exception handler.
package com.example;

import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloController {

    private final String greeting;

    public HelloController(@Value("${hello.greeting}") String greeting) {
        this.greeting = greeting;
    }

    @GetMapping("/")
    public String hello() {
        return this.greeting + " World!";
    }

    // GET /hello/Spring, GET /hello/Spring?greeting=Hi
    @GetMapping("/hello/{name}")
    public String greet(@PathVariable String name, @RequestParam(required = false) String greeting) {
        return ((greeting != null) ? greeting : this.greeting) + ", " + name + "!";
    }

    // GET /add?a=2&b=3; b is 1 when it is absent, and a that is no int is a 400
    @GetMapping("/add")
    public String add(@RequestParam int a, @RequestParam(defaultValue = "1") int b) {
        return Integer.toString(a + b);
    }

    // GET /greeting/Spring: the record as JSON, {"name":"Spring","message":"Hello, Spring!"}
    @GetMapping("/greeting/{name}")
    public Greeting greeting(@PathVariable String name) {
        return new Greeting(name, this.greeting + ", " + name + "!");
    }

    // POST /greeting with {"name":"json","message":"Hi"}: the record read from the body,
    // answered with its name in capitals; a body that is no such JSON is a 400
    @PostMapping("/greeting")
    public Greeting echo(@RequestBody Greeting greeting) {
        return new Greeting(greeting.name().toUpperCase(Locale.ROOT), greeting.message());
    }

    @GetMapping("/fail")
    public String fail() {
        throw new IllegalArgumentException("bad input");
    }

    // Also what a parameter's conversion throws: NumberFormatException is one.
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<String> onIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body("error: " + ex.getMessage());
    }

    public record Greeting(String name, String message) {
    }

}
