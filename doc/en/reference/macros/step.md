# step

`(step form)`

Evaluates `form` and returns its values. There is no stepper: nothing is printed and nothing stops between the parts of `form`.

```lisp
(multiple-value-list (step (floor 7 2))) ; => (3 1)
```
