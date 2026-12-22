# char-upcase char-downcase

`(char-upcase character)` -- `(char-downcase character)`

Return the upper- or lower-case form of a single character; a character that has no case (such as a digit or punctuation) is returned unchanged. `char-upcase` maps lowercase letters to uppercase and `char-downcase` does the reverse. Case folding is Unicode's on every backend. A non-character signals a `type-error` naming the operator.

```lisp
(char-upcase #\a) ; => #\A
```
