# A wasm function takes its parameters in the order its calls compute them

Difficulty: Medium

`P; local.set A; Q; X; local.get A; call f`, where X holds a call too, keeps its local: P runs first and is
passed last (`.kb/optimize-dead-code-elimination.md`, "The order of the operands"). Were A f's first
parameter, P's value would stay on the operand stack, and the store and the load, two bytes each, would go.

Counted 2026-12-24 in spring-boot-webmvc's Worker (3,253,840 B, the values held):

| | sites | bytes |
| --- | ---: | ---: |
| a call an argument of which is stored first and loaded behind others that call | 3,200, of 829 functions | 12,800 |
| the same, of a function most calls of which are such | 1,266 | 5,064 |
| of one function, five `eqref` parameters, a checked store into an array: 200 of its 207 calls | 200 | 800 |

An upper bound: two arguments of one call may want to change places with a third, and a call that computes its
arguments in order today would need a local then. A call whose arguments but one are locals and constants takes
any order.

The other thing left, smaller: a value loaded in a `block` or in an arm of an `if` right behind it could enter
the frame as its parameter. 570 values loaded once and 351 loaded once in each arm, at most 3.5 KB, less the
frame's type (4 to 6 B a kind) and a `drop` in an arm that does not load it.

Plan:

1. Which function the 207 calls are of, and whether what emits it (or the outliner) can give the order.
2. A pass over the functions no `ref.func`, table or export names: each call votes for the orders that need no
   store, the parameters are permuted where the module gets smaller, and the calls' pushes with them where they
   change nothing one another reads. `WasmOperandParams` has the calls and the signatures.
3. The random modules and the answers as for the values held; types: a permuted signature may be a new one.

Exit: no module of the Workers, the components and the corpus larger, the same answers on the four backends,
or the gain measured below 0.05 % and recorded.
