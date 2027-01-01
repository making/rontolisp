# usocket:host-to-hostname usocket:vector-quad-to-dotted-quad usocket:get-host-by-name

`(usocket:host-to-hostname host)` -- `(usocket:vector-quad-to-dotted-quad quad)`
-- `(usocket:get-host-by-name name)`

usocket's functions over host designators, answering as upstream usocket does on
SBCL.
`host-to-hostname` renders any designator upstream accepts as a string: `nil` is
the wildcard host `"0.0.0.0"`, a string passes through, a vector quad (or list of
four octets) and a host-byte-order 32-bit integer become the dotted quad, and
sixteen octets become upstream's text of them (upper-case hexadecimal, the first
run of zero groups written `::`). `vector-quad-to-dotted-quad` is its answer for
four octets.

```lisp
(list (usocket:host-to-hostname nil)
      (usocket:host-to-hostname "example.com")
      (usocket:host-to-hostname #(192 168 0 1))
      (usocket:host-to-hostname 2130706433)
      (usocket:host-to-hostname #(32 1 13 184 0 0 0 0 0 0 0 0 0 0 0 1))) ; => ("0.0.0.0" "example.com" "192.168.0.1" "127.0.0.1" "2001:DB8::1")
```

`get-host-by-name` answers NAME's first address as an `(unsigned-byte 8)` vector,
four octets before sixteen. An address in numbers (the forms C's `inet_addr`
reads, and RFC 4291's, a numeric `%` scope dropped) and `localhost`, in any case,
are read by the shim and never asked of the resolver; any other name is asked of
the target's resolver: the JDK on the interpreter and the JVM, the runner under
`--native`, `wasi:sockets/ip-name-lookup` on a WASM component (which needs
`-S allow-ip-name-lookup=y`). A name of no address signals
`usocket:ns-host-not-found-error` (an `ns-error`, whose `usocket:host-or-ip`
answers the name), and so does a text with a colon or a last label that is a
number but no address, without asking. A string is required; `nil` signals
`ns-host-not-found-error`, anything else a `type-error`.

```lisp
(list (usocket:get-host-by-name "127.0.0.1")
      (usocket:get-host-by-name "LocalHost")
      (usocket:get-host-by-name "::1")) ; => (#(127 0 0 1) #(127 0 0 1) #(0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 1))
(usocket:host-to-hostname (usocket:get-host-by-name "127.0.0.1")) ; => "127.0.0.1"
(handler-case (usocket:get-host-by-name "no-such-host.invalid")
  (usocket:ns-host-not-found-error (c) (usocket:host-or-ip c))) ; => "no-such-host.invalid"
```

Not reproduced: a scope by an interface's name (`fe80::1%eth0` is not found: no
interface is looked up), `get-hosts-by-name`, and upstream's other `ns-` errors
(`ns-try-again-error` &c): every failure is `ns-host-not-found-error`, its report
carrying the resolver's words.

## Backend support

`host-to-hostname` and `vector-quad-to-dotted-quad` are pure Lisp and answer
identically on every backend, Preview 1 included. `get-host-by-name` answers identically on the interpreter,
the JVM, a WASM component and a native executable; a WASM component without
lookup permission still reads an address in numbers and `localhost`, and a
name there is not found. A plain Preview 1 module has no resolver: an address
in numbers and `localhost` answer, and asking a name is a call-time error.
