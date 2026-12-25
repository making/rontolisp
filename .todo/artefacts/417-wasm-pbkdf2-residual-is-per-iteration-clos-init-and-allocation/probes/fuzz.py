# fuzz.py SEED N OUT.lisp: N random integer trees over masks, signed fields, shifts, rotations and packed stores,
# each printed for several arguments: the interpreter's output is the reference for the compiled backends.
import random, sys
seed, count, out = int(sys.argv[1]), int(sys.argv[2]), sys.argv[3]
R = random.Random(seed)
M32 = (1 << 32) - 1
TYPES = {
 'u32': ('(unsigned-byte 32)', 0, M32), 's32': ('(signed-byte 32)', -(1 << 31), (1 << 31) - 1),
 'u8': ('(unsigned-byte 8)', 0, 255), 's8': ('(signed-byte 8)', -128, 127), 'u16': ('(unsigned-byte 16)', 0, 65535),
 'cnt': ('(integer 0 63)', 0, 63), 'cnt31': ('(integer 0 31)', 0, 31), 's64': ('(signed-byte 64)', -(1 << 63), (1 << 63) - 1),
 'u33': ('(unsigned-byte 33)', 0, (1 << 33) - 1), 'any': (None, None, None)}
def value(t):
    d, lo, hi = TYPES[t]
    if d is None:
        return R.choice([0, 1, -1, R.randrange(-1000, 1000), R.randrange(-(1 << 31), 1 << 32), R.randrange(-(1 << 63), 1 << 63),
                         (1 << 63) - 1, -(1 << 63), 1 << 63, R.randrange(-(1 << 80), 1 << 80), M32, 1 << 32, 1 << 31])
    return R.choice([lo, hi, max(lo, min(hi, 0)), max(lo, min(hi, 1)), R.randint(lo, hi), R.randint(lo, hi), max(lo, min(hi, 1 << 31)), max(lo, hi - 1)])
MASKS = [255, 65535, M32, M32, M32, M32, 127, 1, 0, (1 << 31) - 1, (1 << 40) - 1, (1 << 62) - 1, (1 << 63) - 1, 0xff00ff00, 0xf0f0, 0x1ff, 31, 63, 0xffffff, 1 << 20]
def leaf(ps):
    k = R.random()
    if k < 0.72: return R.choice(ps)
    if k < 0.86: return str(R.choice([0, 1, 2, -1, 7, 255, 256, M32, 1 << 31, -(1 << 31), 0x5a827999, 0xC19BF174, R.randrange(-(1 << 40), 1 << 40), (1 << 62), -(1 << 62)]))
    a = R.choice(['a8', 'a16', 'a32'])
    return '(aref %s (logand %s 7))' % (a, R.choice(ps)) if R.random() < .6 else '(aref %s %d)' % (a, R.randrange(8))
def rot(x, s):
    k = R.random()
    if k < 0.35: return '(rol32 %s %d)' % (x, s)
    l = '(ash %s %d)' % (x, s if R.random() < .9 else R.randrange(1, 40)); r = '(ash %s %d)' % (x, s - 32 if R.random() < .9 else -R.randrange(1, 40))
    op = R.choice(['logior', 'logior', 'logxor', '+'])
    if k < 0.55: a, b = '(ldb (byte 32 0) %s)' % l, r
    elif k < 0.7: a, b = '(logand %d %s)' % (R.choice([M32, M32, (1 << 33) - 1, 65535]), l), r
    elif k < 0.85: a, b = '(%%mask-signed-field %d %s)' % (R.choice([32, 32, 32, 33, 16]), l), '(ash (logand %s %d) %d)' % (x, M32, s - 32)
    else: a, b = l, r
    if R.random() < .5: a, b = b, a
    t = '(%s %s %s)' % (op, a, b)
    return t if R.random() < .6 else '(ldb (byte %d 0) %s)' % (R.choice([32, 32, 16, 8, 40]), t)
