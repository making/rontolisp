#!/usr/bin/env python3
"""btime.py N DIR BENCH TAG...: the CPU time (user + sys, s) of `wasmtime run --allow-precompiled DIR/BENCH-TAG.cwasm`,
N rounds with the tags interleaved; prints min and median per tag and the ratio to the first tag."""
import os
import statistics
import subprocess
import sys


def run(path):
    devnull = open(os.devnull, 'rb')
    p = subprocess.Popen(['timeout', '600', 'wasmtime', 'run', '--allow-precompiled', path], stdin=devnull,
                         stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    out, err = p.communicate()
    return out.decode().strip()


def cpu():
    r = os.times()
    return r.children_user + r.children_system


def main():
    n = int(sys.argv[1])
    d = sys.argv[2]
    bench = sys.argv[3]
    tags = sys.argv[4:]
    times = {t: [] for t in tags}
    outs = {}
    for _ in range(n):
        for t in tags:
            before = cpu()
            out = run(f'{d}/{bench}-{t}.cwasm')
            times[t].append(cpu() - before)
            outs.setdefault(t, out)
    base = min(times[tags[0]])
    basemed = statistics.median(times[tags[0]])
    for t in tags:
        lo = min(times[t])
        med = statistics.median(times[t])
        same = 'same' if outs[t] == outs[tags[0]] else 'DIFFERENT OUTPUT ' + outs[t][:60]
        print(f'{bench:11s} {t:8s} min {lo:6.3f} ({lo / base:5.3f})  median {med:6.3f} ({med / basemed:5.3f})  {same}')


main()
