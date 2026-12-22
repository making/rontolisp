# linecount.py IR...: of each IR dump, the lines of the members' text: the JDK's, a library's with no member run,
# a library's with a use ('u' in a method's or a field's flags), and the characters of each.
import sys, re
sys.setrecursionlimit(100000)
sys.path.insert(0, __import__('os').path.dirname(__import__('os').path.abspath(__file__)))
from sexp import read_all
for path in sys.argv[1:]:
    line = None
    for l in open(path, errors='replace'):
        if l.startswith('(DEFUN |%class-members%placed| '):
            line = l; break
    if line is None:
        print(path, 'no members text'); continue
    m = re.search(r'%JAVA-TEXT-LINE "((?:[^"\\]|\\.)*)" \(ASH \|%kind\| -8\) (\d+)\)', line)
    text = m.group(1).replace('\\"', '"').replace('\\\\', '\\'); n = int(m.group(2))
    width = ord(text[0]) - 48
    ends = []
    for i in range(n):
        v = 0
        for d in range(width):
            v = v * 64 + (ord(text[1 + i * width + d]) - 48)
        ends.append(v)
    body = text[1 + n * width:]
    start = 0; jdk = own = ran = 0; cj = co = cr = 0
    for e in ends:
        l = body[start:e]; start = e
        if not l: continue
        if l.startswith('~'):
            f = l.split('|')
            used = any(re.search(r' \d+d?u', ' ' + entry) for entry in (f[3] + ';' + f[4]).split(';'))
            if used: ran += 1; cr += len(l)
            else: own += 1; co += len(l)
        else:
            jdk += 1; cj += len(l)
    print(f'{path.split("/")[-2]:28s} places {n:5d} index {n*width:6d} ch | JDK {jdk:4d} lines {cj:7d} ch | own, none run {own:4d} lines {co:7d} ch | own, a member run {ran:4d} lines {cr:7d} ch')
