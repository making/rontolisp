# gen.py OUTDIR FROM TO: programs of functions over declared integers that hand them on every way:
# as arguments, answers, locals, out of blocks, loops, handlers and tail calls; boundary values;
# direct calls, funcall, apply, mapcar; arguments that do something, or throw, one behind another.
import random, sys, os
T = {
 'i32': ('(signed-byte 32)', [0,1,-1,7,1073741823,1073741824,-1073741824,-1073741825,2147483647,-2147483648]),
 'i64': ('(signed-byte 64)', [0,3,-5,1073741824,-1073741825,4294967296,4611686018427387903,4611686018427387904,-4611686018427387905,9223372036854775807,-9223372036854775808]),
 'fix': ('fixnum', [0,2,-9,1073741823,1073741824,-1073741825,2305843009213693951,-2305843009213693952]),
 'u16': ('(unsigned-byte 16)', [0,1,48,255,65535]),
 'bit': ('(integer 0 1)', [0,1]),
 'n20': ('(integer 0 20)', [0,1,2,5]),
}
INT = list(T)
def mask(t, e):
    return {'i32': f'(%mask-signed-field 32 {e})', 'i64': f'(%mask-signed-field 64 {e})', 'fix': f'(%mask-signed-field 62 {e})',
            'u16': f'(logand {e} 65535)', 'bit': f'(logand {e} 1)', 'n20': f'(logand {e} 7)'}[t]
