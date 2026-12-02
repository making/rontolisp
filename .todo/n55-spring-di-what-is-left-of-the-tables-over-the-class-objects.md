# spring-di: what is left of the tables over the class objects

Difficulty: Medium

`examples/java/spring-di`, Preview 1 6,624,543 B (2026-12-02, the constructors of the JDK
and `%class-constructor` texts: `.kb/java-frontend.md`, "The constructors are texts too").
Each item under 1 % of the module:

1. **The annotation tables** (`%class-annotations` 49,643 B of wasm, `%class-annotated`
   28,938, `%class-annotation` 9,405): 49 of `%class-annotations`' 127 arms are classes of
   the JDK whose members' annotations are forms (`JdkAnnotations.marker`, `deprecated`,
   ..: `@IntrinsicCandidate` 72, `@Deprecated` 87, `@CallerSensitive` 17). Each is
   `jdkAnnotation`'s parse of its text and the place of its type's object: a line a class
   of `member which place text` entries, parsed where the program runs as the lowering
   parses it, is the lever.
2. **The `%class-of` functions of fewer than 64 classes** (44 functions, 9,892 B:
   `SpelNodeImpl`'s 1.9 KB, `BeansException`'s 1.1, `Converter`'s 0.9, a test each class).
3. **The arms of short bodies alike** (`(vector)`, `(cond)`, a call of one argument: under
   the 24 characters `JavaLowering.merged` takes, where an `or`'s test costs what the body
   saves): the place mapped to a body by a text (`%java-text-placed`), each body once, as
   `textual` does for literals, where the text's bytes are fewer than the tests'.
   Unmeasured.

`%class-constructor%placed%make`'s 503 arms are some 23 B each, 14 of them the test: a
`br_table` by the place is `.todo/n53`'s.

Measure each against the same build before it: Preview 1, the component, `--native`, and the
start-ups (`.kb/java-frontend.md`, "Spring Framework's spring-context").
