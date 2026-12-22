# The raw bytes a class found by a handed-on name costs the Spring Workers

Difficulty: Medium

Filed 2026-12-22 out of o76. A constant name a helper hands on to `Class.forName` finds a
class of the source path, as a JDK finds one on its class path (`.kb/java-frontend.md`,
"Reflection from reachability metadata", "A constant name handed on to `Class.forName` finds
its class"). Each class found is a class object the program then holds, and three of the five
Workers grew in raw bytes for it; with gzip two of the three are smaller.

## Measured (2026-12-22, closed Workers by `mvn package`, raw / gzip -9, 6be824aa8 -> the tree with the rule)

| Worker | before | after | |
| --- | --- | --- | --- |
| hello-servlet | 205,344 / 90,269 | the same bytes | |
| hello-mvcfn-spring | 799,624 / 437,450 | 799,710 / 437,485 | +86 / +35 |
| mvcfn-spring | 1,672,878 / 826,184 | 1,672,154 / 825,420 | -724 / -764 |
| rest-controller | 1,933,852 / 955,153 | 1,934,164 / 954,340 | +312 / -813 |
| `spring-boot-webmvc` | 4,524,226 / 2,210,814 | 4,526,000 / 2,208,541 | +1,774 / -2,273 |

The same day's pack in Huffman codes, table search and intern table
(`.kb/optimize-dead-code-elimination.md`, "The initial memory, packed: Huffman codes by
block"; `.kb/java-frontend.md`, "At the size levels a search of 128 runs or more is a table
in the data"; `.kb/symbol-runtime-api.md`) made the five 203,096 / 88,936, 777,533 /
421,069, 1,629,019 / 794,285, 1,880,754 / 917,004 and 4,381,187 / 2,111,787 with the rule:
each under 6be824aa8's by those three, so a lever of this item is measured against the tree
it is made on, not against that commit.

The three MVC Workers find one class more (`RestClientException`), Boot nine. The words of a
refusal cut where it runs paid for it before the range-coded pack (on c3024a058 the four
were +149, -553, +212 and -659 raw); the pack takes those words for less than their length.
By section, the Boot Worker: code 3,465,888 -> 3,469,661 (+3,773, 21 functions more), data
925,820 -> 923,430; hello-mvcfn-spring's: code +76, data +10.

The other Java examples (every pom and the size report's rows, 38 modules): 28 the same
bytes. `logging`'s three modules +146 to +156 raw (-9 to -23 gzip; it finds no name more
and prints the same: the class a JVM refuses to link that a name of its finds has its class
object now); `spring-di` -342 and -402; `spring-proxies` 13,986,542
-> 13,984,737, its Worker 2,413,947 / 1,172,850 -> 2,412,936 / 1,172,958;
`spring-boot-runtime-hints` -6,441; **`rest-controller -Pwebmvc`'s Worker 2,186,651 /
1,078,754 -> 2,189,897 / 1,078,401 (+3,246 / -353)**, its code 1,677,741 -> 1,680,934 for
14 functions more, and `rest-controller`'s component 2,181,887 / 1,075,136 -> 2,185,276 /
1,074,924 (+3,389 / -212): more than the classes found explain, the size of a change of
the ids the `_dispatch_*` selectors are encoded by
(`.kb/optimize-dead-code-elimination.md`, "Sparse arity ladders").

## Levers, each to measure first

1. **`%class-named` is an arm a class** (`JavaLowering.classNamedFunction`: `(equal name
   "..") object`, 12 B of code each): 4,517 B of the Boot Worker's code for 376 classes,
   143 B of hello-mvcfn-spring's, 194 B of rest-controller's. Where the class objects are
   made by their places (`lazyObjects`) each one's name is in `%class-names` already: one
   search of the places a name may find, their numbers a text, in the place of the arms. A
   small program keeps its arms (a count under which the search costs more).
2. **`%class-initialize`** the same way: 817 B of the Boot Worker's, an arm a class that has
   an initializer.
3. **The words every subset refusal ends with**, `is not supported by the experimental Java
   subset yet`: 29 of hello-mvcfn-spring's 69 distinct messages (52 characters each), joined
   where the error is made instead of written in each. What the pack leaves of them is the
   first measurement.
4. **`rest-controller`'s component and its `-Pwebmvc` Worker**: where their 3.2 to 3.4 KB
   of code went (`-Drontolisp.wasm.debug-func-sizes`: the arity ladders, or the rule).

## Exit

None of the five Workers larger in raw bytes than at 6be824aa8, the answers of the six
served Spring programs a JDK's (`FetchSpecE2eTest#javaHttpServer` under `spring`); or the
levers measured and what is left stated where the numbers are.
