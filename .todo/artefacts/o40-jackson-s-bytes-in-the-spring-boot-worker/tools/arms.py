# arms.py IR OWNED FUNC...: splits each FUNC's body into its top-level arms
# (IF (EQL |%kind| K) BODY REST) / (IF (LET ((|__cond| ...)) ...) BODY REST) and sums the
# characters of the arms whose tests name owned places only, others, and the tests.
import sys, re
ir = open(sys.argv[1], encoding='utf-8', errors='replace').read().split('\n')
owned = set(int(x) for x in open(sys.argv[2]).read().split())
defs = {}
for line in ir:
    m = re.match(r'\(DEFUN \|([^|]*)\|', line)
    if m:
        defs[m.group(1)] = line

def skip(s, p):
    # end of the form starting at s[p]
    if s[p] == '(':
        depth = 0
        while True:
            c = s[p]
            if c == '"':
                p += 1
                while s[p] != '"':
                    if s[p] == '\\': p += 1
                    p += 1
            elif c == '|':
                p += 1
                while s[p] != '|': p += 1
            elif c == '(':
                depth += 1
            elif c == ')':
                depth -= 1
                if depth == 0:
                    return p + 1
            p += 1
    elif s[p] == '"':
        p += 1
        while s[p] != '"':
            if s[p] == '\\': p += 1
            p += 1
        return p + 1
    elif s[p] == '|':
        p += 1
        while s[p] != '|': p += 1
        return p + 1
    else:
        while p < len(s) and s[p] not in ' ()': p += 1
        return p

test_re = re.compile(r'\(EQL \|%kind\| (\d+)\)')
for name in sys.argv[3:]:
    d = defs[name]
    # the body: after the parameter list
    p = d.index(')', d.index('(', len('(DEFUN |' + name + '| '))) + 2
    own_chars = other_chars = test_chars = 0
    own_arms = other_arms = 0
    while d.startswith('(IF ', p):
        q = p + 4
        t_end = skip(d, q)
        test = d[q:t_end]
        b_start = t_end + 1
        b_end = skip(d, b_start)
        body = d[b_start:b_end]
        places = [int(x) >> 8 for x in test_re.findall(test)]
        if places and all(pl in owned for pl in places):
            own_chars += len(body) + len(test); own_arms += 1
        else:
            other_chars += len(body); other_arms += 1
            test_chars += len(test)
        p = b_end + 1
    print(f'{name:40} owned arms {own_arms:>4} chars {own_chars:>7} | other arms {other_arms:>4} body {other_chars:>7} tests {test_chars:>6} | rest {len(d) - p:>7}')
