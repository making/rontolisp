# fetch's `:headers`, `:method` and url of another kind are answered differently on each transport

Difficulty: Medium

`:body` is checked at the call in one text on every transport (`.kb/fetch-http.md`, "The request body").
The other arguments are not. Measured 2026-12-24, "call" and "await" where it signals:

| argument | interpreter | JVM | component | `--native` |
| --- | --- | --- | --- | --- |
| `:headers (("x-a" "1"))`, `(("x-a" . 1))` | call, names `:headers` | call, `the value is not of the expected type` | **trap**, `cast failure` | await, `a header is not a pair of strings` |
| `:headers (("x-a"))` | call | call, a `NullPointerException`'s text | **trap** | await |
| `:headers ((:x-a . "1"))` | call | **sent as `X-`** | **sent as `x-`** | sent as `X-A` |
| `:headers ("x-a")` | call | call | sent without it | call, `CAR: ...` |
| `:headers 42`, `"x"` | **sent without them** | call | await, `CAR: ...` | call, `CAR: ...` |
| `:method :post`, `'post` | call | call | call | **sent as POST** |
| `:method 42` | call, names `:method` | call, `the value is not of the expected type` | call, names `:method` | call, `STRING-UPCASE: ...` |
| url `42`, `nil` | call | call | await | await |
| options `42`, `(:method)` | sent | call, a cast's or a `NullPointerException`'s text | sent | sent |

A proper list for a field, `("x-a" "1")`, is the mistake a program makes, and in a component it is a trap
no handler catches. The refusals differ in words too: `FETCH: unsupported method: bogus (supported: ...)`,
`fetch: unsupported method`, `fetch: unsupported method: bogus`, `... BOGUS`; `FETCH: :connect-timeout`
against `fetch: :connect-timeout`.

Plan:

1. `:headers` and `:method`, then the url, as cases of `fetch-spec.yaml` beside
   `an-unsupported-method-or-body-signals-at-the-call`.
2. One text for each argument, signalled at the call, by the interpreter's rule: strings only.
   `Environment.parseHeaderAlist` and `fetchMethod`; `_fetch` and `RontoFetch`; `http.lisp`;
   `HostFetchLibrary`.
3. What fetches, raw and `gzip -9`, before and after: a component and a Worker carry their checks, and
   each already walks the `:headers`.

Exit: the table reads alike across a row, or `.kb/fetch-http.md` says which cell differs and why.
