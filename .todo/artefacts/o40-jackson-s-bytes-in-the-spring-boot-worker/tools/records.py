# records.py BUILD.ERR KIND [NAME] [NTH] [LINES] [WIDTH]: the records the fold's experiments
# print (exp-r7.diff), the NTH (all: 0) whose function starts with NAME, each with what the
# walk was given and the first LINES walks that led there. KIND: first (a function's first
# walks, .fold.first), held (a call of a function held unreached), class (a slot read of any
# instance of a class, .fold.class-reads); no NAME lists the records
import sys
kind = {'first': '  first: ', 'held': '  held', 'class': '  class read: '}[sys.argv[2]]
name = sys.argv[3] if len(sys.argv) > 3 else None
nth, lines, width = (int(sys.argv[i]) if len(sys.argv) > i else d for i, d in ((4, 1), (5, 20), (6, 220)))
def short(line):
    for a, b in (('org.springframework.', 'o.s.'), ('java.util.', 'j.u.'), ('java.lang.', 'j.l.'),
                 ('tools.jackson.', 't.j.'), ('jakarta.servlet.', 'j.s.')):
        line = line.replace(a, b)
    return line.rstrip()[:width]
seen = shown = 0; on = False
for line in open(sys.argv[1], errors='replace'):
    if line.startswith(kind):
        if name is None:
            print(short(line)); continue
        hit = line.split(': ', 1)[1].startswith(name); seen += hit
        on = hit and nth in (0, seen); shown = 0
        if on: print(short(line))
    elif not line.startswith('    '): on = False
    elif on and shown < lines: shown += 1; print(short(line))
