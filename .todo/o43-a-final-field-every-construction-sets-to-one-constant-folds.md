# A final field every construction sets to one constant folds

Difficulty: Medium

`examples/java/mvcfn` grew +7,650 / +4,315 B (component, raw / gzip -9; the spring-webmvc build
+6,083 / +1,514) when it moved from its own converter to tiny-json 0.5.0's
`TinyJsonHttpMessageConverter(false)` (2026-12-14). The library's class reads and writes a `Map`
and a `List` behind `private final boolean mapAndList`. The program constructs it only with
`false`, yet the `Map` / `List` code is kept, since the branch reads a field.

1. Measure first: the same module with the converter's copy that has the field replaced by
   `false`. If the difference is not the field, record the numbers in `.kb/webmvc-fn-lite.md`
   and rewrite this item around what they show.
2. If it is: a final instance field that every constructor of the program's reachable `new`
   sites sets to the same constant (a literal through `this(..)` included) is that constant
   where the program is compiled, so the branches on it fold and the dead side is not
   emitted. What breaks the premise must keep the field: reflection that sets a final field
   after `setAccessible(true)` (the runtime allows it), a subclass's constructor, a
   `new` the program reaches only by reflection. Find how the compile path already decides
   reachability and constants (`.kb/java-frontend.md`) and extend that, not a new pass.
3. Sizes of every example module before and after; none may grow.

A second case (2026-12-14): `InputStreamReader`'s `decoding` is null in every constructor but
`(InputStream, CharsetDecoder)`, which only SnakeYAML's `UnicodeReader` calls. A program
reading through the other constructors keeps the null test and a `Decoding.fill` dispatcher
with no arm: +328 B of wasm (+308 at `--optimize=closed`, +168 B of jar) on a probe reading a
`BufferedReader` over a byte stream. Folded, it is byte-identical to the reader without it.
