# sxhash

`(sxhash object)`

Returns a non-negative integer hash of the object, hashing integers, characters, strings, symbols, and conses by structural content (anything else hashes to 0). A tree of conses is hashed by its first hundred or so, so circular structure has a hash too and two long lists that differ late can share one. Values are stable within a run but NOT specified across backends.

```lisp
(= (sxhash "ab") (sxhash "ab")) ; => T
```
