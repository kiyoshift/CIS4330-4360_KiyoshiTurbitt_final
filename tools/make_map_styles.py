"""Writes the map style the app loads from its assets (app/src/main/assets/styles/street.json).

It is OpenFreeMap's Liberty style restyled to look like AWS Standard (light gray land, bright
blue water, green parks, blue-gray roads). AWS Standard itself cannot be used: it reads
Amazon's own tile data. The colors, road widths and fade-in zooms below are copied from
AWS Standard's style file; only the road classes are translated to OpenFreeMap's names.
The style reads only OpenFreeMap, so map requests still go to one service only.

Run from the repository root: python tools/make_map_styles.py
"""

import json
import pathlib
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "app" / "src" / "main" / "assets" / "styles" / "street.json"
LIBERTY_URL = "https://tiles.openfreemap.org/styles/liberty"
TILES_URL = "https://tiles.openfreemap.org/planet"

# AWS Standard colors.
WATER = "hsl(201, 94%, 79%)"
WATER_TEXT = "hsl(201, 59%, 42%)"
WATER_HALO = "hsl(201, 79%, 89%)"
WHITE = "hsl(0, 0%, 100%)"
MAJOR_CASING = "hsl(218, 20%, 71%)"
TUNNEL = "hsl(218, 10%, 92%)"
RAIL = "hsl(180, 8%, 85%)"
TEXT_HALO = "hsl(60, 33%, 98%)"
POI_TEXT = "hsl(213, 10%, 39%)"
GREEN = "hsla(98, 52%, 73%, 0.5)"  # AWS draws green areas at half opacity

# How faint residential streets get when zoomed out (AWS hides them below zoom 12.5).
MIN_STREET_OPACITY = 0.35

# Road kinds as AWS draws them. "width" is the road's own width and "edge" the thin line on
# each side (AWS draws edges as a gap line, so the road width never includes them). Values
# are (zoom, value) pairs, interpolated linearly in between.
ROADS = {
    # Class names differ: AWS (HERE data) draws only real highways as major roads, and
    # OpenStreetMap's primary arterials like Broad St as its middle class. So OpenFreeMap's
    # classes are shifted down one step against AWS's names.
    # OpenFreeMap motorway and trunk = AWS road_motorway-trunk.
    "major": dict(
        width=[(7, .7), (9, .8), (11, 2), (12, 3), (14, 5), (17, 20), (18, 50), (20, 200)],
        color=[(15, "hsl(218, 20%, 75%)"), (16, "hsl(218, 20%, 80%)")],
        fade=(5.75, 5.75), edge=[(8, .5), (13, .6), (15, 1.5)], edge_color=MAJOR_CASING,
        edge_fade=(8, 8.5)),
    # OpenFreeMap primary = AWS road_primary.
    "secondary": dict(
        width=[(9, .8), (11, 1.25), (12, 2), (14, 4), (17, 16), (18, 30), (20, 100)],
        color=[(14.5, "hsl(218, 20%, 81%)"), (15, "hsl(218, 20%, 80%)")],
        fade=(8.5, 9), edge=[(13, 1), (15, 1.5)], edge_color=WHITE, edge_fade=(12, 12.5)),
    # OpenFreeMap secondary and tertiary = AWS road_tertiary.
    "tertiary": dict(
        width=[(10, .6), (12, 1), (14, 3), (17, 12), (18, 22), (20, 100)],
        color=[(15, "hsl(218, 20%, 82%)"), (16, "hsl(218, 20%, 80%)")],
        fade=(10, 10.5), edge=[(14, 1.125), (15, 1.5)], edge_color=WHITE,
        edge_fade=(14.5, 15)),
    # minor (residential and unclassified streets) = AWS road_minor.
    "minor": dict(
        width=[(13.5, 1), (15, 3), (17, 8), (18, 15), (20, 80)],
        color=[(16, "hsl(218, 20%, 82%)"), (17, "hsl(218, 20%, 80%)")],
        # Unlike AWS, never faded out: faint from zoom 12, full at 13. OpenFreeMap's tiles
        # hold no residential streets below zoom 12 (MapLibre only accepts 512-pixel vector
        # tiles, so more detailed tiles cannot be loaded when zoomed out).
        fade=(12, 13, MIN_STREET_OPACITY), edge=[(14.5, .8), (18, 1.5)], edge_color=WHITE,
        edge_fade=(14.5, 15)),
    # service and track = AWS road_service.
    "service": dict(
        width=[(15, 2), (17, 4), (18, 10), (20, 34)],
        color=[(17, "hsl(218, 20%, 82%)"), (18, "hsl(218, 20%, 80%)")],
        fade=(15, 15.5), edge=[(15, .8), (18, 1.5)], edge_color=WHITE, edge_fade=(15, 15.5)),
    # Ramps = AWS's link layers.
    "major_link": dict(
        width=[(8, .7), (10, 1), (11, 1.25), (13, 2), (14, 2.5), (17, 12), (18, 14), (20, 70)],
        color=[(13.25, "hsl(218, 20%, 78%)"), (13.5, "hsl(218, 20%, 75%)"),
               (15, "hsl(218, 20%, 75%)"), (16, "hsl(218, 20%, 80%)")],
        fade=(8, 8.5), edge=[(13, .4), (17, 1.5)], edge_color=MAJOR_CASING,
        edge_fade=(13.5, 14)),
    "link": dict(
        width=[(11, 1), (14, 2.5), (17, 10), (18, 14), (20, 80)],
        color=[(12, "hsl(218, 20%, 81%)"), (15, "hsl(218, 20%, 80%)")],
        fade=(11, 11.5), edge=[(15, .5), (17, 1.5)], edge_color=WHITE, edge_fade=(12, 12.5)),
}

