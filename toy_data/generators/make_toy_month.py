"""A made-up month for Jordan Reyes, who lives at N Bodine & W Wildey St (Northern Liberties),
works Monday to Thursday at Indy Hall, and records every day from waking to bed.

Toy data only: folder names start with "toy_" and meta.json has "synthetic": true. Never
use for training or evaluation. Writes ./sessions/toy_jordan_<date>/ with:
  trips.csv  schema_version,timestamp_ns,trip,lat,lon,mode   one row per vertex; mode is how
             the segment starting at that vertex was traveled (walking or driving)
  stays.csv  schema_version,start_ns,end_ns,lat,lon,place     chosen stays, not detected
  meta.json
Routes follow real streets (OpenFreeMap tiles, see streets.py); places are real map points.
"""

import datetime as dt
import heapq
import json
import math
import pathlib
import pickle
import random
import shutil

import streets

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE / "sessions"
SEED = 20261130
FIRST_DAY = dt.date(2026, 10, 31)
DAYS = 33  # Oct 31 to Dec 2, so the month ends the day before the demo
MIN_STAY_S = 240  # shorter stops stay part of the trip

rng = random.Random(SEED)
roads, names, pois = pickle.loads((HERE / "cache.pkl").read_bytes())
GRAPHS = HERE / "graphs_v2.pkl"
if GRAPHS.exists():
    WALK, DRIVE = pickle.loads(GRAPHS.read_bytes())
else:
    WALK, DRIVE = streets.build(roads)
    streets.largest_component(WALK)
    streets.largest_component(DRIVE)
    # One-way streets: keep only spots that can be reached from, and drive back to, the
    # largest part of the network (its strongly connected part around a central spot).
    hub = max(DRIVE.adj, key=lambda n: len(DRIVE.adj[n]))
    reverse = {}
    for n, edges in DRIVE.adj.items():
        for m, *_ in edges:
            reverse.setdefault(m, []).append(n)

    def reach(start, nbrs):
        seen, stack = {start}, [start]
        while stack:
            n = stack.pop()
            for m in nbrs(n):
                if m not in seen:
                    seen.add(m)
                    stack.append(m)
        return seen

    both = reach(hub, lambda n: [e[0] for e in DRIVE.adj.get(n, [])]) & reach(hub, lambda n: reverse.get(n, []))
    DRIVE.adj = {n: [e for e in edges if e[0] in both] for n, edges in DRIVE.adj.items() if n in both}
    GRAPHS.write_bytes(pickle.dumps((WALK, DRIVE)))


# ---------- geometry ----------

def g_of(node):
    return node[0] * streets.SNAP, node[1] * streets.SNAP


MPU = streets.meters_per_unit(6200 * streets.EXTENT)  # meters per tile unit near Philadelphia


def meters(a, b):
    return math.hypot(a[0] - b[0], a[1] - b[1]) * MPU


