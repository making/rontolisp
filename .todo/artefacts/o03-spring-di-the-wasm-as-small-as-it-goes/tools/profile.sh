#!/bin/bash
# profile.sh MODULE NAMES OUT ARGS...: wasmtime's guest profile of a command module written to OUT, then its
# functions by samples, each with the name the [func-size] lines of NAMES give it (-Drontolisp.wasm.debug-func-sizes=true):
# the profile counts the functions the module defines, the lines those it imports too.
module=$1; names=$2; out=$3; shift 3
timeout 300 wasmtime run --profile=guest,$out,1ms "$module" "$@" </dev/null >/dev/null || exit 1
python3 -B - "$out" "$names" <<'PY'
import collections
import json
import re
import sys

names = {}
for line in open(sys.argv[2], errors='replace'):
    m = re.match(r'\[func-size\]\s+(\d+)\t(\d+)\t(.*)$', line.rstrip('\n'))
    if m:
        names[int(m.group(2))] = '%s [%s B]' % (m.group(3), m.group(1))
imports = min(names)
profile = json.load(open(sys.argv[1]))
thread = profile['threads'][0]
strings = thread.get('stringArray') or profile['shared']['stringArray']
functions, frames, stacks = thread['funcTable']['name'], thread['frameTable']['func'], thread['stackTable']
alone, within, samples = collections.Counter(), collections.Counter(), 0
for stack in thread['samples']['stack']:
    samples += stack is not None
    seen = set()
    while stack is not None:
        said = strings[functions[frames[stacks['frame'][stack]]]]
        m = re.search(r'wasm function (\d+)', said)
        name = names.get(int(m.group(1)) + imports, said) if m else said
        if not seen:
            alone[name] += 1
        if name not in seen:
            within[name] += 1
            seen.add(name)
        stack = stacks['prefix'][stack]
print('samples', samples)
for name, count in alone.most_common(40):
    print('%5.1f%% alone %5.1f%% with what it calls  %s' % (100 * count / samples, 100 * within[name] / samples, name))
PY
