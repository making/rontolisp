// GET /greeting?name=Spring: {"name":"Spring","message":"Hello, Spring!"}
package com.example;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class GreetingController {

    private final String greeting;

    public GreetingController(@Value("${hello.greeting}") String greeting) {
        this.greeting = greeting;
    }

    @GetMapping("/greeting")
    public Greeting greeting(@RequestParam(defaultValue = "World") String name) {
        return new Greeting(name, this.greeting + ", " + name + "!");
    }

}