def tree(ps, d):
    if d == 0: return leaf(ps)
    k = R.random(); t = lambda: tree(ps, d - 1 if R.random() < .8 else 0)
    if k < 0.17: return '(%s %s %s)' % (R.choice(['+', '+', '-', '*']), t(), t())
    if k < 0.20: return '(+ %s %s %s)' % (t(), t(), t())
    if k < 0.32: m = R.choice(MASKS); x = t(); return '(logand %s %d)' % (x, m) if R.random() < .7 else '(logand %d %s)' % (m, x)
    if k < 0.40: return '(ldb (byte %d %d) %s)' % (R.choice([1, 8, 16, 32, 32, 32, 40, 62]), R.choice([0, 0, 0, 8, 16, 24, 31]), t())
    if k < 0.45: return '(mod %s %d)' % (t(), R.choice([1, 2, 8, 256, 1 << 32, 1 << 40, 7, 1000003]))
    if k < 0.47: return '(rem %s %d)' % (t(), R.choice([8, 7, 255]))
    if k < 0.58: return '(%s %s %s)' % (R.choice(['logior', 'logxor', 'logand']), t(), t())
    if k < 0.60: return '(lognot %s)' % t()
    if k < 0.70: return '(ash %s %d)' % (t(), R.choice([1, 2, 5, 8, 13, 16, 24, 31, 32, 40, 63, 0, -1, -2, -5, -8, -13, -16, -24, -31, -32, -40, -63, -64, -70]))
    if k < 0.75: return R.choice(['(ash %s (logand %s 31))', '(ash %s (- (logand %s 31)))', '(ash %s (- (logand %s 63)))', '(ash (logand %s 65535) (logand %s 15))']) % (t(), leaf(ps))
    if k < 0.83: return '(%%mask-signed-field %d %s)' % (R.choice([8, 16, 32, 32, 32, 64, 64, 33, 1, 20]), t())
    if k < 0.87: return '(values (%s %s %d))' % (R.choice(['truncate', 'floor']), t(), R.choice([1, 2, 3, 7, -5, 256]))
    x = R.choice([lambda: R.choice(ps), lambda: '(ldb (byte 32 0) %s)' % t(), t, lambda: '(aref a32 %d)' % R.randrange(8), lambda: '(logand %s %d)' % (t(), M32)])()
    return rot(x, R.randrange(1, 32))
f = open(out, 'w')
f.write('''(declaim (inline rol32 add32))
(defun rol32 (a s) (declare (type (unsigned-byte 32) a) (type (integer 0 32) s)) (logior (ldb (byte 32 0) (ash a s)) (ash a (- s 32))))
(defun add32 (a b) (ldb (byte 32 0) (+ a b)))
(defmacro try (form) `(handler-case ,form (error () :error)))
(defun make8 () (make-array 8 :element-type '(unsigned-byte 8) :initial-contents '(0 255 128 127 1 2 77 200)))
(defun make16 () (make-array 8 :element-type '(unsigned-byte 16) :initial-contents '(0 65535 32768 32767 1 2 777 20000)))
(defun make32 () (make-array 8 :element-type '(unsigned-byte 32) :initial-contents '(0 4294967295 2147483648 2147483647 1 2 77777 2000000000)))
(defun sum (v) (let ((s 0)) (dotimes (i (length v) s) (setq s (+ (* s 3) (aref v i))))))
''')
for n in range(count):
    k = R.randrange(1, 4)
    ts = [R.choice(['u32', 'u32', 'u32', 's32', 's32', 'u8', 's8', 'u16', 'cnt', 'cnt31', 's64', 'u33', 'any', 'any']) for _ in range(k)]
    ps = ['p%d' % i for i in range(k)]
    decl = ' '.join('(type %s %s)' % (TYPES[t][0], p) for t, p in zip(ts, ps) if TYPES[t][0])
    arrays = R.random() < .7
    if arrays: decl += ' (type (simple-array (unsigned-byte 8) (*)) a8) (type (simple-array (unsigned-byte 16) (*)) a16) (type (simple-array (unsigned-byte 32) (%s)) a32)' % R.choice(['*', '8'])
    ctx = R.random(); body = tree(ps, R.randrange(2, 6))
    if ctx < 0.35: b = body
    elif ctx < 0.75:
        a = R.choice(['a8', 'a16', 'a32', 'a32']); ix = R.choice(['%d' % R.randrange(8), '(logand %s 7)' % R.choice(ps)])
        b = '(setf (aref %s %s) %s)' % (a, ix, body)
        b = '(progn %s (list (sum a8) (sum a16) (sum a32)))' % b if R.random() < .7 else '(list %s (sum %s))' % (b, a)
    elif ctx < 0.88: b = '(if (%s %s %s) 1 0)' % (R.choice(['<', '>', '=', '<=', '>=']), body, tree(ps, 2))
    else: b = '(let ((v (ldb (byte 32 0) %s))) (declare (type (unsigned-byte 32) v)) (dotimes (i 3) (setq v (add32 (rol32 v %d) %s))) v)' % (body, R.randrange(1, 32), R.choice(ps))
    f.write('(defun f%d (%s a8 a16 a32)%s\n  %s)\n' % (n, ' '.join(ps), ' (declare %s)' % decl if decl.strip() else '', b))
    for _ in range(5):
        f.write('(print (try (f%d %s (make8) (make16) (make32))))\n' % (n, ' '.join(str(value(t)) for t in ts)))
f.close()
