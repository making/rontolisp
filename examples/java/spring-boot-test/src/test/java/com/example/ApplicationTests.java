// The application on a random port, asked over HTTP.
package com.example;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
class ApplicationTests {

    @Autowired
    RestTestClient client;

    @Test
    void greetsByName() {
        this.client.get()
            .uri("/greeting?name={name}", "Spring")
            .exchange()
            .expectStatus()
            .isOk()
            .expectBody(Greeting.class)
            .isEqualTo(new Greeting("Spring", "Hello, Spring!"));
    }

    @Test
    void anotherPathIsNotFound() {
        this.client.get().uri("/greetings").exchange().expectStatus().isNotFound();
    }

}
