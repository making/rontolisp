# `-parameters`: a parameter's name kept as javac's `-parameters` keeps it

Difficulty: Medium

Goal: a switch of the Java front end standing for javac's `-parameters`, under which
`Parameter.getName()` answers the declared name and `isNamePresent()` true (with the modifiers
javac's `MethodParameters` attribute records: `final`, implicit, synthetic), for the program's
classes and the library classes read as source; off, what it answers today (`arg0` .., javac
without `-parameters`). The Maven plugin passes it when the project's maven-compiler-plugin
does (`<parameters>true</parameters>` or `-parameters` among `compilerArgs`), as Spring Boot's
parent POM sets.

Measured 2026-12-10 (`.kb/webmvc-fn-lite.md`, "Annotated controllers"): Spring Framework 7
reads a handler parameter's name only from `Parameter.getName()`
(`StandardReflectionParameterNameDiscoverer`); `@PathVariable String who` answers 400 `Name for
argument of type [java.lang.String] not specified, and parameter name information not available
via reflection. Ensure that the compiler uses the '-parameters' flag.` on every backend, where a
JDK running classes javac compiled with `-parameters` answers the route. An annotation naming
it (`@PathVariable("who")`) works today.

1. A java-spec case first: `getParameters()` of a method, a constructor, a lambda's target, an
   inner class's constructor, a record's canonical constructor and an enum's constructor,
   compiled by javac with `-parameters` on the JDK leg, under the switch on the others.
2. The switch (a name a javac user recognizes; `--help=frontend:java`), and the plugin's
   mapping; the names come from `%class-parameters`' data (`.kb/java-frontend.md`, "Generic
   types, records and the annotations of members", "Parameters"), made only where the program
   asks a parameter's name.
3. `doc/{en,ja}/java/` (the option, `deviations.md`'s line about names), the plugin's doc,
   `.kb/java-frontend.md`.

Constraints: provenance rules of `.kb/java-frontend-provenance.md` (javac's documented
behaviour, the JVMS `MethodParameters` attribute, probes). Without the switch every output
byte-identical.
