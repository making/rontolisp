#!/usr/bin/env python3
"""dumpfn.py: read `wasm-tools dump MODULE` into functions, each a list of (mnemonic, operands, bytes).

functions(path) yields (index, size, [(mn, ops, nbytes), ...]); the size prefix and the locals'
declarations are rows too ('(size)', '(locals)').
"""
import re

LINE = re.compile(r'^\s*(0x[0-9a-f]+) \| ((?:[0-9a-f]{2} ?)+)\s*\| ?(.*)$')
CONT = re.compile(r'^\s+\| ((?:[0-9a-f]{2} ?)+)\s*$')
FUNC = re.compile(r'^=+ func (\d+) =+')


def functions(path):
    in_code = False
    cur = None
    index = None
    rows = []
    with open(path, encoding='utf-8', errors='replace') as f:
        for line in f:
            if not in_code:
                if line.rstrip().endswith('| code section'):
                    in_code = True
                continue
            m = FUNC.match(line)
            if m:
                if cur is not None:
                    rows.append(cur)
                    cur = None
                if index is not None:
                    yield index, sum(r[2] for r in rows), rows
                index = int(m.group(1))
                rows = []
                continue
            m = LINE.match(line)
            if m:
                if cur is not None:
                    rows.append(cur)
                text = m.group(3).strip()
                n = len(m.group(2).split())
                if index is None:
                    cur = None
                    continue
                if text.startswith('size of function'):
                    cur = ['(size)', '', n]
                elif 'local blocks' in text or 'locals of type' in text:
                    cur = ['(locals)', text, n]
                elif text.endswith('| data section') or text.endswith('section') and not text.split(' ')[0].islower():
                    cur = None
                    if index is not None:
                        yield index, sum(r[2] for r in rows), rows
                        index = None
                    in_code = False
                else:
                    parts = text.split(' ', 1)
                    cur = [parts[0], parts[1] if len(parts) > 1 else '', n]
                continue
            m = CONT.match(line)
            if m and cur is not None:
                cur[2] += len(m.group(1).split())
                continue
            if line.strip() and not line.startswith(' ') and cur is not None:
                # another section starts
                rows.append(cur)
                cur = None
                if index is not None:
                    yield index, sum(r[2] for r in rows), rows
                    index = None
                in_code = False
    if cur is not None:
        rows.append(cur)
    if index is not None:
        yield index, sum(r[2] for r in rows), rows
