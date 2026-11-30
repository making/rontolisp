# A nested class whose supertype the subset lacks still takes its file

Difficulty: High

A library's nested class implementing a JDK interface the subset lacks (`X509TrustManager`)
withdraws its whole file, the top-level class included, where a JVM loads the nested class
apart and runs the rest. `jdbc-postgresql` keeps
`AnyCertificate` in a file of its own for it. A nested class under a class missing where the
program runs already goes alone (`.kb/java-frontend.md`, "A NESTED class whose supertype is
gone goes alone").

Letting it go alone was measured and undone (numbers in the same `.kb` passage): with
AssertJ 3.27.7 and Byte Buddy 1.18.3 the subset's static reach lowered `Assumptions`' static
initialization, which makes a `ByteBuddy`, then ASM, to a refusal no statement defers
(`Integer.TYPE`), a JVM method over 64 KB and 10 s -> 192 s; JDK 25 runs the same test methods
loading no Byte Buddy class at all. No link rule removes that code: a JVM has
`InvocationHandler`, and every class on the way links.

Since 2026-12-01 (n47) `InvocationHandler` is a library interface (Spring's DI path runs
`SerializableTypeWrapper`, whose nested handler implements it): the AssertJ case now reaches
Byte Buddy as the measurement above did, and passes -- the interpreter 15 s -> 69 s, the JVM
leg's compile ~125 s (`.kb/java-frontend.md`, "A NESTED class whose supertype is gone goes
alone"). Bounding the reach (step 2) is what brings that back.

Plan:

1. Measure what makes the subset reach `Assumptions` in that case (the chain from the test's
   code), and what of Byte Buddy a program of the subset can ever run (it makes classes where
   the program runs, which the subset cannot).
2. Find a rule that bounds the static reach to what can run, stated against a JDK's behaviour
   (a class a JVM never initializes on any path the program can take), or decide from the
   numbers that the file withdrawal is the subset's rule, written in the user documentation.
3. Then let such a nested class go alone, and measure `jdbc-postgresql` with `AnyCertificate`
   nested in `Tls` and the AssertJ case (classes kept, compile time, sizes).
