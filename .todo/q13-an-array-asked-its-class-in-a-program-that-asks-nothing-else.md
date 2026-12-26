# q13. `new T[0].getClass()` fails: `%array-class` is undefined

Difficulty: Low

Found 2026-12-26, on every backend tried (interpreter, JVM):

```java
public class A {
    record T(int x) { }
    public static void main(String[] args) {
        Class<?> c = new T[0].getClass();
        System.out.println(c == new T[1].getClass());   // the JDK: true
    }
}
```

`java.lang.RuntimeException: The function %array-class is undefined`; compiled, the warning
`the function %array-class is undefined; compiled as a call-time error` as well. With the array
held as an `Object` first, or a `String[]` or an `int[]`, the answer is right.

`JavaLowering.classOf` (`asksArrayClasses()`, then `ARRAY_CLASS`) emits the call; the function's
definition is written only where something else asked for the arrays' classes. Extend the java-spec
case that asks arrays their classes with one that asks nothing else (a `standalone:` one, since the
corpus as one program always asks).