# Which road kind each Liberty road layer draws, by the end of its name. Liberty draws
# secondary and tertiary in one layer, so that layer picks the kind by each road's class.
LAYER_KINDS = [
    ("motorway_link", {"default": "major_link"}),
    ("motorway", {"default": "major"}),
    ("trunk_primary", {"trunk": "major", "default": "secondary"}),
    ("secondary_tertiary", {"default": "tertiary"}),
    ("link", {"trunk": "major_link", "default": "link"}),
    ("service_track", {"default": "service"}),
    ("minor", {"default": "minor"}),
    ("street", {"default": "minor"}),
]


def value_at(stops, zoom):
    """A stop list's value at a zoom, as the map would interpolate it (numbers only)."""
    if zoom <= stops[0][0]:
        return stops[0][1]
    for (z0, v0), (z1, v1) in zip(stops, stops[1:]):
        if zoom <= z1:
            return v0 + (v1 - v0) * (zoom - z0) / (z1 - z0)
    return stops[-1][1]


def by_zoom(stops_by_class):
    """An interpolate-by-zoom expression, choosing each road's stops by its class."""
    classes = {c: s for c, s in stops_by_class.items() if c != "default"}
    default = stops_by_class["default"]
    if not classes:
        return ["interpolate", ["linear"], ["zoom"], *[x for s in default for x in s]]
    zooms = sorted({z for s in stops_by_class.values() for z, _ in s})
    expression = ["interpolate", ["linear"], ["zoom"]]
    for zoom in zooms:
        match = ["match", ["get", "class"]]
        for name, stops in classes.items():
            match += [name, round(value_at(stops, zoom), 3)]
        expression += [zoom, match + [round(value_at(default, zoom), 3)]]
    return expression


def by_class(values_by_class):
    """One value per road class (colors, which cannot be mixed into zoom steps above)."""
    classes = {c: v for c, v in values_by_class.items() if c != "default"}
    if not classes:
        return values_by_class["default"]
    return ["match", ["get", "class"], *[x for c, v in classes.items() for x in (c, v)],
            values_by_class["default"]]


def fade_stops(fade):
    """(start, end) fades from hidden to full; (start, end, floor) from faint to full."""
    start, end, floor = fade if len(fade) == 3 else (*fade, 0)
    return [(start, floor), (end if end > start else start + 0.01, 1)]


def restyle_road(layer, kinds):
    """Gives one Liberty road layer AWS's widths, colors and fade-in zooms."""
    is_edge = layer["id"].endswith("_casing")
    specs = {name: ROADS[kind] for name, kind in kinds.items()}
    main = specs["default"]
    paint = layer["paint"]
    if is_edge:
        # The edge is a thin line on each side of a gap as wide as the road.
        paint["line-gap-width"] = by_zoom({n: s["width"] for n, s in specs.items()})
        paint["line-width"] = by_zoom({n: s["edge"] for n, s in specs.items()})
        paint["line-color"] = by_class({n: s["edge_color"] for n, s in specs.items()})
        paint["line-opacity"] = by_zoom(
            {n: fade_stops(s["edge_fade"]) for n, s in specs.items()})
        start = min(s["edge_fade"][0] for s in specs.values())
    else:
        paint["line-width"] = by_zoom({n: s["width"] for n, s in specs.items()})
        if len(specs) == 1:
            colors = main["color"]
            paint["line-color"] = ["interpolate", ["linear"], ["zoom"], *[x for s in colors for x in s]]
        else:
            paint["line-color"] = by_class({n: s["color"][0][1] for n, s in specs.items()})
        paint["line-opacity"] = by_zoom(
            {n: fade_stops(s["fade"]) for n, s in specs.items()})
        start = min(s["fade"][0] for s in specs.values())
    layer["minzoom"] = start
    if layer["id"].startswith("tunnel_"):
        paint["line-color"] = WHITE if is_edge else TUNNEL


