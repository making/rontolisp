#!/bin/bash
# cpu.sh CWASM: user+sys CPU seconds of one run of a precompiled component (stdout discarded)
/usr/bin/time -f '%U %S' timeout 300 wasmtime run --allow-precompiled "$1" </dev/null 2>&1 >/dev/null | tail -1 | awk '{printf "%.2f\n", $1+$2}'
