#!/usr/bin/env python3
"""live.py IMAGE LO RECORDS_ADDR RECORDS_LEN NEW_ADDRS DECODER_TABLE_ADDR DECODER_TABLE_LEN
Which layout records an instance can have: a struct.new of its address in the code, or an
entry of the start-up decoder's table."""
import sys, struct, collections
img = open(sys.argv[1], 'rb').read()
lo = int(sys.argv[2]); ra = int(sys.argv[3]); rl = int(sys.argv[4])
new = set(int(l.split()[0]) for l in open(sys.argv[5]))
da = int(sys.argv[6]); dl = int(sys.argv[7])
dec = set(struct.unpack_from('<I', img, da - lo + i)[0] & 0xFFFFFF for i in range(0, dl, 4))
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
live = [r for r in recs if r[0] in new or r[0] in dec]
dead = [r for r in recs if not (r[0] in new or r[0] in dec)]
print('records', len(recs), 'made by a struct.new', sum(1 for r in recs if r[0] in new), 'in the decoder table', sum(1 for r in recs if r[0] in dec), 'either', len(live), 'neither', len(dead))
print('decoder-only', sum(1 for r in recs if r[0] in dec and r[0] not in new))
print('bytes of records: live', sum(12 + 4 * r[4] for r in live), 'dead', sum(12 + 4 * r[4] for r in dead))
print('slot words: live', sum(r[4] for r in live), 'dead', sum(r[4] for r in dead))
print('tag bytes: live', sum(r[3] for r in live), 'dead', sum(r[3] for r in dead))
live_words = set(w for r in live for w in r[7])
dead_only = set(w for r in dead for w in r[7]) - live_words
print('slot names only dead records cite', len(dead_only), 'their bytes', sum(w & 0xff for w in dead_only))
print('distinct slot names of live records', len(live_words), 'their bytes', sum(w & 0xff for w in live_words))
with open(sys.argv[1] + '.dead.tsv', 'w') as out:
    for r in dead:
        out.write('%d\t%d\t%d\t%s\t%s\n' % (r[0], r[1], r[4], text(r[5], r[3]), ' '.join(text(w >> 8, w & 0xff) for w in r[7])))
with open(sys.argv[1] + '.deadspans.txt', 'w') as out:
    for r in dead:
        out.write('%d %d\n' % (r[0] - lo, 12 + 4 * r[4]))