# Area and label paint changes by layer name.
AREAS = {
    "background": {"background-color": ["interpolate", ["linear"], ["zoom"],
                                         14.5, "hsl(0, 0%, 97%)", 15, "hsl(0, 0%, 99%)"]},
    "park": {"fill-color": GREEN, "fill-outline-color": "hsla(98, 52%, 73%, 0)", "fill-opacity": 1},
    "landcover_wood": {"fill-color": "hsla(98, 50%, 79%, 0.5)", "fill-opacity": 1},
    # City parks are in OpenFreeMap's land cover, as "grass" with a subclass.
    "landcover_grass": {"fill-color": ["match", ["get", "subclass"],
                                       "park", GREEN,
                                       "golf_course", "hsla(98, 56%, 65%, 0.5)",
                                       ["recreation_ground", "playground"], "hsla(98, 56%, 70%, 0.5)",
                                       "hsla(98, 70%, 78%, 0.5)"],
                        "fill-opacity": 1},
    "landcover_ice": {"fill-color": "hsl(205, 100%, 96%)"},
    "landcover_sand": {"fill-color": "hsl(60, 63%, 88%)"},
    "landuse_pitch": {"fill-color": "hsla(98, 56%, 70%, 0.5)"},
    "landuse_track": {"fill-color": "hsla(98, 56%, 70%, 0.5)"},
    "landuse_cemetery": {"fill-color": "hsla(98, 35%, 80%, 0.5)"},
    "landuse_hospital": {"fill-color": "hsl(354, 52%, 93%)"},
    "landuse_school": {"fill-color": "hsl(40, 60%, 94%)"},
    "water": {"fill-color": WATER},
    "aeroway_fill": {"fill-color": "hsl(210, 13%, 94%)"},
    "aeroway_runway": {"line-color": "hsl(218, 5%, 90%)"},
    "aeroway_taxiway": {"line-color": "hsl(218, 5%, 90%)"},
    "building": {"fill-color": "hsl(0, 2%, 95%)", "fill-outline-color": "hsl(0, 0%, 88%)"},
    "building-3d": {"fill-extrusion-color": "hsl(0, 2%, 90%)"},
    "waterway_line_label": {"text-color": WATER_TEXT, "text-halo-color": WATER_HALO},
    "water_name_point_label": {"text-color": WATER_TEXT, "text-halo-color": WATER_HALO},
    "water_name_line_label": {"text-color": WATER_TEXT, "text-halo-color": WATER_HALO},
    "poi_transit": {"text-color": "hsl(206, 50%, 31%)", "text-halo-color": TEXT_HALO},
    "airport": {"text-color": "hsl(206, 20%, 41%)", "text-halo-color": TEXT_HALO},
    "label_other": {"text-color": "hsl(0, 2%, 50%)", "text-halo-color": TEXT_HALO},
    "label_village": {"text-color": "hsl(213, 14%, 28%)", "text-halo-color": TEXT_HALO},
    "label_town": {"text-color": "hsl(213, 14%, 28%)", "text-halo-color": TEXT_HALO},
    "label_state": {"text-color": "hsl(213, 14%, 28%)", "text-halo-color": TEXT_HALO},
    "label_city": {"text-color": "hsl(213, 10%, 19%)", "text-halo-color": TEXT_HALO},
    "label_city_capital": {"text-color": "hsl(213, 10%, 19%)", "text-halo-color": TEXT_HALO},
}
# Street names: (first zoom, text sizes by zoom), from AWS's road_label layers.
STREET_NAMES = {
    "highway-name-major": (12, [12, 9, 18, 17, 22, 25]),
    "highway-name-minor": (13, [13, 8, 18, 16, 22, 24]),
}
# AWS draws no separate color for homes, and Liberty's park edge has no AWS match.
HIDDEN = {"landuse_residential", "park_outline"}

