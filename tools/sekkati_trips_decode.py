#!/usr/bin/env python3
"""Decode the app's '📤 رحلاتي لـ Claude' text (SKT1) into the backup shape: {"trips":[{id,name,start,pts:[[t_ms,lat,lon,acc],...]}]}.
usage: python3 tools/sekkati_trips_decode.py pasted.txt > trips.json   (keep the output out of the public repo)"""
import json, sys
lines = [l.strip() for l in open(sys.argv[1], encoding="utf-8") if l.strip()]
assert lines and lines[0] == "SKT1", "not an SKT1 export"
trips = []
for l in lines[1:]:
    start, name, seg = l.split("|", 2)
    t = la = lo = 0; pts = []
    for i, s in enumerate(seg.split(";")):
        try:
            a, b, c = map(int, s.split(","))
        except ValueError:
            break                                   # a paste cut off mid-point
        if i == 0:
            t, la, lo = int(start), b, c
        else:
            t, la, lo = t + a, la + b, lo + c
        pts.append([t * 1000, la / 1e5, lo / 1e5, 5])
    trips.append({"id": int(start) * 1000, "name": name, "start": int(start) * 1000, "pts": pts})
json.dump({"trips": trips}, sys.stdout, ensure_ascii=False)
