# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default); gzip is recorded beside it
and must not be what pays (`.kb/size-measurement.md`). A smaller module is also a shorter
Cranelift compile, which is spring-di's start-up without wasmtime's cache (1.5 s against
0.24 s with it).

Measured 2026-12-07 on develop `2d6398133` (the exec jar, `-o x.wasm`, 61 s, 2.4 GB RSS):

| flags | bytes | gzip -9 | code | data | globals |
|---|---|---|---|---|---|
| default | 6,490,350 | 1,654,892 | 4,301,777 (15,192 functions) | 2,119,306 (1,691 segments) | 52,704 (10,538) |
| `--optimize=size` | 5,525,125 | 1,383,106 | 3,335,804 (15,805 functions) | 2,119,447 | 52,704 |

The past cuts (each under 1 % at the end) are in `.kb/java-frontend.md` ("Spring Framework's
spring-context" and the table sections after it) and `.kb/wasm-function-body-size.md`.
Small cuts of one table at a time are exhausted; what is left is structural:

1. **A census first**: the code by what it is (the Java library's functions, Spring's methods,
   the run time, the tables and dispatchers, the start function), the data by what it holds
   (string literals, the class and member texts, annotation lines, the reachability metadata,
   resources), and per function the bytes a body spends on its frame, its boxing, its
   checks. Name the five largest kinds; each lever below is sized against it before it is
   made.
2. **What the program reaches**: the methods kept that never run on this path (JFR's
   `jdk.MethodTiming` over a JDK run counted 1,433 methods invoked; the module keeps
   15,000 functions). What keeps each kept function alive -- a virtual dispatch over every
   implementor, reflection's tables over every member, a static initializer -- and whether
   the program's reach can be narrowed by what is provable (a class never instantiated, a
   member reflection cannot name) without changing any output.
3. **The data**: 2.1 MB, a third of the module. Whether it is held in the form read
   (a text parsed where the program runs) at its smallest; duplicates across segments.
4. **The code's idioms**: the instruction sequences most repeated across the 15,000 bodies
   (a check, a box, a call's argument shuffle) and whether a shared helper or a narrower
   type removes them; `--optimize=size`'s passes that the default lacks and why the default
   is 0.97 MB larger.

Every change: the four backends' output the same, spring-di's `Hello, Spring!` on Preview 1,
the component and `--native`; the other Java examples' and `size-report/`'s wasm not larger
(list the ones that change); the start-up with and without wasmtime's cache recorded.
Record each lever's measured bytes in `.kb` whether made or rejected.
