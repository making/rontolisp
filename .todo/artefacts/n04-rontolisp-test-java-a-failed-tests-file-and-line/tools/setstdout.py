# setstdout.py SPEC NAME FILE: the stdout block of the standalone case NAME of SPEC made
# FILE's text (a literal block, six spaces in, an empty line left empty).
import sys

spec_path, name, file = sys.argv[1], sys.argv[2], sys.argv[3]
with open(spec_path, encoding="utf-8") as f:
    lines = f.read().split("\n")
start = next(i for i, line in enumerate(lines) if line == "  - name: " + name)
at = next(i for i in range(start + 1, len(lines)) if lines[i] == "    stdout: |")
end = at + 1
while end < len(lines) and (lines[end] == "" or lines[end].startswith("      ")):
    end += 1
# the empty lines between the block and what follows stay outside it
while end > at + 1 and lines[end - 1] == "":
    end -= 1
text = open(file, encoding="utf-8").read()
assert text.endswith("\n")
block = ["      " + line if line else "" for line in text[:-1].split("\n")]
lines[at + 1:end] = block
with open(spec_path, "w", encoding="utf-8") as f:
    f.write("\n".join(lines))
print(name, "block", at + 2, "..", end, "->", len(block), "lines")
