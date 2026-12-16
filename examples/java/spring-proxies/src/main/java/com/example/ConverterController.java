// Found by WebMvcApplication's component scan alone (Application's context names its beans
// one by one): whether WebConfig's @Bean method, called again, answers the converter bean
// Spring MVC was given -- what the proxy of a @Configuration is for.
package com.example;

import am.ik.json.spring.TinyJsonHttpMessageConverter;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ConverterController {

    private final WebConfig config;

    private final TinyJsonHttpMessageConverter converter;

    public ConverterController(WebConfig config, TinyJsonHttpMessageConverter converter) {
        this.config = config;
        this.converter = converter;
    }

    // GET /converter: true, one converter however often the method is called
    @GetMapping("/converter")
    public String converter() {
        return Boolean.toString(this.config.jsonConverter() == this.converter);
    }
}
