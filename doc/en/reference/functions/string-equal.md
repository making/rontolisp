# string-equal

`(string-equal string1 string2 &key start1 end1 start2 end2)`

Compares two strings character by character ignoring case and returns `t` when they match, `nil` otherwise. Characters are compared by Unicode code point as Java's `String.equalsIgnoreCase` does, so not only `"ABC"` and `"abc"` but also `"ÉCOLE"` and `"école"` or `"𐐀"` and `"𐐨"` are equal, while `char-equal` compares downcased code points (so `char-equal` of `#\ı` and `#\i` is `nil` where `string-equal` of them is `t`). Use `string=` for a case-sensitive comparison. `:start1`/`:end1`/`:start2`/`:end2` bound the substrings actually compared. A nil `:end1`/`:end2` means the length. A bound that is negative, not an integer (a nil `:start1`/`:start2` included) or past the string's length, or a start past its end, signals the `type-error` [`subseq`](subseq.md) signals for the same range. The arguments, keyword values included, are evaluated once in the order the call spells them, and the first of a repeated keyword is the one used.

```lisp
(list (string-equal "ABC" "abc") (string-equal "TOGETHER" "frog" :start1 1 :end1 3 :start2 2)) ; => (T T)
```
