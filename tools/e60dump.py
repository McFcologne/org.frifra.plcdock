#!/usr/bin/env python3
"""Dumps the structure of an easySoft .e60 project (see ../docs/reference/E60-FORMAT.md).

Usage: e60dump.py project.e60 [--ops]
  default: chains, partners, own NetId (heuristic), marker labels per device
  --ops:   every operand record (type, number, partner NetId, label of the next record)
"""
import collections
import struct
import sys

MARK = b'\xff\xfe\xff'
TYPES = {1: 'I', 3: 'Q', 6: 'M', 144: 'D', 155: 'SN', 156: 'RN'}  # verified; the others are unknown


def chain(d, p):
    recs = []
    while p + 4 <= len(d) and d[p:p + 3] == MARK:
        n = d[p + 3]
        e = p + 4 + 2 * n
        if e + 44 > len(d):
            break
        text = d[p + 4:e].decode('utf-16le', 'replace')
        recs.append((text, struct.unpack('<11I', d[e:e + 44])))
        p = e + 44
    return recs, p


def chains(d):
    p, out = d.find(MARK, 0), []
    while 0 <= p < len(d):
        recs, end = chain(d, p)
        if len(recs) > 200:
            out.append((p, recs))
            p = end
        else:
            p = d.find(MARK, p + 1)
    return out


def main():
    d = open(sys.argv[1], 'rb').read()
    cs = chains(d)
    partners = [{dw[6] for t, dw in r if dw[7] in (155, 156) and not t} for _, r in cs]
    allp = set().union(*partners) if partners else set()
    for k, (off, recs) in enumerate(cs):
        own = sorted(allp - partners[k])
        print(f'chain {k}: offset {off}, {len(recs)} records, partners {sorted(partners[k])}, '
              f'own NetId {own[0] if len(own) == 1 else "?"}')
        found = collections.defaultdict(collections.Counter)
        for i, (t, dw) in enumerate(recs[:-1]):
            if t or not dw[7]:
                continue
            label = recs[i + 1][0].strip()
            if '--ops' in sys.argv:
                print(f'  rec {i:4} slot {i % 10} type {dw[7]:3} ({TYPES.get(dw[7], "?")}) '
                      f'partner {dw[6]} nr {dw[8]:3} label {label!r}')
            elif dw[7] == 6 and dw[8] > 0 and label:
                found[dw[8]][label] += 1
        for n in sorted(found):
            print(f'  M{n:02}', found[n].most_common(1)[0][0])


if __name__ == '__main__':
    main()
