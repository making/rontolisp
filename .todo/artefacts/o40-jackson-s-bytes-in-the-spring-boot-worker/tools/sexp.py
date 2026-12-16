# sexp.py: a reader of the IR --dump-ir prints. Atoms are kept as strings: a symbol as its
# name (bars stripped), a string as ('str', text), a character as ('chr', text), a quoted
# form as ['QUOTE', form], a vector as ('vec', [items]). forms(path) yields each top-level
# form with the length of its text.
import re, sys

TOKEN = re.compile(r'''\s*(?:(\()|(\))|(')|(\#\()|("(?:[^"\\]|\\.)*")|(\#\\(?:[()\s'"|;]|[^\s()]+))|(`)|(,@?)|((?:[^\s()'"|]|\|(?:[^|\\]|\\.)*\|)+))''', re.S)


def symname(tok):
    out = []
    i = 0
    while i < len(tok):
        c = tok[i]
        if c == '|':
            pass
        elif c == '\\' and i + 1 < len(tok):
            i += 1
            out.append(tok[i])
        else:
            out.append(c)
        i += 1
    return ''.join(out)


def forms(path):
    text = open(path, encoding='utf-8', errors='replace').read()
    pos = 0
    stack = []
    start = 0
    while True:
        m = TOKEN.match(text, pos)
        if not m or m.end() == pos:
            break
        pos = m.end()
        lp, rp, q, vec, s, ch, bq, comma, atom = m.groups()
        if lp or vec:
            if not stack:
                start = m.start(1) if lp else m.start(4)
            stack.append(['#VEC' if vec else '#LIST'])
            continue
        if rp:
            items = stack.pop()
            kind = items[0]
            items = items[1:]
            val = ('vec', items) if kind == '#VEC' else items
            if add(stack, val):
                yield stack_top_take(stack), pos - start
            continue
        if q:
            if stack:
                stack[-1].append('#QUOTE')
            continue
        if bq or comma:
            continue
        if s is not None:
            val = ('str', s[1:-1])
        elif ch is not None:
            val = ('chr', ch[2:])
        else:
            val = symname(atom)
        if add(stack, val):
            yield stack_top_take(stack), pos - start


_done = []


def add(stack, val):
    if not stack:
        _done.append(val)
        return True
    top = stack[-1]
    while len(top) > 1 and top[-1] == '#QUOTE':
        top.pop()
        val = ['QUOTE', val]
    top.append(val)
    return False


def stack_top_take(stack):
    return _done.pop()


def walk(form):
    """Every list and atom of a form, depth first."""
    work = [form]
    while work:
        x = work.pop()
        yield x
        if isinstance(x, list):
            work.extend(x)
        elif isinstance(x, tuple) and x[0] == 'vec':
            work.extend(x[1])


if __name__ == '__main__':
    n = 0
    for form, size in forms(sys.argv[1]):
        n += 1
        if n < 3:
            print(size, str(form)[:300])
    print(n, 'forms')
