# servlet-httpserver-spring-boot-starter-webmvc

Spring Boot's `spring-boot-starter-webmvc` with
[`servlet-httpserver`](../servlet-httpserver) as the web server in the place of Tomcat
([`servlet-httpserver-spring-boot`](../servlet-httpserver-spring-boot)). An application
that Spring Initializr wrote names it in the place of `spring-boot-starter-webmvc` and
changes nothing else:

```xml
<dependency>
    <groupId>am.ik.servlet</groupId>
    <artifactId>servlet-httpserver-spring-boot-starter-webmvc</artifactId>
    <version>0.1.0-SNAPSHOT</version>
</dependency>
```

The application keeps the rest of the starter -- Spring MVC, Jackson, logback through
`spring-boot-starter-logging` -- but SnakeYAML: the configuration Spring Initializr writes is
`application.properties`, and SnakeYAML is 0.15 MB of a Cloudflare Worker compiled by
rontolisp. An application reading `application.yaml` names `org.yaml:snakeyaml` itself. The
jar has no classes, as Spring Boot's starters have none; the versions of what it brings are
the application's Spring Boot's.
