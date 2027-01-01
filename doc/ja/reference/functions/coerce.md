# coerce

`(coerce object result-type)`

`object` を指定されたシーケンス型、浮動小数点数型、複素数型、文字型、または関数型に変換します。すでに `result-type` の型であるオブジェクトはそのまま返されます。そうではなく、ここに挙げるどの変換も当てはまらない場合は、オブジェクトと型を持つ `type-error` を通知します。したがって `(coerce 5 'integer)` は `5`、`(coerce "x" 'integer)` はエラーです。`result-type` には `'list`、`'vector`、`'string` (およびそれらの `simple-`/`base-` 表記)、`'cons` (リスト) と `'null` (空でなければならないリスト)、`'(vector t)` や `'(string 8)` のような複合指定、浮動小数点数型 (`'float`、`'single-float`、`'double-float`、`'short-float`、`'long-float` — すべて単一の double 表現。`'single-float` と `'short-float` はそれに最も近い binary32 を答えるので、`(coerce 1/3 'single-float)` は `0.3333333432674408` です。[データ型](../data-types.md) を参照)、`'complex` (複素数はそのまま答え、実数は自身の [`complex`](complex.md) を答えます。完全なものは降格するので `(coerce 5 'complex)` は `5`、`(coerce 5.0 'complex)` は `#C(5.0 0.0)` です)、`'(complex part-type)` (両部分を先に強制するので `(coerce 5 '(complex single-float))` は `#C(5.0 0.0)` です)、`'character` (文字指定子に対して [`character`](character.md) が答えるもの)、`'function` (関数はそのまま返され、シンボルは [`symbol-function`](symbol-function.md) を通じて解決され、lambda 式はクロージャになります — リテラルはそのまま、実行時に組み立てたものは [`compile`](compile.md) `nil` が答えるものになります)、あるいは `t` (恒等変換) を指定できます。`(and ...)` 型は、その中の最初のシーケンス型へ変換してから型全体で検査します。[`deftype`](../macros/deftype.md) の名前と、引数を取る `deftype` の `(name args...)` は、ベクタ型の要素型に書いた場合も含めて、まずその展開先へ解決されます。`(find-class 'list)` のようなクラスオブジェクトは、その名前と同じ意味です。`'(string 8)` のように長さを書いた型では、結果の長さが異なると `type-error` を通知します。計算された結果型も受理され、実行時にまさにそれらのファミリの中でディスパッチします。したがって `type` を変数に持つ `(coerce seq type)` はリテラル形式と同じ振る舞いになります。計算された複合ベクタ型は、以下の段落で説明する特殊化ベクタを構築します。コンパイルされたプログラムでは、プログラムのどこかに `unsigned-byte`、浮動小数点数型、`character` のいずれかが綴られていることが条件で、どれも綴られていないプログラムでは一般ベクタになります。`'string` を結果とするには文字のシーケンスが必要です。すでにその型かどうかは [`typep`](../macros/typep.md) に従います。フィルポインタ付きや adjustable の文字ベクタは `simple-string` ではないので、simple な文字列に作り直されます。文字列とビットベクタは `vector` なので `(coerce "ab" 'vector)` はその文字列ですが、`simple-vector` や `(vector t)` ではないので、これらの型では要素を並べた一般ベクタになります。`#'coerce` も同じ計算された型のディスパッチを持つ関数値です。

コンパイルされたプログラム(JVM / WASM 出力)では、実行時に組み立てた lambda 式を変換できるのは、プログラムが `compile` を持つ場合だけです。`compile` を呼んでいるか、変換する式自体が `(lambda ...)` リストを組み立てている(バッククォートのテンプレート、`(list 'lambda ...)`)場合がそれにあたります。それ以外では、関数でもシンボルでもない他の値と同様にエラーをシグナルします。

ベクタの `result-type` が `(unsigned-byte 8)`、`(unsigned-byte 16)`、`(unsigned-byte 32)` の要素型を綴っている場合 — `'(vector (unsigned-byte 8))`、`'(simple-array (unsigned-byte 32) (*))` — [`make-array`](make-array.md) や [`concatenate`](concatenate.md) と同じ特殊化ベクタを構築します。`array-element-type` はその要素型を返し、対応する `simple-array` 指定子に対する `typep` は真になります。要素は要素幅にマスクされて格納されます。`bit` は `'bit-vector` と同じくビットベクタに、それ以外の要素型は要素型 `t` の一般ベクタになります。ルックアップテーブルは通常この綴りで書かれますが、要素がすべてリテラルのテーブルはコンパイル系のバックエンドではコンパイル時に構築されます。

ベクタの `result-type` がパックされた浮動小数点要素型を綴っている場合 — `'(vector single-float)`、`'(simple-array double-float (*))`、`'(array bfloat16)` — その幅のパック浮動小数点配列を構築します。これは [`make-array`](make-array.md) が作るものと同じ表現で、`array-element-type` はその要素型を返します。要素は配列自身の幅で格納されるため、整数の要素は浮動小数点数になり、より広い幅のものは丸められます。実数でない要素はエラーです。`bfloat16` の配列はインタプリタと JVM バックエンドにのみ存在します。

ベクタの `result-type` が `character` を綴っている場合 — `'(vector character)` — 代わりに文字列を構築します。これは `make-array` の `:element-type 'character` が作るものと同じ表現で、`array-element-type` は `character` を返し、`stringp` は真になり、印字形式も普通の文字列です。

```lisp
(coerce '(1 2 3) 'vector) ; => #(1 2 3)
(coerce (vector 1 2 3) 'list) ; => (1 2 3)
(coerce "ab" 'list) ; => (#\a #\b)
(coerce '(#\a #\b) 'string) ; => "ab"
(coerce '(1 0) 'bit-vector) ; => #*10
```

```lisp
(list (coerce "ab" 'vector) (coerce "ab" 'simple-vector)) ; => ("ab" #(#\a #\b))
```

```lisp
(handler-case (coerce "x" 'integer)
  (type-error (e) (type-error-expected-type e))) ; => INTEGER
```

```lisp
(coerce '(1 2 260) '(vector (unsigned-byte 8))) ; => #(1 2 4)
(array-element-type (coerce '(1) '(simple-array (unsigned-byte 32) (*)))) ; => (UNSIGNED-BYTE 32)
```

```lisp
(coerce '(1 2) '(vector single-float)) ; => #f(1.0 2.0)
(array-element-type (coerce '(1.0) '(simple-array double-float (*)))) ; => DOUBLE-FLOAT
```

```lisp
(coerce '(#\a #\b) '(vector character)) ; => "ab"
(array-element-type (coerce '(#\a #\b) '(vector character))) ; => CHARACTER
```

```lisp
(coerce 1/4 'double-float) ; => 0.25
```

```lisp
(coerce 5 'complex) ; => 5
```

```lisp
(coerce 5.0 'complex) ; => #C(5.0 0.0)
```

```lisp
(coerce 5 '(complex single-float)) ; => #C(5.0 0.0)
```

```lisp
(funcall (coerce 'car 'function) '(1 2 3)) ; => 1
```

```lisp
(defun run-code (code) (funcall (coerce `(lambda () ,@code) 'function)))
(run-code '((+ 1 2))) ; => 3
```

```lisp
(defun convert (seq type) (coerce seq type))
(convert (vector 1 2) 'list) ; => (1 2)
```
