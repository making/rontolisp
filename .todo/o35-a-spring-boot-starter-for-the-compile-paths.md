# A Spring Boot starter that leaves out what the compile paths do not take

Difficulty: Medium

Filed 2026-12-13 from the Spring Boot example (`examples/java/spring-boot-webmvc`). Beside
the plugin, its pom differs from Spring Initializr's in one dependency
(`servlet-httpserver-spring-boot`) and four exclusions under `spring-boot-starter-webmvc`,
which an author has to copy and understand. Each was measured 2026-12-13 by taking it out
(the lines are in `.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/README.md`
while that item is open, and in `.kb/servlet-httpserver.md`):

| Excluded | Why | What ends the need |
|---|---|---|
| `spring-boot-starter-tomcat` | Spring's AOT processing freezes Tomcat's factory and its customizer beans (`javax.management.MBeanRegistration`) | nothing: `servlet-httpserver` is the server |
| `spring-boot-starter-logging` | logback's lowering stops at `RollingCalendar` (`GregorianCalendar(TimeZone, Locale)`); the diagnostic there, `cannot reference this before supertype constructor has been called`, names another cause than the missing constructor | the decision below |
| `spring-boot-starter-jackson` | o34 (the lowering stops at `CoreXMLDeserializers`) | o34 |
| `org.yaml:snakeyaml` | size: 152,755 B raw / 59,591 gzip -9 of the Worker; an `application.yaml` fails at `new InputStreamReader(InputStream, CharsetDecoder)` | the constructor, then a decision by the measured size |

Decisions that are the user's, to ask before building:

1. A published starter (a pom only: `spring-boot-starter-webmvc` with the exclusions and
   `servlet-httpserver-spring-boot`), so the example's pom has one dependency for Spring
   Initializr's `spring-boot-starter-webmvc`. A new artifact on Central and its deploy
   workflow.
2. Logging. With logback out, the application logs through `java.util.logging`: on the
   compile paths and under `mvn spring-boot:run` in Spring Boot's format, under `java -jar`
   on a JDK in `java.util.logging`'s two-line default (the formatter is found on the system
   class path only, a limit Spring Boot's reference names). Either that is the documented
   logging system, or logback is made to compile (the constructor above, then the stops
   after it, unmeasured) and the starter keeps `spring-boot-starter-logging`.

Then, whatever is decided: the missing constructors (each a library class with its source of
truth and its test, `.kb/java-frontend-provenance.md`), `application.yaml` read on the four
backends, the diagnostic that names the wrong cause, the example's pom and the docs' table
(`doc/en/java/spring-mvc.md`, "A Spring Boot application") and its mirror.
