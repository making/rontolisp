#!/usr/bin/env python3
"""records.py IMAGE LO RECORDS_ADDR RECORDS_LEN CONSTS [DECODER_TABLE_ADDR DECODER_TABLE_LEN]
The PACKED layout records of an image: what they hold, and which an instance can have
(an i32.const of its address in the code, an entry of the start-up decoder's table)."""
import sys, struct, collections
img = open(sys.argv[1], 'rb').read()
lo = int(sys.argv[2]); ra = int(sys.argv[3]); rl = int(sys.argv[4])
consts = {}
for line in open(sys.argv[5]):
    k, c = line.split()
    consts[int(k)] = int(c)
dec = set()
if len(sys.argv) > 7:
    da = int(sys.argv[6]); dl = int(sys.argv[7])
    for i in range(0, dl, 4):
        dec.add(struct.unpack_from("<I", img, da - lo + i)[0] & 0xFFFFFF)
def text(off, n):
    return img[off - lo: off - lo + n].decode('utf-8', 'replace')
at = ra
recs = []
while at < ra + rl:
    kind, nlen, tlen, slots = img[at - lo: at - lo + 4]
    toff, noff = struct.unpack_from('<II', img, at - lo + 4)
    words = struct.unpack_from('<%dI' % slots, img, at - lo + 12)
    recs.append((at, kind, nlen, tlen, slots, toff, noff, words))
    at += 12 + 4 * slots
print('records', len(recs), 'slot words', sum(r[4] for r in recs), 'bytes', rl)
kinds = collections.Counter(r[1] for r in recs)
print('kinds', dict(kinds))
print('name is the tag tail:', sum(1 for r in recs if r[6] == r[5] + r[3] - r[2]))
mono = sum(1 for a, b in zip(recs, recs[1:]) if b[5] > a[5])
print('tag offsets ascending pairs', mono, 'of', len(recs) - 1)
follow = sum(1 for a, b in zip(recs, recs[1:]) if b[5] == a[5] + a[3])
print('tag follows the tag before exactly', follow)
allw = [w for r in recs for w in r[7]]
dw = collections.Counter(allw)
print('distinct slot words', len(dw), 'singletons', sum(1 for v in dw.values() if v == 1))
print('slot name bytes (distinct)', sum(w & 0xff for w in dw), 'tag bytes', sum(r[3] for r in recs))
# liveness
cited = [r for r in recs if r[0] in consts]
indec = [r for r in recs if r[0] in dec]
live = [r for r in recs if r[0] in consts or r[0] in dec]
dead = [r for r in recs if not (r[0] in consts or r[0] in dec)]
print('cited by an i32.const', len(cited), 'in the decoder table', len(indec), 'either', len(live), 'neither', len(dead))
print('bytes of records neither', sum(12 + 4 * r[4] for r in dead), 'slot words', sum(r[4] for r in dead))
print('bytes of records either', sum(12 + 4 * r[4] for r in live))
# slots histogram
h = collections.Counter(min(r[4], 20) for r in recs)
print('slots histogram', sorted(h.items()))
# write a list
with open(sys.argv[1] + '.records.tsv', 'w') as out:
    for r in recs:
        out.write('%d\t%d\t%d\t%d\t%s\t%s\t%s\n' % (r[0], r[1], r[4], consts.get(r[0], 0), 'D' if r[0] in dec else '-', text(r[5], r[3]), ' '.join(text(w >> 8, w & 0xff) for w in r[7])))
# dead texts: tag bytes of dead records
print('tag bytes of dead records', sum(r[3] for r in dead))
live_words = set(w for r in live for w in r[7])
dead_only = set(w for r in dead for w in r[7]) - live_words
print('slot words only dead records cite', len(dead_only), 'their name bytes', sum(w & 0xff for w in dead_only))
