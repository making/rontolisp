# Every getf is a search loop of its own on wasm

Difficulty: Medium

`LispMacroExpander.expandGetf` writes the scan of the property list at each site (`WasmExprCompiler`,
the `GETF` case), and a loop is what the outliner cannot take, so the size levels keep one a site. The
keyword parsing of a `&key` lambda list is such a site a parameter. The same loop but for its locals, in
the finished modules of 2026-12-24: 366 times in 78 functions of hello-clack's Worker, 556 in 139 of
hello-ningle's, 10 of httpbin's, 9 of `examples/java/http/Server.java`'s.

Prototype, measured 2026-12-24 on one tree without and with it, raw / `gzip -9`: at the size levels one
injected defun, `(do () ((atom plist) default) (if (eql key (car plist)) (return (cadr plist)) (setq plist
(cddr plist))))` over its parameters, called at every site; about 50 lines beside the shared `copy-list`
(`.kb/copy-list-runtime.md`: `copyListRuntimeWrapper`, `expandCopyList`).

| Worker | now | prototype |
| --- | ---: | ---: |
| hello-ningle | 1,203,739 / 479,119 | 1,171,424 / 478,143 |
| hello-clack | 612,146 / 258,061 | 591,255 / 257,153 |
| httpbin | 123,363 / 54,961 | 122,991 / 54,888 |
| `examples/java/http/Server.java` | 160,966 / 77,104 | 160,709 / 77,067 |
| zlib, `--optimize=size` | 63,928 / 28,655 | 63,865 / 28,670 |

Only the sizes were measured: no test was run on it, and nothing of what follows was checked.

Plan:

1. A failing size pin first: a site's marginal bytes at `--optimize=size`
   (`WasmLispCompilerTest#aSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedConversions` has the
   helper).
2. The site's behavior is the pin of the call's: the order the list, the indicator and the default are
   evaluated in, the default evaluated though the key is there, a list of odd length, a dotted one, a
   value that is no list and what its report names; the four backends, and `--optimize=size` against the
   default level.
3. The default level keeps its loop unless a measurement says otherwise (a call a parameter there).
   Measure what a call with many keywords costs at the size level.
4. The new name in `ImplementationNames` (`ClRedefinitionWarningsTest`). The JVM is as it is.
5. Sizes again: `WasmCallSites` came in behind these numbers. A Spring Worker too.

Exit: no module of the size report larger raw, the four backends alike, the numbers in `.kb/`.
