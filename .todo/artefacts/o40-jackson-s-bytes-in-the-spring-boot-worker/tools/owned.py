# owned.py IR: the places whose line of %class-members' text is a library's class's (~),
# and per table function the IR characters of the arms testing only such places, of the
# kind tests of such places, and of everything else.
import sys, re, collections
ir = open(sys.argv[1], encoding='utf-8', errors='replace').read().split('\n')
defs = {}
for line in ir:
    m = re.match(r'\(DEFUN \|([^|]*)\|', line)
    if m:
        defs[m.group(1)] = line

def lisp_string(s, at):
    # the Lisp string literal starting at s[at] == '"'
    out = []; p = at + 1
    while s[p] != '"':
        if s[p] == '\\':
            p += 1
        out.append(s[p]); p += 1
    return ''.join(out), p + 1

members = defs['%class-members%placed']
k = members.index('%JAVA-TEXT-LINE "')
text, after = lisp_string(members, k + len('%JAVA-TEXT-LINE '))
count = int(re.match(r'\s*\(ASH \|%kind\| -8\) (\d+)', members[after:]).group(1))
width = ord(text[0]) - 48
def num(i):
    v = 0
    for c in text[1 + i * width: 1 + (i + 1) * width]:
        v = v * 64 + ord(c) - 48
    return v
lines_at = 1 + count * width
owned = set(); lines = {}
for place in range(1, count + 1):
    start = num(place - 2) if place > 1 else 0
    end = num(place - 1)
    if start < end:
        line = text[lines_at + start: lines_at + end]
        lines[place] = line
        if line.startswith('~'):
            owned.add(place)
print('text', len(text), 'count', count, 'lines', len(lines), 'owned', len(owned))
open(sys.argv[1] + '.owned', 'w').write('\n'.join(str(p) for p in sorted(owned)))
test_re = re.compile(r'\(EQL \|%kind\| (\d+)\)')
for name in sorted(defs):
    if not name.startswith('%class-') and not name.startswith('%jdk-') and not name.startswith('%method-'):
        continue
    d = defs[name]
    tests = [(m.start(), int(m.group(1)) >> 8) for m in test_re.finditer(d)]
    if not tests:
        continue
    o = sum(1 for _, p in tests if p in owned)
    print(f'{len(d):>8} {name:45} tests {len(tests):>5} owned-tests {o:>5}')
