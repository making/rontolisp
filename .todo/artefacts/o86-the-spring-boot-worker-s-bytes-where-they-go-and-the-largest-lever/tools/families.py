# families.py BUILD.ERR [PATTERN]: the reflection tables' functions by family, from the [func-size] lines
# ([func-size] BYTES<TAB>INDEX<TAB>NAME); with PATTERN, every function whose name matches the regex.
import sys, re, collections
fam = collections.Counter(); cnt = collections.Counter()
pattern = re.compile(sys.argv[2]) if len(sys.argv) > 2 else None
for line in open(sys.argv[1], errors='replace'):
    if not line.startswith('[func-size] '):
        continue
    p = line.rstrip('\n')[len('[func-size] '):].split('\t')
    if len(p) < 3 or not p[0].isdigit():
        continue
    size = int(p[0]); name = p[2]
    if pattern is not None:
        if pattern.search(name):
            print(f'{size:>8,} {p[1]:>6} {name[:150]}')
            fam['matched'] += size; cnt['matched'] += 1
        continue
    if (name.startswith('%class-') or name.startswith('%jdk-') or name.startswith('%method-') or name.startswith('%own-')
            or '$Annotations' in name or '$Members' in name or name.startswith('%array-of') or name.startswith('%declared')):
        key = re.sub(r'%a\d+$', '%aN', name)
        key = re.sub(r'%\d+$', '%N', key)
        key = re.sub(r'%\d+%aN', '%N%aN', key)
        if '$Annotations' in name: key = '$Annotations'
        elif '$Members' in name: key = '$Members'
        key = re.sub(r'_lambda_\d+', '_lambda_N', key)
        fam[key] += size; cnt[key] += 1
for k, v in fam.most_common(80):
    print(f'{v:>9,} {cnt[k]:>5} {k}')
print(sum(fam.values()), sum(cnt.values()))
