# altq.py ROUNDS A.cwasm B.cwasm ..: many short alternating runs (the order shuffled in each round), CPU seconds
# (user + sys, by wait4): least, tenth percentile, quartile, median, and the median of each round's ratio to
# the first module with a bootstrap interval. A run minutes long hides a neighbour's phase in its number; a
# short one samples it, and the low quantiles are the machine left alone.
import os, random, resource, subprocess, sys, statistics
rounds = int(sys.argv[1]); mods = sys.argv[2:]
def run(m):
    p = subprocess.Popen(['wasmtime', 'run', '--allow-precompiled', m], stdin=subprocess.DEVNULL,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    _, status, ru = os.wait4(p.pid, 0)
    p.returncode = status
    if status:
        raise SystemExit('%s: status %d' % (m, status))
    return ru.ru_utime + ru.ru_stime
t = {m: [] for m in mods}
random.seed(417)
for m in mods: run(m)
for r in range(rounds):
    order = mods[:]; random.shuffle(order)
    for m in order: t[m].append(run(m))
def q(v, p):
    v = sorted(v); return v[min(len(v) - 1, int(p * len(v)))]
base = t[mods[0]]
print('load %s, %d rounds' % (open('/proc/loadavg').read().split()[0], rounds))
for m in mods:
    v = t[m]; ratios = [b / a for a, b in zip(base, v)]
    boot = sorted(statistics.median(random.choices(ratios, k=len(ratios))) for _ in range(400))
    print('%-46s min %.3f p10 %.3f p25 %.3f med %.3f | ratio med %.3f [%.3f, %.3f] p10/p10 %.3f p25/p25 %.3f' % (
        m[-46:], min(v), q(v, .1), q(v, .25), statistics.median(v), statistics.median(ratios), boot[20], boot[379],
        q(v, .1) / q(base, .1), q(v, .25) / q(base, .25)))
