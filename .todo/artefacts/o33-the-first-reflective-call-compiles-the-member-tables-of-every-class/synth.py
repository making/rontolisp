#!/usr/bin/env python3
# synth.py ARMS FRESH OUT: a module whose function f(k, kind) is a chain of ARMS nested
# if/else arms, each testing kind and, in the arm, binding k to a local (a fresh local an
# arm where FRESH is 1, one shared local where 0) and calling an import with it, as text.
# Then: wasm-tools parse OUT -o OUT.wasm; node --trace-wasm-compilation-times synth-run.mjs OUT.wasm
# (node 24, 2026-12-14: 512 arms 33 ms fresh against 2 shared, 256 arms 10 against 1).
import sys
arms, fresh, out = int(sys.argv[1]), int(sys.argv[2]) == 1, sys.argv[3]
lines = ['(module', '  (import "m" "g" (func $g (param eqref eqref) (result eqref)))',
         '  (func (export "f") (param eqref eqref) (result eqref)']
nlocals = arms if fresh else 1
lines.append('    (local ' + ' '.join(['eqref'] * nlocals) + ')')
for a in range(arms):
    loc = 2 + (a if fresh else 0)
    lines.append(f'    local.get 1 i32.const {a * 256 + 4} ref.i31 ref.eq')
    lines.append('    if (result eqref)')
    lines.append(f'      local.get 0 local.tee {loc} local.get {loc} call $g')
    lines.append(f'      local.get {loc} i32.const 0 ref.i31 ref.eq if (result eqref) local.get {loc} local.get 0 call $g else ref.null eq end')
    lines.append(f'      call $g')
    lines.append('    else')
lines.append('    ref.null eq')
for a in range(arms):
    lines.append('    end')
lines.append('  )')
lines.append(')')
open(out, 'w').write('\n'.join(lines) + '\n')
