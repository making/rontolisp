// A controller of Spring MVC's annotations: a path variable, query parameters with a default
// and a conversion, JSON bodies both ways as tiny-json's values and as a Map, and an
// exception handler. The parameters are named by their declarations, which javac keeps
// with -parameters (the pom's maven.compiler.parameters).
package com.example;

import java.util.LinkedHashMap;
import java.util.Map;

import am.ik.json.JsonNode;
import am.ik.json.JsonObject;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloController {

    @GetMapping("/")
    public String hello() {
        return "Hello World!";
    }

    // GET /hello/Spring, GET /hello/Spring?greeting=Hi
    @GetMapping("/hello/{name}")
    public String greet(@PathVariable String name, @RequestParam(defaultValue = "Hello") String greeting) {
        return greeting + ", " + name + "!";
    }

    // GET /add?a=2&b=3; b is 1 when it is absent, and a that is no int is a 400
    @GetMapping("/add")
    public String add(@RequestParam int a, @RequestParam(defaultValue = "1") int b) {
        return Integer.toString(a + b);
    }

    // POST /echo {"x": 1}: the body as tiny-json's object, inside another
    @PostMapping("/echo")
    public JsonObject echo(@RequestBody JsonObject body) {
        return new JsonObject().put("received", body);
    }

    // POST /kind 1: the kind of any JSON value
    @PostMapping("/kind")
    public JsonNode kind(@RequestBody JsonNode body) {
        String kind = body.isObject() ? "object" : body.isArray() ? "array" : body.isString() ? "string"
                : body.isNumber() ? "number" : body.isBoolean() ? "boolean" : "null";
        return new JsonObject().put("kind", kind).toNode();
    }

    // POST /map {"x": 1}: the body as plain Java values, and the class of each member's
    @PostMapping("/map")
    public Map<String, Object> map(@RequestBody Map<String, Object> body) {
        Map<String, Object> types = new LinkedHashMap<>();
        body.forEach((key, value) -> types.put(key, (value != null) ? value.getClass().getSimpleName() : null));
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("received", body);
        answer.put("types", types);
        return answer;
    }

    @GetMapping("/fail")
    public String fail() {
        throw new IllegalArgumentException("bad input");
    }

    // Also what a parameter's conversion throws: NumberFormatException is one.
    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public String onIllegalArgument(IllegalArgumentException ex) {
        return "error: " + ex.getMessage();
    }
}
