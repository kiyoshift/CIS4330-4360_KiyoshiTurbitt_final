"""Writes made-up WanderLog sessions around Center City Philadelphia, for showing the map.

Toy data only: folder names start with "toy_" and meta.json has "synthetic": true. Never
use these for training or evaluation. Output: ./sessions/<toy_...>/ with meta.json,
gps.csv and labels.csv in schema version 2 (one label at all times).
Usage: python -I make_toy_sessions.py <output dir>
"""
import json
import math
import os
import random
import sys

M_PER_DEG_LAT = 111_320.0
NANOS = 1_000_000_000

# Public places (latitude, longitude).
RITTENHOUSE = (39.9495, -75.1718)
WALNUT_BROAD = (39.9490, -75.1647)
CITY_HALL_SOUTH = (39.9515, -75.1636)
CITY_HALL_EAST = (39.9524, -75.1625)
MARKET_12TH = (39.9522, -75.1601)
READING_TERMINAL = (39.9533, -75.1590)
MARKET_6TH = (39.9510, -75.1505)
INDEPENDENCE_HALL = (39.9489, -75.1500)
WALNUT_2ND = (39.9467, -75.1436)
PENNS_LANDING = (39.9466, -75.1410)
SOUTH_4TH = (39.9415, -75.1490)
SOUTH_9TH = (39.9424, -75.1572)
ITALIAN_MARKET = (39.9385, -75.1577)
BROAD_RACE = (39.9555, -75.1625)
BROAD_SPRING_GARDEN = (39.9625, -75.1609)
BROAD_GIRARD = (39.9712, -75.1590)
BROAD_MONTGOMERY = (39.9795, -75.1570)
TEMPLE_BELL_TOWER = (39.9812, -75.1553)
LOGAN_CIRCLE = (39.9580, -75.1710)
PARKWAY_MID = (39.9615, -75.1760)
ART_MUSEUM = (39.9656, -75.1810)
KELLY_DRIVE = (39.9675, -75.1840)
BOATHOUSE_ROW = (39.9693, -75.1873)
MARKET_20TH = (39.9532, -75.1735)
MARKET_30TH = (39.9548, -75.1830)
STATION_30TH = (39.9557, -75.1820)


def offset(point, east_m, north_m):
    lat, lon = point
    return (lat + north_m / M_PER_DEG_LAT,
            lon + east_m / (M_PER_DEG_LAT * math.cos(math.radians(lat))))


def meters(a, b):
    north = (b[0] - a[0]) * M_PER_DEG_LAT
    east = (b[1] - a[1]) * M_PER_DEG_LAT * math.cos(math.radians(a[0]))
    return math.hypot(east, north)


class Session:
    def __init__(self, name, wall_clock_ms, rng):
        self.name = name
        self.wall_clock_ms = wall_clock_ms
        self.rng = rng
        self.start_ns = rng.randrange(50_000, 900_000) * NANOS  # time since phone boot
        self.t = 0  # seconds since start
        self.fixes = []
        self.labels = []  # (seconds, label, event)
        self.label = None
        self.position = None

    def set_label(self, label):
        if label == self.label:
            return
        if self.label is not None:
            self.labels.append((self.t, self.label, "END"))
        self.labels.append((self.t, label, "START"))
        self.label = label

    def fix(self, position, speed, noise_m=3.0):
        noisy = offset(position, self.rng.gauss(0, noise_m), self.rng.gauss(0, noise_m))
        accuracy = round(self.rng.uniform(4, 9), 1)
        self.fixes.append((self.t, noisy, accuracy, speed))
        self.t += 1

    def stay(self, place, seconds, label="still", wander_m=8.0):
        """Waiting in one place, drifting a little, as indoors or on a bench."""
        self.set_label(label)
        east = north = 0.0
        for _ in range(seconds):
            east = max(-wander_m, min(wander_m, east + self.rng.gauss(0, 1.0)))
            north = max(-wander_m, min(wander_m, north + self.rng.gauss(0, 1.0)))
            self.fix(offset(place, east, north), 0.0, noise_m=4.0)
        self.position = place

    def move(self, label, waypoints, speed, waits=None):
        """Travel along the waypoints; waits maps a waypoint index to seconds stopped there."""
        waits = waits or {}
        self.set_label(label)
        here = waypoints[0]
        for index, target in enumerate(waypoints[1:], start=1):
            length = meters(here, target)
            steps = max(1, round(length / speed))
            for step in range(1, steps + 1):
                f = step / steps
                point = (here[0] + (target[0] - here[0]) * f, here[1] + (target[1] - here[1]) * f)
                self.fix(point, round(speed * self.rng.uniform(0.9, 1.1), 2))
            here = target
            for _ in range(waits.get(index, 0)):
                self.fix(here, 0.0)  # waiting at a light: still labeled as the mode
        self.position = here

    def spike(self, east_m, north_m):
        """One fix far off, as GPS sometimes reports."""
        self.fix(offset(self.position, east_m, north_m), 0.0)

    def write(self, out_dir):
        folder = os.path.join(out_dir, self.name)
        os.makedirs(folder, exist_ok=True)
        self.labels.append((self.t, self.label, "END"))
        ns = lambda seconds: self.start_ns + seconds * NANOS
        with open(os.path.join(folder, "gps.csv"), "w", newline="\n") as f:
            f.write("schema_version,timestamp_ns,lat,lon,accuracy_m,speed_mps,bearing_deg,altitude_m\n")
            for t, (lat, lon), accuracy, speed in self.fixes:
                f.write(f"2,{ns(t)},{lat:.7f},{lon:.7f},{accuracy},{speed},,\n")
        with open(os.path.join(folder, "labels.csv"), "w", newline="\n") as f:
            f.write("schema_version,timestamp_ns,label,event\n")
            for t, label, event in self.labels:
                f.write(f"2,{ns(t)},{label},{event}\n")
        meta = {
            "schema_version": 2,
            "synthetic": True,
            "note": "Made-up session for showing the map. Never use for training or evaluation.",
            "start_wall_clock_ms": self.wall_clock_ms,
            "start_elapsed_realtime_ns": self.start_ns,
            "end_wall_clock_ms": self.wall_clock_ms + self.t * 1000,
            "end_elapsed_realtime_ns": ns(self.t),
            "gps_interval_ms": 1000,
            "clean_stop": True,
        }
        with open(os.path.join(folder, "meta.json"), "w", newline="\n") as f:
            json.dump(meta, f, indent=2)
        return folder


