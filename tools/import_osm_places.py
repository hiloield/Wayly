"""Update the Uralsk catalog from OpenStreetMap via Overpass.

Catalog data © OpenStreetMap contributors, distributed under the ODbL.
https://www.openstreetmap.org/copyright
"""

import argparse
from collections import Counter
import json
from pathlib import Path
import tempfile
from urllib.parse import urlencode
from urllib.request import Request, urlopen


RELATION_ID = 3767383
OVERPASS_ENDPOINT = "https://ovp.dresel.systems/api-as/interpreter"
DEFAULT_OUTPUT = Path(__file__).resolve().parents[1] / "app/src/main/assets/places.json"

# The same tag rules select Overpass objects and assign categories to the catalog.
# Transport platforms require bus=yes to exclude railway platforms.
PLACE_RULES = (
    ("stop", "highway", {"bus_stop": "Автобусная остановка"}, None),
    ("stop", "public_transport", {"platform": "Автобусная остановка"}, ("bus", "yes")),
    ("stop", "amenity", {"bus_station": "Автостанция"}, None),
    ("pharmacy", "amenity", {"pharmacy": "Аптека"}, None),
    ("pharmacy", "healthcare", {"pharmacy": "Аптека"}, None),
    ("food", "amenity", {
        "cafe": "Кафе",
        "restaurant": "Ресторан",
        "fast_food": "Фастфуд",
        "food_court": "Фуд-корт",
        "ice_cream": "Кафе-мороженое",
    }, None),
    ("leisure", "leisure", {
        "park": "Парк",
        "garden": "Сад",
        "playground": "Детская площадка",
        "nature_reserve": "Природный заказник",
        "recreation_ground": "Зона отдыха",
        "water_park": "Аквапарк",
    }, None),
    ("leisure", "amenity", {"cinema": "Кинотеатр"}, None),
    ("attraction", "tourism", {
        "attraction": "Достопримечательность",
        "museum": "Музей",
        "gallery": "Галерея",
        "viewpoint": "Смотровая площадка",
        "zoo": "Зоопарк",
        "theme_park": "Парк развлечений",
    }, None),
    ("attraction", "historic", {
        "monument": "Памятник",
        "memorial": "Мемориал",
        "archaeological_site": "Археологический памятник",
        "castle": "Замок",
        "ruins": "Руины",
    }, None),
    ("attraction", "amenity", {"theatre": "Театр"}, None),
)


def overpass_query():
    selectors = []
    for _, tag, labels, required_tag in PLACE_RULES:
        values = "|".join(labels)
        extra_filter = f"[{required_tag[0]}={required_tag[1]}]" if required_tag else ""
        selectors.append(f'  nwr[{tag}~"^({values})$"]{extra_filter}(area.city);')
    selectors = "\n".join(selectors)
    return f"""[out:json][timeout:25];
rel({RELATION_ID});
map_to_area->.city;
(
{selectors}
);
out center;"""


def fetch_osm(endpoint):
    query = urlencode({"data": overpass_query()})
    request = Request(f"{endpoint}?{query}", headers={
        "Accept": "application/json",
        "User-Agent": "UralskCityGuideCoursework/0.1",
    })
    with urlopen(request, timeout=45) as response:
        return json.load(response)


def classify(tags):
    for category, key, labels, required_tag in PLACE_RULES:
        if required_tag and tags.get(required_tag[0]) != required_tag[1]:
            continue
        label = labels.get(tags.get(key))
        if label:
            return category, label
    return None, None


def convert_places(elements):
    for element in elements:
        tags = element.get("tags", {})
        if tags.get("access") in {"no", "private"} or tags.get("disused") == "yes":
            continue

        category, category_label = classify(tags)
        coordinates = element.get("center", element)
        if category is None or "lat" not in coordinates or "lon" not in coordinates:
            continue

        name = (
            tags.get("name:ru", "").strip()
            or tags.get("name", "").strip()
            or tags.get("name:kk", "").strip()
            or tags.get("name:en", "").strip()
            or category_label
        )
        street = (
            tags.get("addr:street:ru", "").strip()
            or tags.get("addr:street", "").strip()
            or tags.get("addr:place", "").strip()
        )
        number = tags.get("addr:housenumber", "").strip()
        description = tags.get("description:ru", "").strip() or tags.get("description", "").strip()
        place = {
            "id": f"osm-{element['type']}-{element['id']}",
            "name": name,
            "category": category,
            "latitude": coordinates["lat"],
            "longitude": coordinates["lon"],
        }
        if street:
            place["address"] = ", ".join(filter(None, (street, number)))
        if description:
            place["description"] = description
        yield place


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, help="read an existing Overpass JSON response")
    parser.add_argument("--endpoint", default=OVERPASS_ENDPOINT, help="Overpass interpreter URL")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help="destination JSON file")
    args = parser.parse_args()

    if args.input:
        data = json.loads(args.input.read_text(encoding="utf-8"))
    else:
        data = fetch_osm(args.endpoint)
    if data.get("remark"):
        raise SystemExit(f"Overpass returned a partial result: {data['remark']}")

    places = sorted(convert_places(data["elements"]), key=lambda place: (
        place["category"], place["name"].casefold(), place["id"],
    ))
    category_counts = Counter(place["category"] for place in places)
    expected_categories = {rule[0] for rule in PLACE_RULES}
    if category_counts.keys() != expected_categories:
        raise SystemExit(f"Missing categories: {', '.join(sorted(expected_categories - category_counts.keys()))}")
    if len({place["id"] for place in places}) != len(places):
        raise SystemExit("Duplicate OpenStreetMap identifiers in the response")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=args.output.parent) as directory:
        temporary_path = Path(directory) / args.output.name
        payload = json.dumps(places, ensure_ascii=False, indent=2) + "\n"
        temporary_path.write_text(payload, encoding="utf-8", newline="\n")
        temporary_path.replace(args.output)

    print(f"OSM snapshot: {data.get('osm3s', {}).get('timestamp_osm_base', 'unknown')}")
    print(f"Wrote {len(places)} places")
    for category, count in sorted(category_counts.items()):
        print(f"{category}: {count}")


if __name__ == "__main__":
    main()
