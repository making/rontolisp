# Jackson's bytes in the Spring Boot Worker

Difficulty: High

Filed 2026-12-14 from o34, which made `examples/java/spring-boot-webmvc` keep Jackson (the
starter's default). Measured by the CLI of the pom's `worker` execution (the bytes `mvn
package` gives), each lead switched off alone in a build that is no valid one
(`.kb/servlet-httpserver.md`, "Where Jackson's bytes go"):

| | raw | gzip -9 |
| --- | --- | --- |
| the Worker with Jackson, 2026-12-14 | 8,006,868 | 2,730,013 |
| the same, 2026-12-16 (three levers of the image, thread groups, two lowering passes) | 7,691,044 | 2,623,752 |
| the example without Jackson, that tree | 6,212,831 | 2,134,585 |
| Jackson's share | +1,478,213 | +489,167 |
| the Worker after the image's encoding and its unnamed structures | 7,551,159 | 2,538,009 |

Left, each re-measured 2026-12-16:

1. **The fold's reach of Jackson** (46,334 of 53,593 functions; Jackson's own 547,047 B of
   code, `%v` dispatchers +77,050). A request's JSON type is any type: the handler's
   parameter and return types come through `Method` reflection, so
   `DeserializationContextExt.readRootValue` -> `ValueDeserializer.deserialize%v` reaches
   every deserializer (`java.time`'s, `InetAddressValidator`, the primitive arrays'), and
   the error page's map serializes values of any class. What would cut it: the heap's
   `HandlerMethod`s and their `MethodParameter`s known to the walk through the mapping
   registry's lookup, and `getClass()` of an instance answering its class's object, which
   `.kb/startup-image.md`, "The bound, and what holds the reach", finds the same floods
   behind (`-Drontolisp.startup-image.fold.stats=true` with `.fold.reached` and
   `.fold.edges` writes the chains).
2. **The library classes above a declared one, described whole** (`JavaLowering.declare`):
   -203,367 / -55,923 B switched off, Spring's included; the metadata's `tools.jackson`
   entries with the classes above them -94,446 / -27,831. They make `getMethods()` of a
   declared class the JDK's list. Two ways, to be chosen first:
   - as `native-image` answers (`.kb/java-frontend.md`, "Reflection from reachability
     metadata"): a class above answers as one no entry names, and a declared class lists
     the public methods above it that the program calls. Smaller, but `getMethods()` then
     differs from the JDK's where it lists a method nothing calls (the java-spec
     `labelled` case), against the aim of the JDK's output;
   - the same answers, cheaper: an arm whose class answers members none of which runs
     (253 of `%class-members`' 609 library arms, 681,161 of its 2,465,328 characters of IR)
     as a line of one text, as the JDK's classes' are (`jdkMembersText`, `Method.jdkAll`);
     the generic, annotation and lookup tables keyed by the same members alike.
3. **Structures no run can make, still named** (410 of 6,057: neither the image holds one
   nor kept code makes one, mostly exception classes): their tags stay in the tests and
   dispatches over their classes, so their layouts stay (some 125 B each, ~50 KB). A test
   of a tag no instance can carry is false; once the fold rewrites those, the structures
   go as the unnamed ones do (`StartupImage.withoutUnnamedStructures`).

Not left: the interned constants. None interned is now the larger build (7,704,399 /
2,647,860), so a literal per text cannot gain on wasm (`.kb/java-frontend.md`, "`==` of two
strings is `eq`").

No Worker may grow; the other Java examples' modules the same or smaller.
