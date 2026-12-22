// A controller that asks another server through Spring's RestClient, the client
// RestClient.create() picks (the JDK's java.net.http), and answers with what it was
// answered: a text, a text sent on, octets sent on, a record read from JSON and sent on
// as JSON by Jackson, and the other server's refusal as a 502.
package com.example;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@RestController
public class RelayController {

    private final RestClient client = RestClient.create();

    // GET /relay?url=https://example.com/: the text the URL answers
    @GetMapping("/relay")
    public String get(@RequestParam String url) {
        return this.client.get().uri(url).retrieve().body(String.class);
    }

    // POST /relay?url=..: the request's text sent on, and what the URL answers to it
    @PostMapping("/relay")
    public String post(@RequestParam String url, @RequestBody String text) {
        return this.client.post()
            .uri(url)
            .contentType(MediaType.TEXT_PLAIN)
            .body(text)
            .retrieve()
            .body(String.class);
    }

    // PUT /relay?url=..: the request's octets sent on as they came
    @PutMapping("/relay")
    public String put(@RequestParam String url, @RequestBody byte[] octets) {
        return this.client.put()
            .uri(url)
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .body(octets)
            .retrieve()
            .body(String.class);
    }

    // GET /greeting?url=..: the JSON the URL answers read as a record, and answered as JSON
    @GetMapping("/greeting")
    public Greeting greeting(@RequestParam String url) {
        return this.client.get().uri(url).retrieve().body(Greeting.class);
    }

    // POST /greeting?url=.. with {"name":"..","message":".."}: the record sent on as JSON,
    // and the JSON the URL answers to it read as one
    @PostMapping("/greeting")
    public Greeting send(@RequestParam String url, @RequestBody Greeting greeting) {
        return this.client.post().uri(url).body(greeting).retrieve().body(Greeting.class);
    }

    // A status of 400 or more from the other server is an exception of RestClient's: a 502
    // that names the status.
    @ExceptionHandler(RestClientResponseException.class)
    public ResponseEntity<String> refused(RestClientResponseException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body("the other server answered " + ex.getStatusCode().value());
    }

    public record Greeting(String name, String message) {
    }

}
