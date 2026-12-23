#!/usr/bin/env bash
# serve-rc.sh COMPONENT OUT LIST: the requests of req/LIST-requests.txt against the component
# under `wasmtime serve`, one line each in OUT: status and body (an error page's time masked).
# The server started here is stopped by its PID.
set -u
S=${O99:?a scratch directory holding tools/, req/, ex/, ex-spring/ and corpus/}
component="$1"; out="$2"; list="$3"
port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1]); s.close()')
log="$out.serve.log"
wasmtime serve --addr 127.0.0.1:$port -S cli=y "$component" </dev/null >"$log" 2>&1 &
pid=$!
for i in $(seq 1 3000); do grep -q 'Serving HTTP' "$log" 2>/dev/null && break; kill -0 $pid 2>/dev/null || { echo "wasmtime exited"; cat "$log" | head -5; exit 1; }; sleep 0.05; done
: > "$out"
while IFS= read -r line; do
  [ -z "$line" ] && continue
  method="${line%% *}"; rest="${line#* }"; target="${rest%% *}"; body=""
  [ "$rest" != "$target" ] && body="${rest#* }"
  if [ -n "$body" ]; then
    ctype="application/json"
    case "$body" in @*) ctype="${body%% *}"; ctype="${ctype#@}"; body="${body#* }";; esac
    r=$(curl -s -m 120 -X "$method" -H "Content-Type: $ctype" --data-raw "$body" -w '\n%{http_code}' "http://127.0.0.1:$port$target")
  else
    r=$(curl -s -m 120 -X "$method" -w '\n%{http_code}' "http://127.0.0.1:$port$target")
  fi
  text=$(printf '%s' "$r" | sed '$d' | sed -E 's/"timestamp":"[^"]+"/"timestamp":"..."/')
  echo "$line -> $(printf '%s' "$r" | tail -1) $text" >> "$out"
done < "$S/req/$list-requests.txt"
kill $pid; wait $pid 2>/dev/null
true
