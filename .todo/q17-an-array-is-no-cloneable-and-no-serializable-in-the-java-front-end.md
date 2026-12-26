# q17. An array is no `Cloneable` and no `Serializable` in the Java front end

Difficulty: Low

JLS 4.10.3 makes both supertypes of every array type; `JavaTypes.isSubtype` knows `Object` and the
array types alone. Found 2026-12-26 (run on the interpreter; the front end decides it for every
backend):

```java
import java.io.Serializable;
public class P {
    static String of(Object value) { return "Object"; }
    static String of(Serializable value) { return "Serializable"; }
    public static void main(String[] args) {
        System.out.println(of(new int[1]) + " " + of(args));   // the JDK: Serializable Serializable
    }
}
```

prints `Object Object`, a wrong answer with no message. Refused where nothing else applies:

- `Serializable kept = new String[] { "a" };` -- `incompatible types: String[] cannot be converted
  to Serializable`.
- `kind(new short[1])` of a `static Class<?> kind(Cloneable value)` -- `required: Cloneable; found:
  short[]`.
- `static <T extends Cloneable> T same(T value)` given a `long[]`; `Cloneable[] rows = new
  int[2][3];`; `List<? extends Serializable> kept = List.of(new String[] { "a" }, "b");`.

**An array of arrays is no `Cloneable[]` where the program runs either**: of `Object rows = new
int[2][3]`, `rows instanceof Cloneable[]`, `rows instanceof Serializable[]` (of a `String[1][1]` too)
and `Cloneable[].class.isInstance(rows)` are `false`, a JDK's `true`: `JavaLowering.arraySupertypes`
names of an array of arrays its inner's names and `Object[]`. An array of one dimension is right
there: `(Serializable) (Object) array`, `instanceof` and `getClass()` through the two answer as on a
JDK (`holdsArrays`), and the class objects do (`Serializable[].class.isAssignableFrom(int[][].class)`).

To change: `isSubtype` and `asSuper` of an `ArrayType`, then what follows from them -- the most
specific method, inference bounds, the least upper bound of an array and another type (JLS 4.10.4),
and `widened`, which must record an array converted to one of the two as it does one converted to
`Object` --, and the names an array of arrays is recorded with (two more in each such record: measure
the wasm of spring-di and the Workers, raw and gzip -9).

Extend a java-spec case of overloads or of arrays with the program above and the list. A program that
converts no array to the two and records no array of arrays must stay byte-identical.