class G:
    def __init__(s, seed):
        s.r = random.Random(seed); s.fs = []; s.k = 0; s.w = 1; s.c = 0; s.cost = {}
    def name(s, p='v'):
        s.k += 1; return f'{p}{s.k}'
    def const(s, t): return str(s.r.choice(T[t][1]))
    # an integer expression of type t, by variables [(name, type)]
    def e(s, t, vs, d):
        r = s.r; s.c += s.w
        have = [v for v, u in vs if u == t]
        if d <= 0 or r.random() < .12:
            return r.choice(have) if have and r.random() < .75 else s.const(t)
        c = r.random()
        if c < .22:
            o = r.choice(['+', '-', '*', 'logand', 'logior', 'logxor'])
            return mask(t, f'({o} {s.any(vs, d-1)} {s.any(vs, d-1)})')
        if c < .30: return f'(if {s.test(vs, d-1)} {s.e(t, vs, d-1)} {s.e(t, vs, d-1)})'
        if c < .44:
            u = r.choice(INT); n = s.name()
            return f'(let (({n} {s.e(u, vs, d-1)})) (declare (type {T[u][0]} {n})) {s.maybeset(n, u, vs, d-1)}{s.e(t, vs + [(n, u)], d-1)})'
        if c < .50: return f'(progn (side {s.any(vs, d-2)}) {s.e(t, vs, d-1)})'
        if c < .56:
            b = s.name('b')
            return f'(block {b} (when {s.test(vs, d-1)} (return-from {b} {s.e(t, vs, d-1)})) {s.e(t, vs, d-1)})'
        if c < .60: return f'(the {T[t][0]} (id {s.e(t, vs, d-1)}))'
        if c < .64: return f'(the {T[t][0]} (car (list {s.e(t, vs, d-1)} {s.any(vs, d-2)})))'
        if c < .68:
            i, a = s.name('i'), s.name('a')
            s.w *= 4; inner = s.e(t, vs + [(a, t), (i, "n20")], d-2); s.w //= 4
            return f'(let (({a} {s.e(t, vs, d-1)})) (declare (type {T[t][0]} {a})) (dotimes ({i} {r.randint(1, 4)} {a}) (setq {a} {inner})))'
        if c < .72:
            return f'(the {T[t][0]} (handler-case {s.e(t, vs, d-1)} (error () {s.e(t, vs, d-2)})))'
        if c < .745:
            return f'(the {T[t][0]} (handler-case (progn (boom {s.any(vs, d-2)}) {s.const(t)}) (error () {s.e(t, vs, d-1)})))'
        fs = [f for f in s.fs if f[2] == t and s.c + s.w * s.cost[f[0]] < 3000]
        if fs:
            f = r.choice(fs); s.c += s.w * s.cost[f[0]]; args = [s.e(u, vs, d-1) if u in T else s.odd(vs, d-1) for u in f[1]]
            k = r.random()
            if k < .7: call = f'({f[0]} {" ".join(args)})'
            elif k < .8: call = f"(funcall #'{f[0]} {' '.join(args)})"
            elif k < .9: call = f"(apply #'{f[0]} (list {' '.join(args)}))"
            else: call = f"(funcall '{f[0]} {' '.join(args)})"
            return f'(the {T[t][0]} {call})'
        return s.const(t)
    def any(s, vs, d): return s.e(s.r.choice(INT), vs, d)
    def maybeset(s, n, u, vs, d):
        return f'(setq {n} {s.e(u, vs + [(n, u)], d)}) ' if s.r.random() < .35 else ''
    def odd(s, vs, d):
        return s.r.choice([lambda: s.any(vs, d), lambda: 'nil', lambda: '2.5', lambda: '"text"', lambda: f'(list {s.any(vs, d)})', lambda: '100000000000000000000', lambda: "'sym", lambda: '1/3'])()
    def test(s, vs, d):
        r = s.r; c = r.random()
        if c < .5: return f'({r.choice(["<", ">", "=", "<=", "/="])} {s.any(vs, d)} {s.any(vs, d)})'
        if c < .65: return f'(eq {s.any(vs, d)} {s.any(vs, d)})'
        if c < .75: return f'(typep {s.any(vs, d)} {r.choice(["(quote fixnum)", "(quote (signed-byte 32))", "(quote (integer 0 100))"])})'
        if c < .85: return f'(evenp {s.any(vs, d)})'
        return f'(eql {s.any(vs, d)} {s.odd(vs, d)})'
    def function(s):
        r = s.r; n = f'f{len(s.fs)}'; ts = [r.choice(INT + ['any']) if r.random() < .93 else 'any' for _ in range(r.randint(1, 4))]
        ps = [f'p{i}' for i in range(len(ts))]; t = r.choice(INT)
        vs = [(p, u) for p, u in zip(ps, ts) if u in T]
        decl = ' '.join(f'(type {T[u][0]} {p})' for p, u in vs)
        decl = f' (declare {decl})' if decl else ''
        for p, u in zip(ps, ts):
            if u == 'any': decl += f' (setq *last* {p})'
        k = r.random(); s.c = 0; s.w = 1 if k < .72 or not vs else 7
        if k < .72 or not vs:
            body = s.e(t, vs, 5)
        elif k < .86:
            # a loop by a tail call of itself, with a number counted down
            call = ' '.join(s.e(u, vs, 2) if u in T else s.odd(vs, 1) for u in ts)
            fin = s.e(t, vs, 3); s.cost[n] = s.c
            s.fs.append((n, ['n20'] + ts, t))
            return f'(defun {n} (n {" ".join(ps)}) (declare (type (integer 0 20) n)){decl} (if (= n 0) {fin} ({n} (- n 1) {call})))'
        else:
            # two that tail-call each other
            call = ' '.join(s.e(u, vs, 2) if u in T else s.odd(vs, 1) for u in ts)
            call2 = ' '.join(s.e(u, vs, 2) if u in T else s.odd(vs, 1) for u in ts)
            a = f'(defun {n}b (n {" ".join(ps)}) (declare (type (integer 0 20) n)){decl} (if (= n 0) {s.e(t, vs, 2)} ({n} (- n 1) {call})))'
            b = f'(defun {n} (n {" ".join(ps)}) (declare (type (integer 0 20) n)){decl} (if (= n 0) {s.e(t, vs, 2)} ({n}b (- n 1) {call2})))'
            s.cost[n] = s.c
            s.fs.append((n, ['n20'] + ts, t))
            return a + '\n' + b
        s.cost[n] = s.c
        s.fs.append((n, ts, t))
        return f'(defun {n} ({" ".join(ps)}){decl} {body})'
    def program(s, nf=26):
        out = ['(defvar *trace* nil)', '(defvar *last* nil)', '(defun side (x) (push x *trace*) (when (> (length *trace*) 9) (setq *trace* (list (length *trace*)))) x)',
               '(defun id (x) x)', '(defun boom (x) (push x *trace*) (error "boom"))',
               '(defun shown (x) (print (list x *last* *trace*)) (setq *trace* nil *last* nil))']
        for _ in range(nf): out.append(s.function())
        r = s.r
        for n, ts, t in s.fs:
            for _ in range(4):
                args = ' '.join(s.const(u) if u in T else s.odd([], 1) for u in ts)
                c = r.random()
                call = f'({n} {args})' if c < .7 else f"(funcall #'{n} {args})" if c < .85 else f"(apply '{n} (list {args}))"
                out.append(f'(shown {call})')
            if len(ts) == 1 and ts[0] in T:
                out.append(f"(shown (mapcar #'{n} (list {' '.join(map(str, T[ts[0]][1]))})))")
            args = [s.const(u) if u in T else s.odd([], 1) for u in ts]
            args[r.randrange(len(args))] = '(error "late")'
            out.append(f'(shown (handler-case ({n} {" ".join(args)}) (error () :caught)))')
            out.append(f'(shown (handler-case (progn ({n} {" ".join(s.const(u) if u in T else s.odd([], 1) for u in ts)}) :dropped) (error () :caught)))')
        return '\n'.join(out) + '\n'
if __name__ == '__main__':
    d, a, b = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
    os.makedirs(d, exist_ok=True)
    with open(d + '/rows.txt', 'w') as rows:
        for seed in range(a, b):
            open(f'{d}/g{seed}.lisp', 'w').write(G(seed).program())
            rows.write(f'g{seed}|{d}/g{seed}.lisp\n')
