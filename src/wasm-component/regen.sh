#!/usr/bin/env bash
# Regenerate the runtime WASI 0.3 (Preview 3) component blobs that WasmComponentBuilder
# loads, from the sources in this directory, fully offline. Requires wasm-tools and python3
# on PATH.
#
#   <resources>/.../component/mem.wasm          <- mem.wat
#   <resources>/.../component/adapter.wasm      <- adapter.wat
#   <resources>/.../component/import-block.bin  <- uni.wit (world uni) + deps/ + core.wat
#   <test resources>/am/ik/wasm/import-block-no-stat.bin  <- the same, four imports fewer
#
# After editing the sources, run this, then re-derive the wiring constants in
# WasmComponentBuilder.build from `wasm-tools dump` of a generated component (the component
# instance/type indices and per-function canonical options) and re-run the tests. Appending
# an interface LAST in uni.wit keeps existing indices stable.
#
# A served component takes mem.wasm too, raised to the sixteen pages its preview1 bridge
# imports (WasmComponentBuilder.memModuleFor). Both rontolisp:fetch AND rontolisp:http-handler are Lisp libraries now
# (fetch.lisp / serve.lisp) over wit-imported wasi:http (eval/FetchLibrary, eval/ServeLibrary);
# the standalone http-client adapter, the serve adapter and the extended serve+fetch bridge
# are all gone. Every dep under deps/ is WASI 0.3 (the 0.2-era version-suffixed directories
# are deleted; the --no-gc print micro-adapter, the last 0.2 consumer, is on 0.3 too). After
# regenerating an import block, re-derive the fixed instance / type constants in
# WasmServeComponentBuilder (NARROW / WIDE) from `wasm-tools dump`.
set -euo pipefail
cd "$(dirname "$0")"
OUT=../main/resources/am/ik/rontolisp/codegen/wasm/component

# slice_import_block <component.wasm> <out.bin>
# import block = the component's type/import/alias sections: everything from just after the
# 8-byte preamble up to the first core-module section (component section id 1).
slice_import_block() {
  python3 - "$1" "$2" <<'PY'
import sys
data = open(sys.argv[1], "rb").read()
pos = 8
def leb(b, p):
    r = s = 0
    while True:
        x = b[p]; p += 1; r |= (x & 0x7f) << s
        if not (x & 0x80): return r, p
        s += 7
start = pos
while pos < len(data):
    sec_id = data[pos]
    size, after = leb(data, pos + 1)
    if sec_id == 1:
        break
    pos = after + size
open(sys.argv[2], "wb").write(data[start:pos])
print(f"{sys.argv[2]} = {sys.argv[1]}[{start}:{pos}] = {pos-start} bytes")
PY
}

echo "== core modules =="
wasm-tools parse mem.wat          -o "$OUT/mem.wasm"
wasm-tools parse shim-nogc-print.wat   -o "$OUT/shim-nogc-print.wasm"
wasm-tools parse bridge-nogc-print.wat -o "$OUT/bridge-nogc-print.wasm"
wasm-tools parse fixup-nogc-print.wat  -o "$OUT/fixup-nogc-print.wasm"
wasm-tools validate "$OUT/shim-nogc-print.wasm"
wasm-tools validate "$OUT/bridge-nogc-print.wasm"
wasm-tools validate "$OUT/fixup-nogc-print.wasm"
wasm-tools parse adapter.wat      -o "$OUT/adapter.wasm"
# The preview1 bridge is shared by plain serve AND serve+fetch: fetch is the fetch.lisp
# library over wit-imported wasi:http/outgoing-handler now, so the core imports no `http`
# function and needs no extended bridge or serve adapter.
wasm-tools parse adapter-http-server-p1.wat -o "$OUT/adapter-http-server-p1.wasm"
wasm-tools validate "$OUT/mem.wasm"
wasm-tools validate "$OUT/adapter.wasm"
wasm-tools validate "$OUT/adapter-http-server-p1.wasm"

