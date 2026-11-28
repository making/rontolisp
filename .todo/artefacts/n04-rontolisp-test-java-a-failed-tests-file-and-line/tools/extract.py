# Writes a standalone case of java-spec.yaml into a directory: its file, its further
# files, and case.json with the rest (tests, stdout, status). Only the case's own lines
# are parsed: from its "  - name:" line to the next one.
import json
import os
import sys

import yaml

spec_path, name, out = sys.argv[1], sys.argv[2], sys.argv[3]
with open(spec_path, encoding="utf-8") as f:
    lines = f.read().split("\n")
start = next(i for i, line in enumerate(lines) if line == "  - name: " + name)
end = start + 1
while end < len(lines) and not lines[end].startswith("  - name: ") and not (lines[end] and not lines[end].startswith(" ")):
    end += 1
case = yaml.safe_load("\n".join(lines[start:end]))[0]
files = dict(case.get("files") or {})
files[case["file"]] = case["source"]
for path, text in files.items():
    target = os.path.join(out, path)
    os.makedirs(os.path.dirname(target), exist_ok=True)
    with open(target, "w", encoding="utf-8") as f:
        f.write(text)
rest = {k: v for k, v in case.items() if k not in ("files", "source")}
rest["further"] = [k for k in (case.get("files") or {}) if k.endswith(".java")]
with open(os.path.join(out, "case.json"), "w", encoding="utf-8") as f:
    json.dump(rest, f, indent=1)
with open(os.path.join(out, "expected.stdout"), "w", encoding="utf-8") as f:
    f.write(case["stdout"])
print(case["file"], sorted(files), "lines", start + 1, end)
