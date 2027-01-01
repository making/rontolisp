# rontolisp:tls-upgrade

`(rontolisp:tls-upgrade stream host)`
`(rontolisp:tls-upgrade stream host :insecure value)`

Wraps an **already-connected** TCP stream handle in **TLS** as a client:
performs the handshake over the existing connection and returns a **new**
stream handle carrying the encrypted stream. Where
[`rontolisp:tls-connect`](rontolisp-tls-connect.md) opens a fresh connection,
`tls-upgrade` takes the handle an earlier
[`rontolisp:tcp-connect`](rontolisp-tcp-connect.md) (or `usocket:socket-connect`)
answered — the shape an HTTP client library needs, since it connects first
(possibly issuing a proxy `CONNECT`) and only then starts TLS. The returned
handle works with the standard stream functions ([`read-line`](read-line.md),
[`write-line`](write-line.md), [`read-byte`](read-byte.md),
[`write-byte`](write-byte.md), [`close`](close.md)); closing it also closes the
underlying connection.

The server certificate is validated against the JDK default trust store and
`host` is verified against it (HTTPS-style endpoint identification; `host` is
also sent as the SNI server name). To trust a self-signed certificate, point
the standard `javax.net.ssl.trustStore` / `javax.net.ssl.trustStorePassword`
system properties at your own trust store; they are re-read on every call.
Passing `:insecure` with a non-`nil` `value` disables both checks — development
only, exactly like `tls-connect`'s option.

This is the primitive behind the bundled
[`cl+ssl` shim system](../../guides/asdf-systems.md#built-in-shim-systems):
`cl+ssl:make-ssl-client-stream` — the call every CL HTTP client (dexador,
drakma, ...) makes for an `https://` URL — upgrades the stream it is handed
through `tls-upgrade`.

The example speaks HTTPS by hand over an upgraded plain connection (for real
HTTPS requests prefer [`rontolisp:fetch`](rontolisp-fetch.md)):

```console
(let* ((sock (rontolisp:tcp-connect "example.com" 443))
       (tls (rontolisp:tls-upgrade sock "example.com"))
       (cr (princ-to-string (code-char 13))))
  (write-line (concatenate 'string "HEAD / HTTP/1.1" cr) tls)
  (write-line (concatenate 'string "Host: example.com" cr) tls)
  (write-line (concatenate 'string "Connection: close" cr) tls)
  (write-line cr tls)
  (print (read-line tls))   ; "HTTP/1.1 200 OK"
  (close tls))
```

## Backend support

- **Interpreter** and **JVM**: use the JDK TLS stack
  (`SSLSocketFactory.createSocket(socket, host, port, true)`); a failed
  handshake (untrusted certificate, hostname mismatch, a peer that does not
  speak TLS) signals an error. A `host` that is no string signals the
  operator's `type-error`. The handshake waits as long as the socket's read
  deadline ([`rontolisp:tcp-set-timeout`](rontolisp-tcp-set-timeout.md))
  allows — with none set, a peer that never answers blocks the call — and
  the deadline keeps governing the upgraded connection.
- **WASM `--component`** (WASI 0.3): supported, over wasmtime's
  `wasi:tls@0.3.0-draft` interface — add `-S tls=y` to the usual socket run
  flags. On this backend the upgrade is the *natural* primitive (the host's
  `connector` transforms wrap the socket's own streams), with three
  divergences: the answer is the **same** handle it was given (upgraded in
  place, not a new handle); the handle must not have been **written to** yet
  (the transform has to be interposed before the socket's send side is
  committed — a handle with prior writes answers `nil`); and a failed
  handshake returns `nil` instead of signaling (the WASM error convention). The
  handshake waits as long as the socket's read deadline allows, as on the
  interpreter and the JVM; past it the upgrade answers `nil`. Certificates are
  verified against the trust anchors compiled into the host (wasmtime bundles
  the Mozilla root store; the trust-store system properties and `:insecure`
  have no effect there — a non-`nil` `:insecure` value **signals** rather
  than silently verifying). The interface is an explicitly experimental
  draft, so a wasmtime update may need a matching rontolisp update.
  Writes on the upgraded handle are **buffered** as on any socket of this
  backend ([`tcp-connect`](rontolisp-tcp-connect.md#backend-support)), and
  each 8 KiB piece goes out after a 1 ms wait. (wasmtime 51 holds back the
  end of an unbuffered stream of small writes, and of a write past 16 KiB,
  until the next write.)
- **WASM `--no-wasi --host-sockets`**: supported over the host's sockets, a
  Cloudflare Worker's `connect()` and its `startTls()`
  ([Sockets from the host](../../guides/wasm-gc-module.md#sockets-from-the-host---host-sockets)).
  Failures signal, with the interpreter's texts and the platform's words. The
  host verifies the certificate with its own trust anchors, so a non-`nil`
  `:insecure` value signals.
  The answer is the **same** handle it was given, upgraded in place; what came
  in the clear and was not read is dropped.
- **WASM Preview 1**, a [native executable](../../compiling/native.md#tcp-sockets)
  included: not supported — the call **signals an error when it runs** (no TLS
  host API exists for Preview 1), so a program that never reaches it still
  compiles.
- **Browser playground**: not supported — the browser sandbox provides no raw
  TCP sockets, so `tls-upgrade` signals an error.

## Limitations

- `stream` must be a **connected socket handle** (from `tcp-connect` or
  `tcp-accept`); a listener or file-stream handle signals an error. The
  original handle still names the raw connection underneath — after the
  upgrade, read and write through the new handle only.
- Client certificates are not supported (there is no way to present a client
  identity); the `cl+ssl` shim signals on its `:key`/`:certificate`/`:password`
  options for this reason rather than silently connecting unauthenticated.
- `:insecure` is an all-or-nothing opt-out, like `tls-connect`'s.