echo "== unified import block (base) =="
wasm-tools parse core.wat -o core.wasm
wasm-tools component embed . core.wasm -o embedded.wasm --world uni
wasm-tools component new embedded.wasm -o uni.wasm
wasm-tools validate -f component-model -f cm-async uni.wasm
slice_import_block uni.wasm "$OUT/import-block.bin"

echo "== the pruner's oracle: the base block of a core that reads no file's stat =="
# What wasm-tools itself declares for core.wat without the four functions over
# descriptor-stat and new-timestamp: am.ik.wasm.ComponentImportBlock pruning
# import-block.bin to the members left must land on these bytes (ComponentImportBlockTest).
grep -v -e 'descriptor\.stat"' -e 'descriptor\.stat-at"' -e 'descriptor\.set-times-at"' \
  -e 'descriptor\.set-times"' core.wat > core-no-stat.wat
[ "$(grep -c '(import ' core.wat)" -eq "$(( $(grep -c '(import ' core-no-stat.wat) + 4 ))" ]
wasm-tools parse core-no-stat.wat -o core-no-stat.wasm
wasm-tools component embed . core-no-stat.wasm -o embedded-no-stat.wasm --world uni
wasm-tools component new embedded-no-stat.wasm -o uni-no-stat.wasm
wasm-tools validate -f component-model -f cm-async uni-no-stat.wasm
slice_import_block uni-no-stat.wasm ../test/resources/am/ik/wasm/import-block-no-stat.bin

echo "== unified import block (serve variant: rontolisp:http-handler) =="
wasm-tools parse core-http-server.wat -o core-http-server.wasm
wasm-tools component embed . core-http-server.wasm -o embedded-http-server.wasm --world uni-http-server
wasm-tools component new embedded-http-server.wasm -o uni-http-server.wasm
wasm-tools validate -f component-model -f cm-async uni-http-server.wasm
slice_import_block uni-http-server.wasm "$OUT/import-block-http-server.bin"

echo "== the serve pruner's oracle: the serve block of a stub making no request-options =="
# WasmServeComponentBuilder prunes the serve block without the request-options members for
# a program naming no timeout; ComponentImportBlockTest pins that prune to these bytes.
grep -v 'request-options' core-http-server.wat > core-http-server-untimed.wat
[ "$(grep -c '(import ' core-http-server.wat)" -eq "$(( $(grep -c '(import ' core-http-server-untimed.wat) + 3 ))" ]
wasm-tools parse core-http-server-untimed.wat -o core-http-server-untimed.wasm
wasm-tools component embed . core-http-server-untimed.wasm -o embedded-http-server-untimed.wasm --world uni-http-server
wasm-tools component new embedded-http-server-untimed.wasm -o uni-http-server-untimed.wasm
wasm-tools validate -f component-model -f cm-async uni-http-server-untimed.wasm
slice_import_block uni-http-server-untimed.wasm ../test/resources/am/ik/wasm/import-block-http-server-untimed.bin

echo "== unified import block (--no-gc print micro-adapter) =="
wasm-tools parse core-nogc-print.wat -o core-nogc-print.wasm
wasm-tools component embed . core-nogc-print.wasm -o embedded-nogc-print.wasm --world uni-nogc-print
wasm-tools component new embedded-nogc-print.wasm -o uni-nogc-print.wasm
wasm-tools validate -f component-model -f cm-async uni-nogc-print.wasm
slice_import_block uni-nogc-print.wasm "$OUT/import-block-nogc-print.bin"

rm -f core-nogc-print.wasm embedded-nogc-print.wasm uni-nogc-print.wasm \
      core.wasm embedded.wasm uni.wasm \
      core-no-stat.wat core-no-stat.wasm embedded-no-stat.wasm uni-no-stat.wasm \
      core-http-server.wasm embedded-http-server.wasm uni-http-server.wasm \
      core-http-server-untimed.wat core-http-server-untimed.wasm \
      embedded-http-server-untimed.wasm uni-http-server-untimed.wasm
echo "== done =="
