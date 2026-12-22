#!/usr/bin/env bash
# serve-first-request.sh COMPONENT LOG [PATH...]: `wasmtime serve` of COMPONENT on a free
# port (SERVE_FLAGS ahead of it, e.g. "-C cache=n"); the time from the launch to "Serving
# HTTP" (the compile, or the cache's read), then each PATH asked once: curl's total time and
# the CPU the server's threads took for it (the sum of /proc/PID/task/*/schedstat). The
# server started here is stopped by its PID.
set -u
component="$1"; log="$2"; shift; shift
port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')
cpu() { cat /proc/$1/task/*/schedstat 2>/dev/null | awk '{s+=$1} END{printf "%.1f", s/1e6}'; }
t0=$(date +%s.%N)
wasmtime serve --addr 127.0.0.1:$port -S cli=y ${SERVE_FLAGS:-} "$component" </dev/null >"$log" 2>&1 &
pid=$!
ready=0
for i in $(seq 1 3000); do
  if grep -q 'Serving HTTP' "$log" 2>/dev/null; then ready=1; break; fi
  if ! kill -0 $pid 2>/dev/null; then echo "wasmtime exited"; tail -5 "$log"; exit 1; fi
  sleep 0.05
done
t1=$(date +%s.%N)
if [ $ready = 0 ]; then echo "not ready"; kill $pid; exit 1; fi
echo "serving after $(python3 -c "print(f'{$t1-$t0:.2f}')") s, start CPU $(cpu $pid) ms"
for path in "${@:-/}"; do
  c0=$(cpu $pid)
  r=$(curl -s -m 120 -o /dev/null -w '%{http_code} %{time_total}' "http://127.0.0.1:$port$path")
  c1=$(cpu $pid)
  echo "GET $path -> $r s, CPU $(python3 -c "print(f'{$c1-$c0:.1f}')") ms"
done
kill $pid
wait $pid 2>/dev/null
true
