#!/bin/bash
# fuel.sh MODULE.wasm [extra wasmtime args...]: the least fuel that lets the module run to completion
# (binary search; exit status 0 is completion).
m="$1"; shift
lo=0; hi=1000000
runm() { timeout 600 wasmtime run -W fuel=$1 "${EXTRA[@]}" "$m" </dev/null >/dev/null 2>&1; }
EXTRA=("$@")
while ! runm $hi; do lo=$hi; hi=$((hi*4)); if [ $hi -gt 4000000000000 ]; then echo "never completes"; exit 1; fi; done
while [ $((hi-lo)) -gt 1 ]; do mid=$(((lo+hi)/2)); if runm $mid; then hi=$mid; else lo=$mid; fi; done
echo $hi
