#!/bin/bash
# usage: fuel.sh FILE.wasm [args] -- the least fuel that completes, to 0.1%
f=$1; shift
lo=1000000; hi=1000000
while ! wasmtime run -W fuel=$hi $f "$@" > /dev/null 2>&1; do lo=$hi; hi=$((hi*2)); if [ $hi -gt 400000000000 ]; then echo "none"; exit 1; fi; done
while [ $((hi-lo)) -gt $((hi/1000)) ]; do mid=$(((lo+hi)/2)); if wasmtime run -W fuel=$mid $f "$@" > /dev/null 2>&1; then hi=$mid; else lo=$mid; fi; done
echo $hi
