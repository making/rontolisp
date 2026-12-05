# usocket's get-host-by-name over the host's resolver: evidence

Oracle: upstream usocket 0.8.9 (Quicklisp) on SBCL 2.2.9, glibc's resolver,
probed as a black box (`sbcl/probe*.lisp`, outputs beside them). Nothing of
usocket's source was read.

- `sbcl/probe.out`, `probe2b.out`: `get-host-by-name` answers the first address,
  four octets first (`one.one.one.one` -> `#(1 1 1 1)`, `ip6-localhost` -> sixteen
  octets), an `(unsigned-byte 8)` vector; a name of none, `nil` and `[::1]` signal
  `ns-host-not-found-error` (`host-or-ip` the name; class precedence
  `ns-host-not-found-error ns-error ns-condition error`); a non-string a
  `type-error`; `""` an unmapped `sb-bsd-sockets:name-service-error`.
  `host-to-hostname` of sixteen octets: upper-case hexadecimal, the FIRST run of
  zero groups (one or more) written `::` (`#(0 1 0 0 0 0 0 3 0 0 0 0 0 0 0 8)` ->
  `"1::3:0:0:0:8"`, not RFC 5952's `1:0:0:3::8`).
- `sbcl/probe3.out`, `probe4.out`: the literal forms -- inet_addr's 1 to 4 parts in
  decimal, octal and hexadecimal; RFC 4291's forms with a strict dotted-quad tail
  (no leading zero); a numeric scope up to 4294967295 dropped, a scope by
  interface name looked up (`%lo` found, `%nosuchif` not).
- `differential/`: `texts.lisp` (100 texts, 300 sixteen-octet vectors) run by
  `run.lisp` on SBCL (`sbcl.out`) and on rontolisp's interpreter (`interp.out`);
  the JVM, a component with and without lookup permission and a `--native`
  executable printed `interp.out` byte for byte. The differences from SBCL:
  `""` (not found, not an unmapped error), `fe80::1%lo` (no interface is looked
  up), and SBCL's line wrap of one long vector.

Before the numeric-label rule, the resolvers disagreed on texts no name can be:
a JDK read `08.1.1.1`, `1.2.3.08` and `09` as addresses, wasmtime's resolver
`0x` as 0.0.0.0 and `1.0x` as 1.0.0.0.

Sizes (bytes, 2026-12-05, the tree before -> after; `--native` over the same
runner pair):

| program | Preview 1 | component | `.class` + travelling | `--native` |
|---|---|---|---|---|
| `(print (+ 1 2))` | 338 = | 1,492 = | 6,256 = | 2,133,112 = |
| usocket echo calling `host-to-hostname` | 147,900 -> 147,777 | 231,254 -> 233,206 | 156,272 -> 158,286 | 4,467,736 -> 4,480,288 |
| `(print (get-host-by-name "127.0.0.1"))` | 142,705 -> 162,583 | 170,605 -> 188,786 | 145,247 -> 166,072 | 4,340,568 -> 4,453,136 |
| `examples/net/hello-clack.lisp` | 2,162,033 -> 2,184,290 | 2,422,976 -> 2,448,328 | 2,751,402 -> 2,781,563 | 20,512,800 -> 20,703,416 |
| `examples/net/dexador-client.lisp` | 6,993,321 -> 6,992,240 | 7,287,783 -> 7,286,640 | 9,788,940 -> 9,785,686 | 55,820,392 -> 55,795,592 |

A program naming no usocket member is byte-identical. A usocket program naming
no name-service member loses `ns-error`'s class (it moved to
`usocket-names.lisp`): -56 B for a bare reference, -1.1 KB of a dexador
component. `(print 'usocket:ns-error)` alone is 149,640 B of Preview 1 against
5,466 for `(print 'usocket:socket-error)` (`.todo/n87`).
