#!/usr/bin/env python3
# dispatch-bench.py N OUT.wat: a module of N target functions (eqref -> eqref) and five
# dispatchers over an index -- a br_table of return_calls, return_call_indirect through a typed
# table and through a funcref table, table.get; ref.cast; return_call_ref, and the funcref
# table behind a bound (select), the shape WasmTabledArms writes -- each with a driver loop
# bench_<name>(iterations, mode): mode 0 one target, 1 sixteen targets in turn, 2 every target
# by a stride. A target adds its own number to a global, so a wrong dispatch changes the sum.
import sys
n = int(sys.argv[1]); out = sys.argv[2]
w = []
w.append('(module')
w.append('  (type $sig (func (param eqref) (result eqref)))')
w.append(f'  (table $T {n} (ref null $sig))')
w.append(f'  (table $U {n} funcref)')
w.append('  (global $sum (mut i64) (i64.const 0))')
w.append('  (elem (table $T) (i32.const 0) (ref null $sig) ' + ' '.join(f'(ref.func $f{i})' for i in range(n)) + ')')
w.append('  (elem (table $U) (i32.const 0) func ' + ' '.join(f'$f{i}' for i in range(n)) + ')')
for i in range(n):
    w.append(f'  (func $f{i} (type $sig) (global.set $sum (i64.add (global.get $sum) (i64.const {i}))) (local.get 0))')
# br_table dispatcher
w.append('  (func $d_brtable (param eqref i32) (result eqref)')
for i in range(n):
    w.append('    block')
w.append('    block')
w.append('    local.get 1')
w.append('    br_table ' + ' '.join(str(i + 1) for i in range(n)) + ' 0')
w.append('    end unreachable')
for i in range(n):
    w.append(f'    end local.get 0 return_call $f{i}')
w.append('    unreachable)')
w.append('  (func $d_typed (param eqref i32) (result eqref) local.get 0 local.get 1 return_call_indirect $T (type $sig))')
w.append('  (func $d_funcref (param eqref i32) (result eqref) local.get 0 local.get 1 return_call_indirect $U (type $sig))')
w.append('  (func $d_callref (param eqref i32) (result eqref) local.get 0 local.get 1 table.get $U ref.cast (ref $sig) return_call_ref $sig)')
w.append('  (func $d_clamped (param eqref i32) (result eqref) local.get 0 local.get 1 i32.const %d local.get 1 i32.const %d i32.lt_u select return_call_indirect $U (type $sig))' % (n - 1, n - 1))
for name in ['brtable', 'typed', 'funcref', 'callref', 'clamped']:
    w.append(f'  (func (export "bench_{name}") (param $iters i32) (param $mode i32) (result i64)')
    w.append('    (local $i i32) (local $k i32)')
    w.append('    (global.set $sum (i64.const 0))')
    w.append('    block $done loop $again')
    w.append('      (br_if $done (i32.ge_u (local.get $i) (local.get $iters)))')
    w.append('      (if (i32.eq (local.get $mode) (i32.const 0)) (then (local.set $k (i32.const 7)))')
    w.append('        (else (if (i32.eq (local.get $mode) (i32.const 1)) (then (local.set $k (i32.mul (i32.and (local.get $i) (i32.const 15)) (i32.const 61))))')
    w.append(f'          (else (local.set $k (i32.rem_u (i32.mul (local.get $i) (i32.const 7919)) (i32.const {n})))))))')
    w.append(f'      (drop (call $d_{name} (ref.null eq) (local.get $k)))')
    w.append('      (local.set $i (i32.add (local.get $i) (i32.const 1)))')
    w.append('      br $again')
    w.append('    end end')
    w.append('    global.get $sum)')
w.append(')')
open(out, 'w').write('\n'.join(w) + '\n')
