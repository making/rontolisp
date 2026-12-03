# inturn.py N JAR...: run each jar in turn N times (java -jar JAR, stdout checked equal to the first's),
# print the median, quartiles of wall seconds per jar and the load average before and after
import sys, subprocess, time, statistics, os
n = int(sys.argv[1]); jars = sys.argv[2:]
times = {j: [] for j in jars}; ref = None
l0 = os.getloadavg()
for i in range(n):
    for j in jars:
        t = time.perf_counter()
        out = subprocess.run(['java', '-jar', j], capture_output=True).stdout
        times[j].append(time.perf_counter() - t)
        if ref is None: ref = out
        elif out != ref: print('OUTPUT DIFFERS', j, out[:200])
l1 = os.getloadavg()
print(f'load before {l0[0]:.1f} {l0[1]:.1f}, after {l1[0]:.1f} {l1[1]:.1f}')
for j in jars:
    q = statistics.quantiles(times[j], n=4)
    print(f'{statistics.median(times[j]):.3f} s  (q1 {q[0]:.3f} q3 {q[2]:.3f})  {os.path.getsize(j):>9} B  {j}')
