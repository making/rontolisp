# estimate.py NAMES BASE.reached ENTERED.tsv REACHED...: for each reached file of the fold
# (.fold.reached), the bytes of the functions the base's fold reached and this one did not
# (NAMES of cover.py: the base module's functions, a closure's with its function's; whole
# functions, not their arms), Jackson's of them, and how many functions the requests enter
# (cover.mjs) it leaves unreached: more than the base's, and the fold is no bound
import sys, collections
def own(n):
    while n.startswith('_lambda_') and ' in ' in n: n = n.split(' in ', 1)[1]
    return n
def reached(f):
    return {l.rstrip('\n').split(' ', 3)[3].split('\t')[0] for l in open(f, errors='replace') if l[0] == 'R'}
sizes = collections.Counter()
for l in open(sys.argv[1], errors='replace'):
    _, size, n = l.rstrip('\n').split('\t'); sizes[own(n)] += int(size)
base = reached(sys.argv[2])
entered = {own(l.rstrip('\n').split('\t')[2]) for l in open(sys.argv[3], errors='replace')} & base
for f in sys.argv[4:]:
    r = reached(f); lost = base - r
    jackson = sum(sizes[n] for n in lost if n.startswith(('tools.jackson.', 'com.fasterxml.')))
    print(f'{f}: {len(r)} reached, {len(lost)} fewer, {sum(sizes[n] for n in lost)} B fewer '
          f'(Jackson {jackson}); {len(entered - r)} entered by a request and unreached')
