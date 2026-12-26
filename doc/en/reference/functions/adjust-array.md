# adjust-array

`(adjust-array array new-dimensions &key initial-element initial-contents fill-pointer displaced-to displaced-index-offset)`

Resizes `array` to `new-dimensions` (an integer for a vector, or a list of the same rank as `array`; another rank signals an error), preserving the elements at the subscripts valid in both shapes -- resizing a matrix keeps `(i, j)` at `(i, j)`, not at the same flat position. New cells are set to `:initial-element`, defaulting to the array's element type's own zero -- the same fill [`make-array`](make-array.md) gives an unsupplied element: `#\Space` for a character array, `0` or `0.0` for a declared integer width or float type, `nil` for element type `t`. An array created [`:adjustable`](make-array.md) is adjusted in place and returned itself (`eq` to the argument), so every reference sees the new shape; otherwise a fresh array is returned -- use the return value either way. Without an explicit `:fill-pointer` the array's own [fill pointer](fill-pointer.md) carries over (an error if it no longer fits); `t` sets it to the new size, an integer to that position. The [element type](array-element-type.md) is never changed: the fresh array a non-adjustable adjustment returns remembers what the original was asked to hold, so an adjusted character vector is still a string. An `:adjustable` [displaced](make-array.md) argument is adjusted after it un-displaces: its current view contents become its own storage, so [`array-displacement`](array-displacement.md) answers `nil` and `0` on it afterwards. A non-adjustable displaced argument is left as it was, still a view of its target; the fresh result is not displaced. With `:displaced-to` (and `:displaced-index-offset`) the result is instead the view of that target [`make-array`](make-array.md) builds, and an `:adjustable` array becomes that view in place. Adjusting a packed integer vector is not supported and signals an error. The new dimensions are checked as [`make-array`](make-array.md) checks its own, and one it refuses is reported under `MAKE-ARRAY`. An `:initial-element` that is no character when the adjusted array is a string signals a `type-error` naming `ADJUST-ARRAY` (datum the value, expected type `character`) before anything is stored.

```lisp
(defparameter *v* (make-array 3 :adjustable t :initial-element 1))
(eq (adjust-array *v* 5 :initial-element 9) *v*) ; => T
*v* ; => #(1 1 1 9 9)
(adjust-array (make-array '(2 2) :initial-element 5) '(2 3) :initial-element 0) ; => #2A((5 5 0) (5 5 0))
(defparameter *base* (make-array 6 :initial-contents '(10 20 30 40 50 60)))
(defparameter *view* (make-array 4 :displaced-to *base* :displaced-index-offset 1 :adjustable t))
(eq (adjust-array *view* 3) *view*) ; => T
*view* ; => #(20 30 40)
(array-displacement *view*) ; => NIL
```
