import sys, yaml, subprocess, os, shutil, json
# usage: percase.py CLASSES-OR-JAR ci-spec.yaml OUT-DIR FIXTURES-DIR CASE-INDEX...
# One case at a time: its source on the interpreter and the JVM, its dump, and the dump
# on both. FIXTURES-DIR is a directory Stage.java staged the corpus fixtures into.
JAR = sys.argv[1]
SPEC = sys.argv[2]
OUT = sys.argv[3]
TEMPLATE = sys.argv[4]
ids = [int(x) for x in sys.argv[5:]]
spec = yaml.safe_load(open(SPEC, encoding='utf-8'))
cases = spec['cases']

def rl(*args):
    if JAR.endswith('.jar'):
        return ['java', '-jar', JAR] + list(args)
    return ['java', '-cp', JAR, 'am.ik.rontolisp.cli.RontoLispCli'] + list(args)

def run(cmd, cwd, timeout=180):
    try:
        p = subprocess.run(cmd, cwd=cwd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
        return p.returncode, p.stdout.decode('utf-8', 'replace'), p.stderr.decode('utf-8', 'replace')
    except subprocess.TimeoutExpired:
        return 124, '', 'TIMEOUT'

def stage(d):
    os.makedirs(d, exist_ok=True)
    for name in ('e95-links', 'wpc-sub'):
        if not os.path.exists(os.path.join(d, name)):
            shutil.copytree(os.path.join(TEMPLATE, name), os.path.join(d, name), symlinks=True)
    if not os.path.exists(os.path.join(d, 'x.lnk')):
        shutil.copy(os.path.join(TEMPLATE, 'x.lnk'), os.path.join(d, 'x.lnk'))

results = {}
for i in ids:
    c = cases[i]
    base = os.path.join(OUT, 'c%04d' % i)
    res = {'name': c['name']}
    # direct
    d = os.path.join(base, 'direct'); stage(d)
    open(os.path.join(d, 'case.lisp'), 'w', encoding='utf-8').write(c['source'])
    rc, out, err = run(rl('case.lisp', '--', 'alpha', 'beta'), d)
    res['direct'] = rc
    open(os.path.join(base, 'direct.out'), 'w').write(out); open(os.path.join(base, 'direct.err'), 'w').write(err)
    direct = out
    # dump
    d = os.path.join(base, 'dump'); stage(d)
    open(os.path.join(d, 'case.lisp'), 'w', encoding='utf-8').write(c['source'])
    rc, dump, err = run(rl('case.lisp', '--dump-ir'), d)
    res['dump'] = rc
    open(os.path.join(base, 'dump.lisp'), 'w').write(dump); open(os.path.join(base, 'dump.err'), 'w').write(err)
    if rc == 0:
        # rerun interp
        d = os.path.join(base, 'rerun'); stage(d)
        open(os.path.join(d, 'dump.lisp'), 'w', encoding='utf-8').write(dump)
        rc, out, err = run(rl('dump.lisp', '--', 'alpha', 'beta'), d)
        res['rerun'] = rc; res['rerun_same'] = (out == direct)
        open(os.path.join(base, 'rerun.out'), 'w').write(out); open(os.path.join(base, 'rerun.err'), 'w').write(err)
        # jvm of the dump
        d = os.path.join(base, 'jvm'); stage(d)
        open(os.path.join(d, 'dump.lisp'), 'w', encoding='utf-8').write(dump)
        rc, out, err = run(rl('dump.lisp', '-o', 'Prog.class'), d)
        res['jvmc'] = rc
        open(os.path.join(base, 'jvmc.err'), 'w').write(err)
        if rc == 0:
            rc, out, err = run(['java', 'Prog', 'alpha', 'beta'], d)
            res['jvm'] = rc; res['jvm_same'] = (out == direct)
            open(os.path.join(base, 'jvm.out'), 'w').write(out); open(os.path.join(base, 'jvm.err'), 'w').write(err)
    d = os.path.join(base, 'jvm0'); stage(d)
    open(os.path.join(d, 'case.lisp'), 'w', encoding='utf-8').write(c['source'])
    rc, out, err = run(rl('case.lisp', '-o', 'Prog.class'), d)
    res['jvm0c'] = rc
    if rc == 0:
        rc, out0, err = run(['java', 'Prog', 'alpha', 'beta'], d)
        res['jvm0'] = rc
        open(os.path.join(base, 'jvm0.out'), 'w').write(out0)
        p = os.path.join(base, 'jvm.out')
        res['jvm_same_j0'] = os.path.exists(p) and open(p).read() == out0
    results[i] = res
    print(i, json.dumps(res), flush=True)
json.dump(results, open(os.path.join(OUT, 'results.json'), 'w'), indent=1)
