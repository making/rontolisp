# A constant lookup of a method an interface declares is refused

Difficulty: Low

A lookup naming a member by constants puts it in the program (`doc/en/java/deviations.md`), but one
of no parameter type is refused where the class has the method from an interface (measured
2027-01-01, JDK 25 beside the interpreter):

| Call | A JDK | Ours |
|---|---|---|
| `ArrayList.class.getMethod("stream").invoke(list)` | the stream | `UnsupportedOperationException: getDeclaredMethod("stream") of java.util.Collection, whose members the program does not keep` |
| `ArrayList.class.getMethod("reversed").invoke(list)` | the list | the same of `java.util.List` |
| `StringBuilder.class.getMethod("isEmpty")` | the method | the same of `java.lang.CharSequence` |

With parameter types it is answered (`HashSet.class.getMethod("removeIf", Predicate.class)`), as is
one a class above declares.

## Plan

`JavaLowering.literalMembers` has the member's row in the JDK's table, so its declaring class: note
it as one a lookup by a name alone asks (`named`), which gives it its names-only line. Held to a JDK
in java-spec's `a-class-is-a-value`. No program without such a lookup may change; the IR of the
Spring modules and of the Java examples compared byte for byte.
