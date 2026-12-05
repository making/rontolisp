# n87. A printing program naming usocket's name service carries 144 KB

Difficulty: Medium

Measured 2026-12-05 on Preview 1 (`--optimize` default), the tree after n86:

| program | bytes |
|---|---|
| `(print 'usocket:socket-error)` | 5,466 |
| `(print 'usocket:ns-error)` (splices `usocket-names.lisp`) | 149,640 |
| `(define-condition usocket:ns-condition (condition) ((h :initarg :h :initform nil :reader my-h)))` | 2,982 |
| the same plus `(print 'usocket:socket-error)` | 149,631 |
| `(define-condition usocket::zz (condition) ((h :initarg :h :reader my-h))) (print 'usocket:socket-error)` | 5,518 |
| `(defun usocket:host-or-ip (x) x) (print (usocket:host-or-ip 1))` beside `(print 'usocket:socket-error)` | 149,509 |
| `(define-condition usocket:ns-error (condition) ((h :initarg :h :reader my-h))) (print (make-condition 'usocket:ns-error :h 1))`, the tree before | 141,716 |

A class or function named by an EXPORTED `usocket:` symbol (the registry's
`USOCKET_FUNCTIONS`/`USOCKET_VARIABLES`), kept in a program that prints, costs about 144 KB;
an internal `usocket::` name of the same shape does not. The last row suggests instance
printing, but nothing here prints an instance. Find what the exported name keeps (the wasm
tree shaker's roots, a registry-driven table, the printer's dispatch), and make a program
pay only for what it prints. clack and dexador pay it already, so the win is for small
usocket programs; measure them before and after.
