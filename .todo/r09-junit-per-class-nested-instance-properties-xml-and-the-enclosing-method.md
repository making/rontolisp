# Four places a run of Java tests, or its library, does other than a JDK

Difficulty: Low

Found while Spring Boot's tests were made to run (2026-12-30); probes in `.todo/artefacts/r06-spring-boot-tests/`.

1. **A `@Nested` class that is `PER_CLASS` in one that is `PER_METHOD`**: the plain run (no extension of the program's)
   makes a new instance of the class around for every test of the nested one; JUnit, and the extended run, use the one
   the shared instance was made in (`.kb/java-frontend.md`, "`PER_CLASS` in `PER_METHOD`").
2. **`Properties.loadFromXML` stores through `put`**, a JDK's through `setProperty`, which a subclass's override shows
   (`properties/Put.java`, `jdk.txt`).
3. **`Class.getEnclosingMethod` of a local or an anonymous class** is refused where it runs. A JDK answers the method,
   and `null` where the class stands in a constructor or an initializer (`enclosing-method/Enclosing.java`). The
   lowering knows where a class is declared; the `Method` is one of `getDeclaredMethods()` of the class around.
4. **Three texts of the library's part of AssertJ** (`assertj/`): `containsSubsequence` of texts found in another
   order lacks `but "John" was found before "joined"`; two unequal values that print alike are told apart by class and
   hash code (`expected: ""abc" (String@2d6a9952)"`); a nested class is named `CharSeq.Text`, not `CharSeq$Text`.

Each needs a case of `java-spec.yaml` extended with the JDK's lines, and no program's module larger.
