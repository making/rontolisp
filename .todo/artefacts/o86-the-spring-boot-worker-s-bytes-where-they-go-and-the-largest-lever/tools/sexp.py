# A reader of the IR dump's forms: lists, strings, symbols (|..| kept whole), quote.
import sys
def read_all(text):
    pos = 0
    n = len(text)
    out = []
    def skip():
        nonlocal pos
        while pos < n and text[pos] in ' \t\r\n':
            pos += 1
    def read():
        nonlocal pos
        skip()
        c = text[pos]
        if c == '(':
            pos += 1
            items = []
            while True:
                skip()
                if text[pos] == ')':
                    pos += 1
                    return items
                items.append(read())
        if c == "'":
            pos += 1
            return ['QUOTE', read()]
        if c == '"':
            pos += 1
            buf = []
            while text[pos] != '"':
                if text[pos] == '\\':
                    pos += 1
                buf.append(text[pos])
                pos += 1
            pos += 1
            return ('str', ''.join(buf))
        if c == '#' and text[pos + 1] == "'":
            pos += 2
            return ['FUNCTION', read()]
        start = pos
        while pos < n and text[pos] not in ' \t\r\n()':
            if text[pos] == '|':
                pos += 1
                while text[pos] != '|':
                    pos += 1
            pos += 1
        return text[start:pos]
    while True:
        skip()
        if pos >= n:
            return out
        out.append(read())
