// A Spring Boot application as Spring Initializr writes one: the auto-configuration makes
// the DispatcherServlet and the web server, and nothing here is written for WebAssembly.
package com.example;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        SpringApplication.run(Application.class, args);
    }

}