# AWS colors business and industrial land faintly; Liberty does not draw it at all.
BUSINESS_LAND = {
    "id": "landuse_business",
    "type": "fill",
    "source": "openmaptiles",
    "source-layer": "landuse",
    "minzoom": 9,
    "filter": ["match", ["get", "class"], ["commercial", "retail", "industrial"], True, False],
    "paint": {
        "fill-color": ["match", ["get", "class"], ["commercial", "retail"],
                       "hsl(227, 28%, 97%)", "hsl(227, 8%, 94%)"],
        "fill-opacity": 0.8,
    },
}


def road_kinds(layer_id):
    if not layer_id.startswith(("road_", "tunnel_", "bridge_")) or "rail" in layer_id:
        return None
    name = layer_id.removesuffix("_casing")
    for ending, kinds in LAYER_KINDS:
        if name.endswith(ending):
            return kinds
    return None


def make_street() -> dict:
    request = urllib.request.Request(LIBERTY_URL, headers={"User-Agent": "WanderLog"})
    with urllib.request.urlopen(request) as response:
        style = json.load(response)
    style["name"] = "WanderLog street (Liberty, AWS Standard look)"
    style["sources"]["openmaptiles"]["url"] = TILES_URL
    for layer in style["layers"]:
        layer_id = layer["id"]
        paint = layer.setdefault("paint", {})
        if layer_id in HIDDEN:
            layer.setdefault("layout", {})["visibility"] = "none"
        if layer_id == "park":
            # OpenFreeMap's park layer also holds historic districts, which AWS leaves blank.
            layer["filter"] = ["match", ["get", "class"],
                               ["national_park", "nature_reserve", "protected_area", "conservation"],
                               True, False]
        if layer_id == "landuse_school":
            # AWS colors universities like schools.
            layer["filter"] = ["match", ["get", "class"],
                               ["school", "university", "college", "kindergarten"], True, False]
        if layer_id.startswith("waterway_") and layer["type"] == "line":
            paint["line-color"] = WATER
        if layer_id.startswith("poi_r"):
            paint.update({"text-color": POI_TEXT, "text-halo-color": TEXT_HALO})
        if layer_id in STREET_NAMES:
            # AWS: small capitals, and only the biggest streets named when zoomed out.
            minzoom, size = STREET_NAMES[layer_id]
            layer["minzoom"] = minzoom
            layer["layout"].update({"text-transform": "uppercase", "symbol-spacing": 300,
                                    "text-size": ["interpolate", ["linear"], ["zoom"], *size]})
            paint.update({"text-color": "hsl(0, 1%, 32%)", "text-halo-color": WHITE,
                          "text-halo-width": 1.5, "text-halo-blur": 0.75})
            if layer_id == "highway-name-major":
                layer["filter"] = ["step", ["zoom"],
                                   ["match", ["get", "class"], ["trunk", "primary"], True, False],
                                   14, ["match", ["get", "class"],
                                        ["trunk", "primary", "secondary", "tertiary"], True, False]]
        if layer["type"] == "line" and "rail" in layer_id and not layer_id.endswith("hatching"):
            # AWS shows rail lines from zoom 11.5, thin and gray.
            paint.update({"line-color": RAIL,
                          "line-width": ["interpolate", ["linear"], ["zoom"], 15, 1, 17, 1.5, 20, 2],
                          "line-opacity": ["interpolate", ["linear"], ["zoom"], 11.5, 0, 12, 1]})
            layer["minzoom"] = 11.5
        elif layer["type"] == "line" and "rail" in layer_id:
            paint["line-color"] = RAIL
        if layer_id.endswith("path_pedestrian") and layer["type"] == "line":
            # AWS: dotted blue-gray footpaths from zoom 15.
            paint.update({"line-color": "hsl(218, 20%, 80%)", "line-dasharray": [0.03, 1.75],
                          "line-width": ["interpolate", ["linear"], ["zoom"],
                                         15, 1.5, 16, 1.75, 17, 2.5, 18, 3.5, 19, 5, 20, 8]})
            layer.setdefault("layout", {})["line-cap"] = "round"
            layer["minzoom"] = 15
        if layer_id in ("label_city", "label_city_capital"):
            layer["layout"]["text-font"] = ["Noto Sans Bold"]  # AWS names cities in bold
        kinds = road_kinds(layer_id)
        if kinds is not None and layer["type"] == "line":
            restyle_road(layer, kinds)
        paint.update(AREAS.get(layer_id, {}))
    position = next(i for i, l in enumerate(style["layers"]) if l["id"] == "landuse_residential")
    style["layers"].insert(position + 1, BUSINESS_LAND)
    return style


def main() -> None:
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(make_street(), indent=1) + "\n", "utf-8")
    print("wrote", OUT)


if __name__ == "__main__":
    main()
