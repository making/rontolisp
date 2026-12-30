// The controller alone, asked through MockMvc: no server.
package com.example;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(properties = "hello.greeting=Hi")
class GreetingControllerTests {

    @Autowired
    MockMvc mockMvc;

    @Test
    void greetsTheWorld() throws Exception {
        this.mockMvc.perform(get("/greeting"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.message").value("Hi, World!"));
    }

    @Test
    void answersJson() throws Exception {
        this.mockMvc.perform(get("/greeting").param("name", "Spring"))
            .andExpect(content().contentTypeCompatibleWith("application/json"))
            .andExpect(content().json("{\"message\": \"Hi, Spring!\"}"));
    }

}
