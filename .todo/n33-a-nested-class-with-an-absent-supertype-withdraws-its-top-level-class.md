# n33. Java front end: a nested class whose supertype the subset lacks withdraws its top-level class

Difficulty: Medium

A JVM loads a nested class apart from the class around it, so a nested class implementing
an interface the run time lacks fails only where it is made. Here the whole top-level class
goes (measured 2026-11-29 on the tree of origin/integration 824548527):

```java
// lib/p/Outer.java, read through --java-source-path lib
package p;
public final class Outer {
	public static String hello() { return "hello"; }
	static Object trusting() { return new Any(); }
	private static final class Any implements javax.net.ssl.X509TrustManager { /* the three methods */ }
}
// Main.java
public class Main { public static void main(String[] args) { System.out.println(p.Outer.hello()); } }
```

`rontolisp --java-source-path lib Main.java`: `error: lib/p/Outer.java:13:44: the class
javax.net.ssl.X509TrustManager is not supported by the experimental Java subset yet`; a JDK
prints `hello`. Reached from a dependency's body, every statement naming `Outer` throws
`NoClassDefFoundError` (`the class p.Outer cannot be read: ..`). `jdbc-postgresql` met it with
its TLS trust manager and moved the class to a file of its own (`.kb/jdbc-postgresql.md`,
"Decisions", TLS).

Expected: the nested class withdrawn alone (`.kb/java-frontend.md`, "A library from the
source path": "a class whose supertype is absent is withdrawn"), `new Any()` the statement
that throws, `Outer` and its other members as they are (in the program's own files the
refusal where it is written may stay). Pin it in the java-spec case
`a-library-s-code-naming-what-the-subset-lacks-throws-only-where-it-runs`.