def day(n):
    """Wall-clock milliseconds for 2026-11-<n> at 10:00 Eastern."""
    return 1_794_841_200_000 + (n - 16) * 86_400_000


def build(rng):
    walk, drive = 1.4, 11.0
    sessions = []

    s = Session("toy_01_rittenhouse_to_old_city", day(20), rng)
    s.stay(RITTENHOUSE, 6 * 60)
    s.move("walking", [RITTENHOUSE, WALNUT_BROAD, CITY_HALL_SOUTH, CITY_HALL_EAST, MARKET_12TH,
                       READING_TERMINAL], walk, waits={2: 25})
    s.stay(READING_TERMINAL, 20 * 60)
    s.move("walking", [READING_TERMINAL, MARKET_12TH, MARKET_6TH, INDEPENDENCE_HALL], walk)
    s.stay(INDEPENDENCE_HALL, 40)
    sessions.append(s)

    s = Session("toy_02_drive_to_temple", day(21), rng)
    s.stay(BROAD_RACE, 30)
    s.move("driving", [BROAD_RACE, BROAD_SPRING_GARDEN, BROAD_GIRARD, BROAD_MONTGOMERY], drive,
           waits={1: 45, 2: 30})
    s.move("walking", [BROAD_MONTGOMERY, TEMPLE_BELL_TOWER], walk)
    s.stay(TEMPLE_BELL_TOWER, 25 * 60)
    s.move("walking", [TEMPLE_BELL_TOWER, BROAD_MONTGOMERY], walk)
    s.move("driving", [BROAD_MONTGOMERY, BROAD_GIRARD, BROAD_SPRING_GARDEN, BROAD_RACE], drive,
           waits={2: 50})
    s.stay(BROAD_RACE, 20)
    sessions.append(s)

    s = Session("toy_03_parkway_and_river", day(22), rng)
    s.move("walking", [LOGAN_CIRCLE, PARKWAY_MID, ART_MUSEUM], walk)
    s.stay(ART_MUSEUM, 10 * 60)
    s.move("walking", [ART_MUSEUM, KELLY_DRIVE, BOATHOUSE_ROW], walk)
    s.stay(BOATHOUSE_ROW, 5 * 60, wander_m=12.0)
    s.move("walking", [BOATHOUSE_ROW, KELLY_DRIVE, ART_MUSEUM, PARKWAY_MID], walk)
    sessions.append(s)

    s = Session("toy_04_old_city_to_italian_market", day(23), rng)
    s.stay(INDEPENDENCE_HALL, 45)
    s.move("walking", [INDEPENDENCE_HALL, WALNUT_2ND, PENNS_LANDING], walk)
    s.spike(70, 40)  # one bad fix, for testing spike removal later
    s.stay(PENNS_LANDING, 8 * 60)
    s.move("walking", [PENNS_LANDING, WALNUT_2ND, SOUTH_4TH], walk)
    s.stay(SOUTH_4TH, 6 * 60, wander_m=15.0)
    s.move("walking", [SOUTH_4TH, SOUTH_9TH, ITALIAN_MARKET], walk, waits={1: 20})
    s.stay(ITALIAN_MARKET, 30)
    sessions.append(s)

    s = Session("toy_05_drive_market_street", day(24), rng)
    s.stay(READING_TERMINAL, 30)
    s.move("driving", [READING_TERMINAL, MARKET_12TH, CITY_HALL_EAST, CITY_HALL_SOUTH,
                       MARKET_20TH, MARKET_30TH, STATION_30TH], 8.0, waits={1: 30, 4: 40})
    s.stay(STATION_30TH, 12 * 60)
    s.move("driving", [STATION_30TH, MARKET_30TH, MARKET_20TH, CITY_HALL_SOUTH, CITY_HALL_EAST,
                       MARKET_12TH, READING_TERMINAL], 8.0, waits={3: 35})
    s.stay(READING_TERMINAL, 25)
    sessions.append(s)

    s = Session("toy_06_rittenhouse_again", day(25), rng)
    s.stay(RITTENHOUSE, 20)
    s.move("walking", [RITTENHOUSE, WALNUT_BROAD, CITY_HALL_SOUTH, CITY_HALL_EAST, MARKET_12TH,
                       READING_TERMINAL], walk)
    s.stay(READING_TERMINAL, 9 * 60)
    s.move("walking", [READING_TERMINAL, MARKET_12TH, CITY_HALL_EAST, CITY_HALL_SOUTH,
                       WALNUT_BROAD, RITTENHOUSE], walk)
    s.stay(RITTENHOUSE, 30)
    sessions.append(s)
    return sessions


if __name__ == "__main__":
    out = sys.argv[1]
    for session in build(random.Random(7)):
        folder = session.write(out)
        print(f"{session.name}: {len(session.fixes)} fixes, {session.t // 60} min, "
              f"{len(session.labels) // 2} labels")
