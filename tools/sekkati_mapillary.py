"""Build sekkati/eg-mly.json from Mapillary map features (traffic lights, bump and uneven-road signs) seen in street photos.
OSM has few traffic signals in Egypt (~350), so this fills the gaps where Mapillary has coverage.

Needs a free Mapillary client token in the MAPILLARY_TOKEN secret (mapillary.com/dashboard/developers). Without it, it exits quietly.
Reads the z14 vector tiles of the map-feature layers for the regions below.
Format like eg-pois.json: {"at", "src", "p": [[lat, lon, kind, 0, null], ...]}, kind s=signal, b=bump, x=broken road.
Data © Mapillary contributors (CC BY-SA)."""
import json, math, os, re, sys, time, urllib.request
from concurrent.futures import ThreadPoolExecutor

import mapbox_vector_tile

TOKEN = os.environ.get("MAPILLARY_TOKEN", "").strip()
Z = 14
# (south, west, north, east): Greater Cairo with New Cairo, the 10th of Ramadan and October; Alexandria; the canal cities;
# the Cairo-Alex desert road and the delta between them.
REGIONS = [(29.75, 30.80, 30.45, 31.95), (30.90, 29.60, 31.35, 30.20), (29.90, 32.20, 31.30, 32.60), (30.45, 30.10, 31.00, 31.40)]
LAYERS = {"mly_map_feature_point": "point", "mly_map_feature_traffic_sign": "traffic_sign"}


def kind(v):
    if v.startswith("object--traffic-light--general") or v == "object--traffic-light--other":
        return "s"
    if re.search(r"bump|hump", v):
        return "b"
    if re.search(r"uneven-road|rough-road|road-damage|pothole", v):
        return "x"
    return None


def tiles(s, w, n, e):
    f = lambda lon: int((lon + 180) / 360 * 2 ** Z)
    g = lambda lat: int((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * 2 ** Z)
    for x in range(f(w), f(e) + 1):
        for y in range(g(n), g(s) + 1):
            yield x, y


def ll(tx, ty, px, py, ext):
    n = 2 ** Z
    lon = (tx + px / ext) / n * 360 - 180
    lat = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * (ty + py / ext) / n))))
    return lat, lon


def fetch(args):
    layer, x, y = args
    url = "https://tiles.mapillary.com/maps/vtp/%s/2/%d/%d/%d?access_token=%s" % (layer, Z, x, y, TOKEN)
    for i in range(3):
        try:
            with urllib.request.urlopen(url, timeout=30) as r:
                data = r.read()
            if not data:
                return []
            d = mapbox_vector_tile.decode(data, default_options={"y_coord_down": True})
            out = []
            for f in d.get(LAYERS[layer], {}).get("features", []):
                k = kind(str(f.get("properties", {}).get("value", "")))
                if k and f["geometry"]["type"] == "Point":
                    px, py = f["geometry"]["coordinates"]
                    lat, lon = ll(x, y, px, py, d[LAYERS[layer]].get("extent", 4096))
                    out.append((lat, lon, k))
            return out
        except urllib.error.HTTPError as e:
            if e.code in (401, 403):
                print("Mapillary refused the token (%d)" % e.code)
                sys.exit(1)
            if e.code == 404:
                return []
            time.sleep(3 * (i + 1))
        except Exception:
            time.sleep(3 * (i + 1))
    return []


def main():
    if not TOKEN:
        print("no MAPILLARY_TOKEN secret; skipping")
        return
    jobs = sorted({(l, x, y) for l in LAYERS for r in REGIONS for x, y in tiles(*r)})
    print("tiles", len(jobs))
    pts = []
    with ThreadPoolExecutor(8) as ex:
        for res in ex.map(fetch, jobs):
            pts += res
    out, seen, cnt = [], set(), {"s": 0, "b": 0, "x": 0}
    for lat, lon, k in sorted(pts):
        key = (k, round(lat / 0.0004), round(lon / 0.0004))
        if key in seen:
            continue
        seen.add(key)
        cnt[k] += 1
        out.append([round(lat, 5), round(lon, 5), k, 0, None])
    print("signals %(s)d, bumps %(b)d, broken road %(x)d" % cnt)
    if not out:
        print("nothing found; keeping the old file")
        return
    json.dump({"at": int(time.time() * 1000), "src": "© Mapillary contributors (CC BY-SA)", "p": out},
              open("sekkati/eg-mly.json", "w"), separators=(",", ":"))


if __name__ == "__main__":
    main()