class Index:
    """Nearest graph node to a point, by 100 m buckets."""

    def __init__(self, graph):
        self.cell = 100 / MPU
        self.buckets = {}
        for n in graph.adj:
            g = g_of(n)
            self.buckets.setdefault((int(g[0] // self.cell), int(g[1] // self.cell)), []).append(n)

    def nearest(self, g):
        cx, cy = int(g[0] // self.cell), int(g[1] // self.cell)
        for r in range(1, 12):
            found = [n for dx in range(-r, r + 1) for dy in range(-r, r + 1)
                     for n in self.buckets.get((cx + dx, cy + dy), [])]
            if found:
                return min(found, key=lambda n: meters(g_of(n), g))
        raise ValueError("no node near point")

    def around(self, g, low_m, high_m):
        cx, cy = int(g[0] // self.cell), int(g[1] // self.cell)
        r = int(high_m / 100) + 1
        found = [n for dx in range(-r, r + 1) for dy in range(-r, r + 1)
                 for n in self.buckets.get((cx + dx, cy + dy), [])
                 if low_m <= meters(g_of(n), g) <= high_m]
        return found


WALK_INDEX, DRIVE_INDEX = Index(WALK), Index(DRIVE)


def route(graph, a, b, top_speed):
    """Fastest path as [(node, class of the edge into it)], by A*."""
    if a == b:
        return [(a, None)]
    goal = g_of(b)
    best = {a: 0.0}
    came = {}
    heap = [(0.0, 0.0, a)]
    while heap:
        _, cost, n = heapq.heappop(heap)
        if n == b:
            break
        if cost > best.get(n, math.inf):
            continue
        for m, _, seconds, cls in graph.adj[n]:
            c = cost + seconds
            if c < best.get(m, math.inf):
                best[m] = c
                came[m] = (n, cls)
                heapq.heappush(heap, (c + meters(g_of(m), goal) / top_speed, c, m))
    path, n = [], b
    while n != a:
        prev, cls = came[n]
        path.append((n, cls))
        n = prev
    path.append((a, None))
    return path[::-1]


# ---------- places ----------

HOME_HINT = None


def poi(name):
    """The place with this name nearest home (chains have many)."""
    found = [pt for p, pt in pois if p.get("name") == name]
    if not found:
        raise KeyError(name)
    return min(found, key=lambda pt: meters(pt, HOME_HINT)) if HOME_HINT else found[0]


def corner(street_a, street_b):
    la = [p for props, line in names if props["name"] == street_a for p in line]
    lb = [p for props, line in names if props["name"] == street_b for p in line]
    _, x, y = min((meters(p, q), p, q) for p in la for q in lb)
    return (x[0] + y[0]) / 2, (x[1] + y[1]) / 2


class Place:
    def __init__(self, name, point, parking="street", garage=None):
        self.name, self.point, self.parking, self.garage = name, point, parking, garage


P = {}


def add(key, name, point, parking="street", garage=None):
    P[key] = Place(name, point, parking, garage)


add("home", "Home", corner("North Bodine Street", "West Wildey Street"))
HOME_HINT = P["home"].point
add("work", "Indy Hall", poi("Indy Hall"))
for key, name in [
    ("menagerie", "Menagerie Coffee"), ("oneshot", "One Shot Coffee & Cafe"),
    ("lamaude", "Cafe La Maude"), ("elcamino", "El Camino Real"), ("dmitris", "Dmitri's"),
    ("cantina", "Cantina Dos Segundos"), ("lovehoney", "Love & Honey Fried Chicken"),
    ("joes", "Joe's Steaks and Soda Shop"), ("urbanvillage", "Urban Village Brewing Company"),
    ("elsazon", "El Sazón RD"), ("almanac", "Almanac Market"), ("giant", "Giant"),
    ("acme", "Acme"), ("cvs", "CVS Pharmacy"), ("finewine", "Fine Wine & Good Spirits"),
    ("postoffice", "US Post Office Spring Garden"), ("barber", "Tune Up Barbershop"),
    ("library", "Fishtown Community Library"), ("bank", "RBC"),
    ("northbowl", "North Bowl"), ("gunners", "Gunner's Run"), ("ortliebs", "Ortlieb's Lounge"),
    ("bardot", "Bardot"), ("the700", "The 700"), ("frankfordhall", "Frankford Hall"),
    ("johnnybrendas", "Johnny Brenda's Tavern"), ("garage", "Garage Fishtown"),
    ("tufas", "Tufas Boulder Lounge"), ("punchline", "Punch Line Philly"),
    ("franklinmusic", "Franklin Music Hall"), ("libertylands", "Liberty Lands Park"),
    ("penntreaty", "Penn Treaty Park"), ("cherrypier", "Cherry Street Pier"),
    ("kearny", "General Philip Kearny Elementary School"),
    ("racestreet", "Race Street Cafe"), ("fringebar", "Fringe Bar"),
    ("tomo", "Tomo Sushi & Ramen"), ("olea", "Olea"),
    ("reading", "Reading Terminal Market"), ("fashion", "Fashion District Philadelphia"),
    ("ritz", "Ritz Five"), ("lovepark", "Love Park"), ("dilworth", "Dilworth Park"),
    ("headhouse", "Headhouse Farmers Market"), ("rittenhouse", "Rittenhouse Farmers Market"),
    ("franklininst", "Franklin Institute"), ("dentist", "Dental Solutions Market Street"),
    ("urgentcare", "myDoc Urgent Care"), ("neuf", "Neuf Restaurant"),
    ("mawn", "Mawn Noodle House"), ("bluecorn", "Blue Corn Mexican Restaurant & Bar"),
    ("paloma", "Paloma"), ("sabrinas", "Sabrina's Cafe"), ("czerws", "Czerw's Kielbasa"),
    ("universalbread", "Universal Bread Bakers"),
]:
    add(key, name, poi(name))
add("target", "Target", poi("Target"), parking="lot")
add("traderjoes", "Trader Joe's", poi("Trader Joe's"), parking="lot")
add("costco", "ShopRite", poi("ShopRite"), parking="lot")
add("ikea", "IKEA", poi("IKEA"), parking="lot")
add("homedepot", "The Home Depot", poi("The Home Depot"), parking="lot")
add("kimmel", "Kimmel Center", poi("Kimmel Center for the Performing Arts"),
    parking="garage", garage=poi("Kimmel Center Parking Garage"))
add("artmuseum", "Philadelphia Museum of Art", poi("Philadelphia Museum of Art Café"),
    parking="garage", garage=poi("Philadelphia Museum of Art Parking Garage"))
add("linc", "Lincoln Financial Field", poi("Lincoln Financial Field"), parking="far")
add("arena", "Xfinity Mobile Arena", poi("Xfinity Mobile Arena"), parking="far")
add("parents", "Parents' house", corner("Battersby Street", "Wellington Street"))
add("friends_sp", "Sam and Lee's place", corner("Christian Street", "South Hutchinson Street"))
add("party_ft", "Halloween party", corner("East Berks Street", "East Flora Street"))


# ---------- movement ----------

class Clock:
    """Local time (America/New_York) to UTC and to the phone's boot-relative clock."""
    BOOTS = [dt.datetime(2026, 10, 25, 9, 12), dt.datetime(2026, 11, 19, 6, 41)]

    @staticmethod
    def utc(local):
        offset = 4 if local < dt.datetime(2026, 11, 1, 2, 0) else 5
        return local + dt.timedelta(hours=offset)

    @classmethod
    def elapsed_ns(cls, local):
        boot = max(b for b in cls.BOOTS if b <= local)
        return int((cls.utc(local) - cls.utc(boot)).total_seconds() * 1e9)

    @classmethod
    def wall_ms(cls, local):
        epoch = dt.datetime(1970, 1, 1)
        return int((cls.utc(local) - epoch).total_seconds() * 1000)


def jitter(g, sigma_m):
    return g[0] + rng.gauss(0, sigma_m) / MPU, g[1] + rng.gauss(0, sigma_m) / MPU


class Leg:
    """Vertices relative to the leg's start: [(seconds, (gx, gy), mode)]."""

    def __init__(self):
        self.v = []

    @property
    def seconds(self):
        return self.v[-1][0] if self.v else 0.0

    def point(self, t, g, mode):
        self.v.append((t, g, mode))

    def extend(self, other, gap=0.0):
        base = self.seconds + gap
        for t, g, mode in other.v:
            self.v.append((base + t, g, mode))


class Drift:
    """GPS-like error: an offset that wanders slowly (AR(1)), so consecutive fixes err the same
    way and the line runs smoothly beside the street. Independent noise per vertex looked jagged;
    real recordings show smooth paths with no spikes. Stationary spread about 1.7 m per axis."""

    def __init__(self, keep=0.8, step_m=1.0):
        self.keep, self.step_m, self.o = keep, step_m, (0.0, 0.0)

    def __call__(self, g):
        self.o = tuple(self.keep * v + rng.gauss(0, self.step_m) for v in self.o)
        return g[0] + self.o[0] / MPU, g[1] + self.o[1] / MPU


def follow(path, mode, speed_of, wait_of):
    """Moves along a routed path, adding a vertex about every 30 m with smooth GPS-like error."""
    leg = Leg()
    jitter = Drift()  # shadows the global jitter: one drifting error per leg
    t = 0.0
    prev = g_of(path[0][0])
    leg.point(t, jitter(prev), mode)
    for node, cls in path[1:]:
        g = g_of(node)
        d = meters(prev, g)
        pieces = max(1, int(d // 30))
        speed = speed_of(cls)
        for k in range(1, pieces + 1):
            frac = k / pieces
            p = (prev[0] + (g[0] - prev[0]) * frac, prev[1] + (g[1] - prev[1]) * frac)
            t += d / pieces / speed
            if k == pieces:
                wait = wait_of(cls)
                leg.point(t, jitter(p), mode)
                if wait:
                    t += wait
                    leg.point(t, jitter(p), mode)
            else:
                leg.point(t, jitter(p), mode)
        prev = g
    return leg


def walk_leg(a, b, speed=None):
    if meters(a, b) < 8:
        leg = Leg()
        leg.point(0.0, jitter(a, 3), "walking")
        leg.point(10.0, jitter(b, 3), "walking")
        return leg
    s = speed or rng.uniform(1.2, 1.5)
    path = route(WALK, WALK_INDEX.nearest(a), WALK_INDEX.nearest(b), 1.35)
    since = [0.0]

    def wait(cls):
        since[0] += 1
        if speed and speed > 2:  # running: no waiting
            return 0
        if since[0] > 4 and rng.random() < 0.18:
            since[0] = 0
            return rng.uniform(5, 35)  # crosswalk
        return 0

    leg = Leg()
    leg.point(0.0, jitter(a, 4), "walking")
    # Time to reach the street from the place's own point (a building, a stadium).
    leg.extend(follow(path, "walking", lambda cls: s, wait), gap=meters(a, g_of(path[0][0])) / s)
    leg.point(leg.seconds + meters(g_of(path[-1][0]), b) / s, jitter(b, 4), "walking")
    return leg


DRIVE_SPEED = dict(streets.DRIVE_SPEED)


def drive_path(a_node, b_node):
    return route(DRIVE, a_node, b_node, 24.0)


def drive_leg(path):
    traffic = rng.uniform(0.6, 0.95)

    def wait(cls):
        if cls in ("primary", "secondary", "tertiary") and rng.random() < 0.12:
            return rng.uniform(10, 55)  # red light
        if cls == "minor" and rng.random() < 0.08:
            return rng.uniform(2, 6)  # stop sign
        return 0

    return follow(path, "driving", lambda cls: DRIVE_SPEED.get(cls, 7.0) * traffic, wait)


class Car:
    def __init__(self):
        self.node = rng.choice(DRIVE_INDEX.around(P["home"].point, 60, 220))


CAR = Car()


def street_spot(point, low=60, high=320):
    return rng.choice(DRIVE_INDEX.around(point, low, high) or [DRIVE_INDEX.nearest(point)])


def car_trip(a, b):
    """Walk to the car, drive (circling for street parking now and then), walk from the car."""
    leg = walk_leg(a.point, g_of(CAR.node))
    if b.parking == "lot":
        spot = DRIVE_INDEX.nearest(b.point)
        walk_to = 70
    elif b.parking == "garage":
        spot = DRIVE_INDEX.nearest(b.garage)
        walk_to = None
    elif b.parking == "far":
        spot = street_spot(b.point, 350, 750)
        walk_to = None
    else:
        spot = street_spot(b.point, 60, 260 if b.name != "Home" else 220)
        walk_to = None
    path = drive_path(CAR.node, spot)
    if b.parking == "street" and rng.random() < 0.35:
        detour = street_spot(b.point, 150, 300)
        path = drive_path(CAR.node, detour)[:-1] + drive_path(detour, spot)
    leg.extend(drive_leg(path))
    pause = Leg()  # parking and getting out
    pause.point(0.0, leg.v[-1][1], "driving")
    pause.point(rng.uniform(20, 70), jitter(leg.v[-1][1], 2), "driving")
    leg.extend(pause)
    CAR.node = spot
    end = b.point if walk_to is None else jitter(b.point, walk_to)
    leg.extend(walk_leg(g_of(spot), end))
    return leg


def travel(a, b, mode):
    if mode == "auto":
        limit = 1300 if RAINY else 2400
        mode = "walk" if meters(a.point, b.point) < limit else "drive"
    if mode == "run":
        return walk_leg(a.point, b.point, speed=rng.uniform(2.5, 2.9))
    return walk_leg(a.point, b.point) if mode == "walk" else car_trip(a, b)


# ---------- one day ----------

class Day:
    def __init__(self, date, wake):
        self.date = date
        self.start = wake
        self.now = wake
        self.here = P["home"]
        self.stay_start = wake
        self.trips = []  # each a list of (local time, g, mode)
        self.trip = None
        self.stays = []
        self.clean = True

    def go(self, key, mode="auto", at=None, until=None, minutes=None):
        """Travels to a place (arriving at [at] if given) and stays until [until] or for
        [minutes]."""
        dest = P[key]
        leg = travel(self.here, dest, mode)
        depart = self.now
        if at is not None:
            depart = max(self.now, at - dt.timedelta(seconds=leg.seconds))
        self._leave(depart)
        for t, g, m in leg.v:
            self.trip.append((depart + dt.timedelta(seconds=t), g, m))
        self.now = depart + dt.timedelta(seconds=leg.seconds)
        self.here = dest
        self.stay_start = self.now
        if until is not None:
            self.now = max(self.now, until + dt.timedelta(minutes=rng.uniform(-6, 9)))
        elif minutes is not None:
            self.now += dt.timedelta(minutes=minutes * rng.uniform(0.8, 1.25))

    def _leave(self, depart):
        """Ends the stay at the current place, or continues the trip after a short stop."""
        if (depart - self.stay_start).total_seconds() >= MIN_STAY_S or self.trip is None:
            if self.trip is not None or self.stay_start < depart:
                self.stays.append((self.stay_start, depart, self.here))
            self.trip = []
            self.trips.append(self.trip)
        else:
            last = self.trip[-1]
            self.trip.append((depart, last[1], last[2]))

    def end(self, bed, clean=True):
        self.stays.append((self.stay_start, max(bed, self.stay_start), self.here))
        self.now = bed
        self.clean = clean

    def cut(self, at):
        """The phone dies at [at]: everything later is lost."""
        self.trips = [[v for v in trip if v[0] <= at] for trip in self.trips]
        self.trips = [t for t in self.trips if len(t) >= 2]
        self.stays = [(s, min(e, at), p) for s, e, p in self.stays if s < at]
        self.now = at
        self.clean = False


def t(day, hh, mm=0, plus_days=0):
    return dt.datetime.combine(day + dt.timedelta(days=plus_days), dt.time(hh, mm))


def around(base, minutes):
    return base + dt.timedelta(minutes=rng.uniform(-minutes, minutes))


LUNCH = ["elcamino", "dmitris", "cantina", "lovehoney", "joes", "urbanvillage", "elsazon", "almanac", "oneshot"]
RAINY = False


def workday(d, day):
    if rng.random() < 0.35:
        day.go("menagerie", "walk", minutes=10)
    day.go("work", "walk", at=around(t(day.date, 8, 55), 8), until=t(day.date, 12, 10))
    if rng.random() < 0.55:
        day.go(rng.choice(LUNCH), "walk", minutes=40)
        day.go("work", "walk", until=t(day.date, 17, 0))
    else:
        day.now = around(t(day.date, 17, 0), 6)


def plan(date):
    global RAINY
    RAINY = rng.random() < 0.25
    wd = date.weekday()  # Monday 0
    wake = around(t(date, 7, 5), 15) if wd < 4 else around(t(date, 9, 0), 40)
    day = Day(date, wake)
    bed = around(t(date, 23, 30), 40)

    if date == dt.date(2026, 11, 10):  # forgot to start recording until at work
        day = Day(date, t(date, 9, 22))
        day.here = P["work"]
        day.stay_start = day.now
        day.now = t(date, 12, 15)
        day.go("dmitris", "walk", minutes=45)
        day.go("work", "walk", until=t(date, 17, 5))
        day.go("northbowl", "walk", at=t(date, 19, 30), minutes=130)
        day.go("home", "walk")
        day.end(bed)
        return day

    if date == dt.date(2026, 11, 3):  # Election Day: vote before work
        day.go("kearny", "walk", at=around(t(date, 8, 10), 5), minutes=14)
    if wd < 4 and date != dt.date(2026, 11, 26):
        workday(date, day)

    if date == dt.date(2026, 10, 31):  # Saturday, Halloween
        day.go("lamaude", "walk", at=t(date, 10, 30), minutes=70)
        day.go("home", "walk")
        day.go("fashion", "auto", at=t(date, 13, 30), minutes=55)
        day.go("reading", "walk", minutes=50)
        day.go("home", "drive" if False else "auto")
        day.go("finewine", "walk", at=t(date, 19, 0), minutes=8)
        day.go("party_ft", "walk", at=t(date, 21, 0), until=t(date, 1, 15, plus_days=1))
        day.go("home", "walk")
        day.end(around(t(date, 1, 50, plus_days=1), 10))
        return day

    if wd == 0:  # Monday
        if rng.random() < 0.7:
            day.go("tufas", "walk", at=t(date, 18, 0), minutes=95)
        day.go("home", "walk")
        if rng.random() < 0.25:
            day.go(rng.choice(["ortliebs", "gunners"]), "walk", at=t(date, 21, 0), minutes=80)
            day.go("home", "walk")
    elif wd == 1:  # Tuesday: trivia
        if date == dt.date(2026, 11, 24):
            day.go("target", "walk", minutes=35)
        day.go("home", "walk")
        if rng.random() < 0.8:
            bar = "northbowl" if date.isocalendar()[1] % 2 else "gunners"
            day.go(bar, "walk", at=t(date, 19, 30), minutes=130)
            day.go("home", "walk")
    elif wd == 2:  # Wednesday
        if date == dt.date(2026, 11, 25):  # day before Thanksgiving
            day.go("acme", "walk", minutes=30)
            day.go("finewine", "walk", minutes=10)
            day.go("home", "walk")
        else:
            if rng.random() < 0.7:
                day.go("tufas", "walk", at=t(date, 18, 0), minutes=95)
                if date == dt.date(2026, 11, 18):  # phone dies at the climbing gym
                    day.cut(t(date, 18, 41))
                    return day
            if rng.random() < 0.5:
                day.go("giant", "walk", minutes=22)
            day.go("home", "walk")
    elif wd == 3 and date != dt.date(2026, 11, 26):  # Thursday: happy hour in Old City
        if date == dt.date(2026, 11, 19):
            day.go("home", "walk")
            day.go("arena", "drive", at=t(date, 18, 40), minutes=170)  # Flyers game
            day.go("home", "drive")
        elif rng.random() < 0.7:
            day.go(rng.choice(["racestreet", "fringebar"]), "walk", at=t(date, 17, 30), minutes=110)
            if rng.random() < 0.4:
                day.go(rng.choice(["tomo", "olea"]), "walk", minutes=75)
            day.go("home", "walk")
        else:
            day.go("home", "walk")
    elif date == dt.date(2026, 11, 26):  # Thanksgiving
        day.go("libertylands", "walk", at=t(date, 10, 30), minutes=35)
        day.go("home", "walk")
        day.go("parents", "drive", at=t(date, 13, 30), until=t(date, 20, 30))
        day.go("home", "drive")
    elif wd == 4:  # Friday: errands and an evening out
        week = (date - FIRST_DAY).days // 7
        if date == dt.date(2026, 11, 13):
            day.go("dentist", "auto", at=t(date, 10, 0), minutes=55)
            day.go("reading", "walk", minutes=50)
            day.go("home", "walk")
        if date == dt.date(2026, 11, 6):
            day.go("urgentcare", "walk", at=t(date, 10, 15), minutes=25)  # flu shot
            day.go("home", "walk")
        if date == dt.date(2026, 11, 27):  # Black Friday
            day.go("fashion", "walk", at=t(date, 11, 0), minutes=100)
            day.go("reading", "walk", minutes=55)
            day.go("home", "walk")
        errands = [["costco"], ["traderjoes", "target"], ["ikea"], ["homedepot", "traderjoes"]][week % 4]
        if date != dt.date(2026, 11, 27):
            for key in errands:
                day.go(key, "drive", at=around(t(date, 13, 30), 30) if key == errands[0] else None,
                       minutes={"costco": 70, "ikea": 110, "homedepot": 40, "traderjoes": 30, "target": 35}[key])
            day.go("home", "drive")
        if date == dt.date(2026, 11, 20):
            day.go("barber", "walk", minutes=35)
            day.go("home", "walk")
        evening = rng.choice(["passyunk", "ritz", "punchline", "home"])
        if evening == "passyunk":
            day.go(rng.choice(["neuf", "mawn", "bluecorn", "paloma"]), "drive", at=t(date, 19, 30), minutes=100)
            day.go("home", "drive")
        elif evening == "ritz":
            day.go("ritz", "walk", at=t(date, 19, 0), minutes=125)
            day.go("home", "walk")
        elif evening == "punchline":
            day.go("punchline", "walk", at=t(date, 20, 0), minutes=110)
            day.go("home", "walk")
    elif wd == 5:  # Saturday
        if rng.random() < 0.6:
            day.go(rng.choice(["lamaude", "oneshot"]), "walk", at=around(t(date, 10, 45), 20), minutes=65)
            day.go("home", "walk")
        if date in (dt.date(2026, 11, 7), dt.date(2026, 11, 21)):
            day.go("czerws", "drive", at=t(date, 13, 0), minutes=20)
            day.go("universalbread", "drive", minutes=12)
            day.go("home", "drive")
        if date == dt.date(2026, 11, 14):
            day.go("rittenhouse", "auto", at=t(date, 12, 0), minutes=50)
            day.go("home", "auto")
        if rng.random() < 0.5:
            day.go(rng.choice(["library", "libertylands", "penntreaty"]), "walk", minutes=45)
            day.go("home", "walk")
        if date == dt.date(2026, 11, 7):
            day.go("johnnybrendas", "walk", at=t(date, 20, 30), minutes=150)
            day.go("garage", "walk", minutes=60)
            day.go("home", "walk")
        elif date == dt.date(2026, 11, 14):
            day.go("kimmel", "drive", at=t(date, 19, 45), minutes=150)  # orchestra
            day.go("home", "drive")
        elif date == dt.date(2026, 11, 21):
            day.go("finewine", "walk", minutes=10)
            day.go("home", "walk")
            day.go("friends_sp", "drive", at=t(date, 19, 0), minutes=230)
            day.go("home", "drive")
        elif date == dt.date(2026, 11, 28):  # Christmas Village and the rink
            day.go("lovepark", "walk", at=t(date, 16, 30), minutes=75)
            day.go("dilworth", "walk", minutes=70)
            day.go("reading", "walk", minutes=10)
            day.go("home", "walk")
        bed = around(t(date, 0, 40, plus_days=1), 30)
    else:  # Sunday
        if rng.random() < 0.6:  # run along the river, after a coffee at home
            day.now += dt.timedelta(minutes=rng.uniform(20, 40))
            day.go("penntreaty", "run", minutes=1)
            day.go("cherrypier", "run", minutes=1)
            day.go("home", "run")
        if date in (dt.date(2026, 11, 1), dt.date(2026, 11, 29)):
            day.go("headhouse", "auto", at=t(date, 11, 0), minutes=45)
            day.go("home", "auto")
        if date in (dt.date(2026, 11, 8), dt.date(2026, 11, 22)):
            day.go("parents", "drive", at=t(date, 16, 0), until=t(date, 20, 0))
            day.go("home", "drive")
        if date == dt.date(2026, 11, 15):  # Eagles home game
            day.go("linc", "drive", at=t(date, 12, 30), minutes=270)
            day.go("home", "drive")
        if date == dt.date(2026, 11, 29):
            day.go("frankfordhall", "walk", at=t(date, 13, 0), minutes=200)
            day.go("giant", "walk", minutes=25)
            day.go("home", "walk")
        if date == dt.date(2026, 11, 1):
            day.go("artmuseum", "drive", at=t(date, 14, 0), minutes=120)
            day.go("home", "drive")
        bed = around(t(date, 23, 0), 30)
    day.end(max(bed, day.now + dt.timedelta(minutes=20)))
    return day


# ---------- writing ----------

def lonlat(g):
    return streets.to_lonlat(*g)


def write(day):
    folder = OUT / f"toy_jordan_{day.date:%Y%m%d}"
    folder.mkdir(parents=True)
    with open(folder / "trips.csv", "w", newline="\n", encoding="utf-8") as f:
        f.write("schema_version,timestamp_ns,trip,lat,lon,mode\n")
        for i, trip in enumerate(day.trips):
            for when, g, mode in trip:
                lon, lat = lonlat(g)
                f.write(f"2,{Clock.elapsed_ns(when)},{i},{lat:.6f},{lon:.6f},{mode}\n")
    with open(folder / "stays.csv", "w", newline="\n", encoding="utf-8") as f:
        f.write("schema_version,start_ns,end_ns,lat,lon,place\n")
        for start, end, place in day.stays:
            if (end - start).total_seconds() < MIN_STAY_S:
                continue
            lon, lat = lonlat(jitter(place.point, 6))
            f.write(f"2,{Clock.elapsed_ns(start)},{Clock.elapsed_ns(end)},{lat:.6f},{lon:.6f},{place.name}\n")
    meta = {
        "schema_version": 2,
        "synthetic": True,
        "note": "Made-up day of Jordan Reyes, for demos and judging the map's look. Never use for training or evaluation.",
        "format": "trips_stays",
        "start_wall_clock_ms": Clock.wall_ms(day.start),
        "start_elapsed_realtime_ns": Clock.elapsed_ns(day.start),
        "end_wall_clock_ms": Clock.wall_ms(day.now),
        "end_elapsed_realtime_ns": Clock.elapsed_ns(day.now),
        "clean_stop": day.clean,
    }
    (folder / "meta.json").write_text(json.dumps(meta, indent=2), "utf-8")
    return sum(len(trip) for trip in day.trips), len(day.stays)


def main():
    if OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir()
    total_v = total_s = 0
    for n in range(DAYS):
        date = FIRST_DAY + dt.timedelta(days=n)
        day = plan(date)
        v, s = write(day)
        total_v += v
        total_s += s
        print(f"{date:%a %b %d}: {len(day.trips):2d} trips, {v:5d} vertices, {s:2d} stays")
    print("total vertices", total_v, "stays", total_s)
    write_places()


# Places Jordan pinned by hand in the app: (key, name, radius in m, day pinned). A person drops
# a pin near the spot, not on its exact center, and sizes the circle to the building.
PINNED = [
    ("home", "Home", 25, dt.date(2026, 10, 31)),
    ("work", "Work", 30, dt.date(2026, 11, 2)),
    ("menagerie", "Menagerie Coffee", 20, dt.date(2026, 11, 4)),
    ("tufas", "Climbing gym", 45, dt.date(2026, 11, 5)),
    ("reading", "Reading Terminal", 70, dt.date(2026, 11, 13)),
    ("parents", "Mom & Dad", 30, dt.date(2026, 11, 8)),
    ("linc", "The Linc", 160, dt.date(2026, 11, 15)),
    ("libertylands", "Liberty Lands", 60, dt.date(2026, 11, 7)),
]


def write_places():
    """places.csv in the app's format (schema_version,created_ms,latitude,longitude,radius_m,name)."""
    rows = ["schema_version,created_ms,latitude,longitude,radius_m,name"]
    for key, name, radius, day in PINNED:
        lon, lat = lonlat(jitter(P[key].point, 5))
        created = Clock.wall_ms(dt.datetime.combine(day, dt.time(21, 0)))
        rows.append(f"1,{created},{lat:.6f},{lon:.6f},{float(radius)},{name}")
    (OUT / "places.csv").write_text("\n".join(rows) + "\n", "utf-8")
    print("places.csv:", len(PINNED), "places")


if __name__ == "__main__":
    main()
