# n79 artefacts

Programs written here; run 2026-12-05 under JDK 25.0.5.1 (`java X.java`, output in `X.out`)
and wasmtime 51.0.0. Nothing of a JDK's source or documentation text is in them
(`.kb/java-frontend-provenance.md`). The machine's name and addresses are left out of every
output (`<machine>`, `<address>`). k15's `addresses/` (`Sixteen`, `Hashes`) is the first half
of the evidence.

## jdk/: what a JDK answers

| Behaviour | Evidence |
|---|---|
| a text in brackets is sixteen octets or `<text>: invalid IPv6 address literal`; the message of a bracketed mapped address with a scope names the text inside | `Literals.out`, `Rest.out` |
| a text whose first character is a hexadecimal digit or `:` is tried as numbers (`f:1` invalid, `g:1` and ` ::1` names) | `Gate.out`, `Literals.out` |
| four octets: one to four decimal numbers, fifteen characters at most (16 refused) | `Digits.out` |
| a text `inet_aton` reads and the above does not is refused with the text alone; one it does not read is asked of the resolver | `Posix.out`, `Gate.out` |
| `ofPosixLiteral`'s forms: a part octal after `0`, hexadecimal after `0x`, any length; `08` refused | `Posix.out` |
| sixteen octets: RFC 4291's forms, any leading zeros up to 0xffff a group, a dotted tail of four octets of fifteen characters at most | `Literals.out`, `Digits.out`, `Rest.out` |
| a scope: digits that fit an int (`%01` is 1), else `no such interface X`; `%` alone invalid; a mapped address with a scope `X: invalid IPv4-mapped address` | `Literals.out` |
| the predicates' ranges, both families; `isIPv4CompatibleAddress` | `Literals.out` |
| `Inet6Address.getByAddress` with a scope (-1 none, 0 shown), the `ofLiteral` family's answers and refusals, `getByAddress` of a name in brackets | `Literals.out`, `Rest.out` |
| a name's addresses, four octets first, each family in the resolver's order; `localhost` the loopback address where the resolver does not know it | `Lookup.hosts.out` (`hosts.txt`) |
| a name not found: `getByName` says `name: why`, `getAllByName` the name alone; asked again within the cache, `getByName` too | `Lookup.system.out`, `Twice.out` |
| `getHostName` of an address of numbers looks its name up and keeps it, its numbers where none; `getCanonicalHostName` looks up whatever name it was given | `Lookup.hosts.out`, `Lookup.system.out` |
| `getLocalHost`: the host's name and an address; where the name has no address an `UnknownHostException` starting with an object's identity | `Lookup.system.out`, `Lookup.renamed.out` (`unshare -Ur -u`, the host renamed) |
| a socket and a server socket on `::1`, their texts; a wildcard listener takes both families | `SixSockets.out` |

## targets/: what the targets answer

| Measured | Evidence |
|---|---|
| `tcp-*` on `::1`: the interpreter and the JVM bind, connect and write `0:0:0:0:0:0:0:1`; a component neither binds nor connects before, both after; `--native` binds and connects, its text `::1` before the change (this session's run of HEAD's runner), the JDK's after; a wildcard listener takes no client of sixteen octets on a component or `--native` | `six.lisp`, `six.*.out` |
| musl's words for EAI_NONAME and EAI_AGAIN through the runner | `words.lisp`, `words.native.out` |
| wasmtime's `resolve-addresses`: every text refused without `-S allow-ip-name-lookup=y`; literals parsed, a scope refused, a mapped address kept sixteen octets | `lookup.lisp`, `lookup.component.out` |
| `wasmtime serve` does not instantiate a handler importing `wasi:sockets/ip-name-lookup` without `-S cli=y` | `served-lookup.lisp`, `served-lookup.no-cli.err` |

## sizes/: what the change costs

`sizes.out`: each program compiled by a jar of the tree before (`base`) and of the change
(`new`), both carrying the same runner. `.kb/java-frontend.md`, "java.net's names and
addresses of sixteen octets", holds the numbers.
