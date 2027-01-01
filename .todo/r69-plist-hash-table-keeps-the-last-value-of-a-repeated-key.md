# `rontolisp:plist-hash-table` keeps the last value of a repeated key, alexandria's the first

Difficulty: Low

`(gethash :a (rontolisp:plist-hash-table '(:a 1 :a 2)))` is 2 on every backend. alexandria 1.0.1's answers 1
(measured 2027-01-02 on the copy under `src/test/resources/alexandria`), as `getf` of the plist does, and the reference
page says a program can switch to alexandria unchanged. `rontolisp:alist-hash-table` keeps the first, as alexandria's.

## Plan

1. Clojure's map literals and `clojure.lisp` call the same function and may want the last value (`hash-map`'s does):
   find which, and give them a function of their own or the store they need.
2. `rontolisp:plist-hash-table` stores a key it has not seen alone, the functions of one test with it
   (`LiteralTestTables.sources` makes them of its source). Measure what the look-up adds to the Workers of `examples/`
   that call it: about 20 B is expected, none where every key is a constant and no two are the same.
3. Extend `HashTableKeyPrograms`, and say which value is kept in `doc/{en,ja}/reference/functions/rontolisp-plist-hash-table.md`
   as the `alist-hash-table` page does.
