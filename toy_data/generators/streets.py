"""Street data for the Meeple Z toy month: downloads OpenFreeMap's zoom-14 tiles covering
Philadelphia (cached in ./tiles), decodes them, and builds walking and driving graphs.

Only map tiles are requested (the same service the app uses); no places or routes leave
this computer.
"""

import gzip
import json
import math
import pathlib
import time
import urllib.request

HERE = pathlib.Path(__file__).resolve().parent
TILES = HERE / "tiles"
AREA = pathlib.Path(r"C:\users\kiyos\AndroidStudioProjects\wanderlog\app\src\main\assets\areas\philadelphia.geojson")
Z = 14
EXTENT = 4096


# ---------- tiles ----------

def tile_url():
    request = urllib.request.Request("https://tiles.openfreemap.org/planet", headers={"User-Agent": "WanderLog"})
    with urllib.request.urlopen(request) as r:
        return json.load(r)["tiles"][0]


def lonlat_to_tile(lon, lat):
    n = 2 ** Z
    x = (lon + 180) / 360 * n
    y = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * n
    return x, y


def city_bbox():
    geo = json.loads(AREA.read_text("utf-8"))["features"][0]["geometry"]
    rings = geo["coordinates"] if geo["type"] == "Polygon" else [p[0] for p in geo["coordinates"]]
    pts = [p for ring in rings for p in ring]
    return min(p[0] for p in pts), min(p[1] for p in pts), max(p[0] for p in pts), max(p[1] for p in pts)


def download():
    TILES.mkdir(exist_ok=True)
    west, south, east, north = city_bbox()
    x0, y0 = lonlat_to_tile(west, north)
    x1, y1 = lonlat_to_tile(east, south)
    url = None
    for x in range(int(x0), int(x1) + 1):
        for y in range(int(y0), int(y1) + 1):
            path = TILES / f"{x}_{y}.pbf"
            if path.exists():
                continue
            url = url or tile_url()
            request = urllib.request.Request(url.format(z=Z, x=x, y=y), headers={"User-Agent": "WanderLog"})
            with urllib.request.urlopen(request) as r:
                data = r.read()
            if data[:2] == b"\x1f\x8b":
                data = gzip.decompress(data)
            path.write_bytes(data)
            time.sleep(0.05)
    return sorted(TILES.glob("*.pbf"))


# ---------- vector tile decoding (protobuf, by hand) ----------

def _varint(buf, i):
    shift = result = 0
    while True:
        b = buf[i]
        i += 1
        result |= (b & 0x7F) << shift
        if b < 0x80:
            return result, i
        shift += 7


def _fields(buf):
    """Yields (field number, wire type, value) for one protobuf message."""
    i, n = 0, len(buf)
    while i < n:
        key, i = _varint(buf, i)
        field, wire = key >> 3, key & 7
        if wire == 0:
            value, i = _varint(buf, i)
        elif wire == 2:
            length, i = _varint(buf, i)
            value = buf[i:i + length]
            i += length
        elif wire == 1:
            value = buf[i:i + 8]
            i += 8
        elif wire == 5:
            value = buf[i:i + 4]
            i += 4
        else:
            raise ValueError("unknown wire type")
        yield field, wire, value


def _packed(buf):
    out, i = [], 0
    while i < len(buf):
        v, i = _varint(buf, i)
        out.append(v)
    return out


def _zigzag(v):
    return (v >> 1) ^ -(v & 1)


def _value(buf):
    import struct
    for field, wire, v in _fields(buf):
        if field == 1:
            return bytes(v).decode("utf-8")
        if field == 2:
            return struct.unpack("<f", v)[0]
        if field == 3:
            return struct.unpack("<d", v)[0]
        if field in (4, 5):
            return v
        if field == 6:
            return _zigzag(v)
        if field == 7:
            return bool(v)
    return None


def _geometry(commands):
    """Lines (lists of (x, y)) from geometry commands, in tile units."""
    lines, current, x, y, i = [], None, 0, 0, 0
    while i < len(commands):
        cmd, count = commands[i] & 7, commands[i] >> 3
        i += 1
        if cmd in (1, 2):
            for _ in range(count):
                x += _zigzag(commands[i])
                y += _zigzag(commands[i + 1])
                i += 2
                if cmd == 1:
                    current = [(x, y)]
                    lines.append(current)
                else:
                    current.append((x, y))
        elif cmd == 7 and current:
            current.append(current[0])
    return lines


