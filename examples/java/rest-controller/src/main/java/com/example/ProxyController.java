// Found by WebMvcApplication's component scan: one endpoint calling each of
// WebConfig's class-based AOP proxies -- a scoped proxy, a @Lazy injection and an
// advised ProxyFactoryBean -- whose answers show the proxy rather than its target.
package com.example;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ProxyController {

    private final WebConfig.Greeter greeter;

    private final WebConfig.Helper helper;

    private final WebConfig.Speaker speaker;

    public ProxyController(WebConfig.Greeter greeter, WebConfig.Helper helper, WebConfig.Speaker speaker) {
        this.greeter = greeter;
        this.helper = helper;
        this.speaker = speaker;
    }

    // GET /proxy: the three proxies, as a JDK answers them
    @GetMapping("/proxy")
    public String proxy() {
        return this.greeter.greet() + " " + this.helper.describe() + " " + this.speaker.speak();
    }

}
