#!/bin/bash
# relay-probe.sh KIND TARGET [REQUEST...]: the origin and the program, each on a free port; each request's answer.
# KIND jdk (TARGET a Spring Boot jar), serve (a component, under wasmtime serve) or worker (a directory of worker.wasm and
# worker.js, under node). A REQUEST is "METHOD PATH [TYPE BODY]", ORIGIN in it the origin's host:port.
S=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d)
kind=$1; target=$2; shift 2
free() { python3 -c 'import socket;s=socket.socket();s.bind(("127.0.0.1",0));print(s.getsockname()[1]);s.close()'; }
op=$(free); sp=$(free)
log=$(mktemp -p $T probe-$kind.XXXXXX)
timeout 600 python3 $S/origin.py $op </dev/null >$log.origin 2>&1 &
opid=$!
case $kind in
  jdk) timeout 600 java -jar $target --server.port=$sp </dev/null > $log 2>&1 & spid=$!; mark="Started Application";;
  serve) timeout 600 wasmtime serve -S cli=y --addr 127.0.0.1:$sp $target </dev/null > $log.out 2> $log & spid=$!; mark="Serving HTTP";;
  worker) timeout 600 node --experimental-wasm-jspi $S/worker-host.mjs $target </dev/null > $log 2> $log.err & spid=$!; mark="listening";;
esac
n=0
until grep -q "$mark" $log 2>/dev/null; do sleep 0.1; n=$((n+1)); if [ $n -gt 1800 ]; then echo "no start"; break; fi; done
if [ $kind = worker ]; then sp=$(grep -o 'listening [0-9]*' $log | cut -d' ' -f2); fi
if [ $# -eq 0 ]; then
  set -- "GET /relay?url=http://ORIGIN/hello" "POST /relay?url=http://ORIGIN/echo text/plain a text sent on" \
    "PUT /relay?url=http://ORIGIN/echo application/octet-stream octets" "GET /relay?url=http://ORIGIN/status/404" \
    "GET /relay?url=http://ORIGIN/hello"
fi
for request in "$@"; do
  r=${request//ORIGIN/127.0.0.1:$op}
  read -r method path type body <<< "$r"
  args=(-s -m 120 -X "$method" -w ' [%{http_code}] [%{content_type}] %{time_total}s')
  if [ -n "$type" ]; then args+=(-H "Content-Type: $type" --data-binary "$body"); fi
  echo "$request -> $(curl "${args[@]}" "http://127.0.0.1:$sp$path")"
done
kill $spid $opid 2>/dev/null; wait $spid $opid 2>/dev/null
echo "log: $log"
