# reach.py REACHED [REGEX]: of a -Drontolisp.startup-image.fold.reached file, the lines of the functions whose names
# match REGEX: R/-, contexts, walks, name, first reacher.
import sys, re
pat = re.compile(sys.argv[2]) if len(sys.argv) > 2 else None
for line in open(sys.argv[1], errors='replace'):
    line = line.rstrip('\n')
    if line.startswith('C '):
        continue
    parts = line.split(' ', 3)
    if len(parts) < 4: continue
    name = parts[3].split('\t')[0]
    if pat is None or pat.search(name):
        print(line[:260])
