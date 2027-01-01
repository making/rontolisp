# file-error-pathname

`(file-error-pathname condition)`

`file-error` コンディションが保持するパス名です。失敗した操作に渡された指定子がそのまま入ります。ただし、プログラムが [`*default-pathname-defaults*`](merge-pathnames.md) を束縛しているときは、それとマージしたパスが入ります（[`load`](load.md) と [`ensure-directories-exist`](ensure-directories-exist.md) では、そのときも渡された指定子です）。[`open`](open.md)、[`delete-file`](delete-file.md)、[`rename-file`](rename-file.md)、[`truename`](truename.md) は 4 つすべてのバックエンドで `file-error` を通知します。

```lisp
(handler-case (delete-file "fep-missing/notes.txt")
  (file-error (e) (namestring (file-error-pathname e)))) ; => "fep-missing/notes.txt"
```