def decode(path, wanted):
    """{layer name: [(properties, geometry type, lines in global units)]} for one tile."""
    tx, ty = map(int, path.stem.split("_"))
    out = {}
    for field, _, layer_buf in _fields(path.read_bytes()):
        if field != 3:
            continue
        name, features, keys, values = None, [], [], []
        for f, _, v in _fields(layer_buf):
            if f == 1:
                name = bytes(v).decode()
            elif f == 2:
                features.append(v)
            elif f == 3:
                keys.append(bytes(v).decode())
            elif f == 4:
                values.append(_value(v))
        if name not in wanted:
            continue
        items = out.setdefault(name, [])
        for feature_buf in features:
            tags, gtype, geom = [], 0, []
            for f, _, v in _fields(feature_buf):
                if f == 2:
                    tags = _packed(v)
                elif f == 3:
                    gtype = v
                elif f == 4:
                    geom = _packed(v)
            props = {keys[tags[k]]: values[tags[k + 1]] for k in range(0, len(tags), 2)}
            lines = [[(tx * EXTENT + x, ty * EXTENT + y) for x, y in line] for line in _geometry(geom)]
            items.append((props, gtype, lines))
    return out


def to_lonlat(gx, gy):
    n = 2 ** Z * EXTENT
    lon = gx / n * 360 - 180
    lat = math.degrees(math.atan(math.sinh(math.pi * (1 - 2 * gy / n))))
    return lon, lat


def from_lonlat(lon, lat):
    x, y = lonlat_to_tile(lon, lat)
    return x * EXTENT, y * EXTENT


# ---------- graphs ----------

WALK_CLASSES = {"trunk", "primary", "secondary", "tertiary", "minor", "service", "path", "pedestrian", "track"}
DRIVE_SPEED = {"motorway": 24.0, "trunk": 15.0, "primary": 11.0, "secondary": 10.0, "tertiary": 9.0,
               "minor": 7.0, "service": 3.5}
SNAP = 4  # tile units (about 2 m): joins the same street point seen from two tiles


def load(paths):
    roads, names, pois = [], [], []
    for path in paths:
        layers = decode(path, {"transportation", "transportation_name", "poi"})
        for props, gtype, lines in layers.get("transportation", []):
            if gtype == 2:
                roads.extend((props, line) for line in lines)
        for props, gtype, lines in layers.get("transportation_name", []):
            if gtype == 2 and props.get("name"):
                names.extend((props, line) for line in lines)
        for props, gtype, lines in layers.get("poi", []):
            if gtype == 1 and props.get("name"):
                for line in lines:
                    pois.append((props, line[0]))
    return roads, names, pois


class Graph:
    def __init__(self):
        self.adj = {}  # node -> list of (node, meters, seconds, class)

    def add(self, a, b, meters, seconds, cls):
        self.adj.setdefault(a, []).append((b, meters, seconds, cls))
        self.adj.setdefault(b, self.adj.get(b, []))


def meters_per_unit(gy):
    lon, lat = to_lonlat(0, gy)
    return 40075016.7 * math.cos(math.radians(lat)) / (2 ** Z * EXTENT)


def build(roads):
    walk, drive = Graph(), Graph()
    snap = {}

    def node(p):
        key = (round(p[0] / SNAP), round(p[1] / SNAP))
        return snap.setdefault(key, key)

    for props, line in roads:
        cls = props.get("class")
        if props.get("brunnel") == "tunnel" and cls in ("path", "pedestrian"):
            continue
        oneway = props.get("oneway", 0)
        ramp = props.get("ramp", 0)
        for a, b in zip(line, line[1:]):
            na, nb = node(a), node(b)
            if na == nb:
                continue
            m = math.hypot(a[0] - b[0], a[1] - b[1]) * meters_per_unit(a[1])
            if cls in WALK_CLASSES and not (ramp and cls in ("trunk",)):
                walk.add(na, nb, m, m / 1.35, cls)
                walk.add(nb, na, m, m / 1.35, cls)
            if cls in DRIVE_SPEED:
                s = m / DRIVE_SPEED[cls]
                if oneway != -1:
                    drive.add(na, nb, m, s, cls)
                if oneway != 1:
                    drive.add(nb, na, m, s, cls)
    return walk, drive


def largest_component(graph):
    seen, best = set(), set()
    for start in graph.adj:
        if start in seen:
            continue
        comp, stack = {start}, [start]
        while stack:
            n = stack.pop()
            for m, *_ in graph.adj[n]:
                if m not in comp:
                    comp.add(m)
                    stack.append(m)
        seen |= comp
        if len(comp) > len(best):
            best = comp
    graph.adj = {n: [e for e in edges if e[0] in best] for n, edges in graph.adj.items() if n in best}
    return graph


if __name__ == "__main__":
    paths = download()
    print(len(paths), "tiles")
    roads, names, pois = load(paths)
    walk, drive = build(roads)
    largest_component(walk)
    largest_component(drive)
    print("roads", len(roads), "walk nodes", len(walk.adj), "drive nodes", len(drive.adj), "pois", len(pois))
