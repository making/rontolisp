#!/usr/bin/env python3
"""runtime.py CWASM...: each precompiled module run five times under wasmtime; the best wall and user CPU seconds."""
import subprocess, sys, time, resource
for path in sys.argv[1:]:
    walls = []; users = []
    for _ in range(5):
        before = resource.getrusage(resource.RUSAGE_CHILDREN)
        t0 = time.time()
        subprocess.run(['wasmtime', 'run', '--allow-precompiled', path], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=300)
        walls.append(time.time() - t0)
        after = resource.getrusage(resource.RUSAGE_CHILDREN)
        users.append(after.ru_utime - before.ru_utime)
    print(f"{path.split('/')[-1]}: best wall {min(walls):.2f} s, best user {min(users):.2f} s")
