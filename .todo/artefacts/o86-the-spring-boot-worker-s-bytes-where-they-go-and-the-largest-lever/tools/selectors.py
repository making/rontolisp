#!/usr/bin/env python3
"""selectors.py FUNC.wat...: a dispatcher's br_table labels by what their arm is -- a call (a callable of the
dispatcher's own arity), a wrong-count report (a local set and a branch out), another table (a page), nothing
(the default) -- and what the tables would be with the reports the default: per table, the fewer bytes of the
table over the span of its calls' labels and a chain of 8 B an id."""
import sys, re
def leb(n):
    c = 1
    while n >= 128:
        n >>= 7; c += 1
    return c
tot = {'call': 0, 'report': 0, 'page': 0, 'default': 0, 'other': 0}
bytes_now = 0; bytes_own = 0; tables = 0
for path in sys.argv[1:]:
    lines = [re.sub(r' \(;@\d+;\)', '', l.strip()) for l in open(path)]
    lines = [re.sub(r' ;; label = @\d+', '', l) for l in lines]
    # block structure
    stack = []; parent = {}; match = {}; opener_of_end = {}
    for i, l in enumerate(lines):
        op = l.split(' ')[0]
        if op in ('block', 'loop', 'if', 'try_table'):
            parent[i] = stack[-1] if stack else -1
            stack.append(i)
        elif op == 'end' and stack:
            o = stack.pop(); match[o] = i; opener_of_end[i] = o
            parent[i] = stack[-1] if stack else -1
        else:
            parent[i] = stack[-1] if stack else -1
    def target(i, label):
        b = parent[i]
        for _ in range(label):
            if b < 0: return -1
            b = parent[b]
        return b
    def arm(block):
        # the instructions behind the block's end up to the next end at that level
        if block < 0 or block not in match: return []
        out = []; i = match[block] + 1; depth = 0
        while i < len(lines):
            op = lines[i].split(' ')[0]
            if op in ('block', 'loop', 'if', 'try_table'): depth += 1
            elif op == 'end':
                if depth == 0: break
                depth -= 1
            out.append(lines[i]); i += 1
        return out
    kind_cache = {}
    def kind(block):
        if block in kind_cache: return kind_cache[block]
        a = arm(block)
        ops = [x.split(' ')[0] for x in a]
        if not a or ops == ['unreachable']: k = 'default'
        elif 'br_table' in ops or 'br_if' in ops: k = 'page'
        elif 'return_call' in ops or 'call' in ops or 'return' in ops or 'throw' in ops: k = 'call'
        elif ops[-1] == 'br' and 'local.set' in ops: k = 'report'
        else: k = 'other'
        kind_cache[block] = k
        return k
    for i, l in enumerate(lines):
        if not l.startswith('br_table'): continue
        labels = [int(x) for x in l.split()[1:]]
        tables += 1
        now = 1 + leb(len(labels) - 1) + sum(leb(x) for x in labels)
        bytes_now += now
        kinds = [kind(target(i, x)) for x in labels[:-1]]
        for k in kinds: tot[k] += 1
        own = [j for j, k in enumerate(kinds) if k in ('call', 'page', 'other')]
        if not own:
            own_bytes = 0
        else:
            span = own[-1] - own[0] + 1
            table = 1 + leb(span) + sum(leb(labels[j]) for j in range(own[0], own[-1] + 1)) + 4
            chain = 8 * len(own) + 2
            own_bytes = min(table, chain)
        bytes_own += own_bytes
print('tables', tables, 'labels by their arm', tot)
print('table bytes now', bytes_now, 'with the reports the default', bytes_own, 'less', bytes_now - bytes_own)
