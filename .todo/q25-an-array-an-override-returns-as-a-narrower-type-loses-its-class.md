# q25. An array an override returns as a narrower type loses its class (Java front end)

Difficulty: Low

An array of `long`, of `short` or of references has the class the run time recorded where its
static type was widened (`.kb/java-frontend.md`, "The class of an array"). A call of a method an
override narrows the return type of widens nothing: the override's `return` converts a `String[]`
to a `String[]`, and the call's type is the wider one already. Found 2026-12-27 (run on the
interpreter of `7f726ad27`; the front end decides it for every backend):

```java
import java.util.function.Supplier;

public class P {
    interface Source { Object get(); }
    static class Texts implements Source { public String[] get() { return new String[] { "n" }; } }
    static abstract class Above { abstract Object[] rows(); }
    static class Under extends Above { String[] rows() { return new String[] { "r" }; } }
    static class Longs implements Supplier<Object> { public long[] get() { return new long[] { 5 }; } }
    interface Made<T> { T made(); }
    record Held(String[] made) implements Made<String[]> { }
    static String is(Object o) { return o.getClass().getName() + " " + (o instanceof String[]); }

    public static void main(String[] args) {
        Source source = new Texts();
        Above above = new Under();
        Supplier<Object> longs = new Longs();
        Made<?> held = new Held(new String[] { "h" });
        System.out.println(is(source.get()) + "; " + is(above.rows()) + "; " + is(longs.get()) + "; " + is(held.made()));
    }
}
```

A JDK: `[Ljava.lang.String; true; [Ljava.lang.String; true; [J false; [Ljava.lang.String; true`.
Here: `[Ljava.lang.Object; false` four times, and `(String[]) source.get()` is refused with a
`ClassCastException`. A lambda, a method reference (`Supplier<Object> s = P::texts`) and a
constructor reference (`IntFunction<Object> m = String[]::new`) are right: they convert.

To change, in a program that records (`JavaClasses.arrayTypes`): the override's result is
`widened` to the return type of the method it overrides where the two erase otherwise and its own
is an array the vector does not tell -- at its `return`, or in its arm of the wider method's
dispatch, so that a call typed by the override pays nothing. Measure both (spring-di, the Boot
Worker; raw and gzip -9) and keep the smaller. A program that records nothing, and one with no
such override, stay byte-identical.

Extend java-spec `an-array-is-a-vector-with-the-default-of-its-element-type` with the program
above.
