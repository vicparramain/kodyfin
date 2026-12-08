"""Builds the screensaver's offline place finder (Tus fotos' captions: "Valencia · agosto de 2024") from GeoNames.

Reverse geocoding on the TV itself, so a photo's coordinates never leave it (the household's rule, 8 December 2026):
the places of GeoNames' cities1000 list (CC BY 4.0, credited in Acerca de) that a photo of the household's is likely to
be near, every town of Spain, Portugal and Andorra, Europe's and North Africa's of 15,000 people or more, and the
world's of 100,000 or more and its capitals, with the Spanish names of the foreign cities that have one.

    python native/tools/dream_places.py            # downloads cities1000.zip to the system's temp folder, writes the asset
    python native/tools/dream_places.py --check    # only says how many places and how big

The asset, native/app/src/main/assets/dream/places.tsv.gz, holds one place a line, sorted by latitude:
name, Spanish name (empty when the same), latitude in thousandths of a degree as the difference from the line before,
longitude in thousandths, the size class (the population's order of magnitude less 3, 0 to 6), and the country's code
(with Spain's region code after it). dream/Places.kt reads it."""

import gzip
import io
import math
import os
import sys
import tempfile
import urllib.request
import zipfile

SOURCE = "https://download.geonames.org/export/dump/cities1000.zip"
ASSET = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "dream", "places.tsv.gz")

IBERIA = {"ES", "PT", "AD", "GI"}
EUROPE = {"FR", "IT", "DE", "GB", "NL", "BE", "CH", "AT", "IE", "GR", "DK", "SE", "NO", "FI", "IS", "CZ", "PL", "HU", "HR",
          "SI", "SK", "MT", "LU", "MC", "SM", "VA", "LI", "EE", "LV", "LT", "RO", "BG", "CY", "ME", "AL", "MK", "BA", "RS",
          "TR", "MA", "TN", "DZ"}
EUROPE_MIN = 15000
WORLD_MIN = 100000
# Sections of a town, historical and abandoned places: never a photo's place
SKIP_CODES = {"PPLX", "PPLH", "PPLQ", "PPLW"}

# The Spanish names of foreign places where Spanish says them otherwise (by GeoNames' name and country)
SPANISH = {
    ("London", "GB"): "Londres", ("Edinburgh", "GB"): "Edimburgo", ("Dublin", "IE"): "Dublín", ("Cardiff", "GB"): "Cardiff",
    ("Paris", "FR"): "París", ("Marseille", "FR"): "Marsella", ("Bordeaux", "FR"): "Burdeos", ("Toulouse", "FR"): "Toulouse",
    ("Nice", "FR"): "Niza", ("Strasbourg", "FR"): "Estrasburgo", ("Avignon", "FR"): "Aviñón", ("Bayonne", "FR"): "Bayona",
    ("Perpignan", "FR"): "Perpiñán", ("Lyon", "FR"): "Lyon", ("Lille", "FR"): "Lille", ("Nantes", "FR"): "Nantes",
    ("Rome", "IT"): "Roma", ("Milan", "IT"): "Milán", ("Naples", "IT"): "Nápoles", ("Turin", "IT"): "Turín",
    ("Florence", "IT"): "Florencia", ("Venice", "IT"): "Venecia", ("Genoa", "IT"): "Génova", ("Bologna", "IT"): "Bolonia",
    ("Padova", "IT"): "Padua",
    ("Munich", "DE"): "Múnich", ("Köln", "DE"): "Colonia", ("Berlin", "DE"): "Berlín", ("Hamburg", "DE"): "Hamburgo",
    ("Frankfurt am Main", "DE"): "Fráncfort", ("Dresden", "DE"): "Dresde", ("Nuremberg", "DE"): "Núremberg",
    ("Aachen", "DE"): "Aquisgrán", ("Mainz", "DE"): "Maguncia", ("Trier", "DE"): "Tréveris", ("Leipzig", "DE"): "Leipzig",
    ("Vienna", "AT"): "Viena", ("Salzburg", "AT"): "Salzburgo", ("Geneva", "CH"): "Ginebra", ("Zürich", "CH"): "Zúrich",
    ("Basel", "CH"): "Basilea", ("Bern", "CH"): "Berna", ("Luzern", "CH"): "Lucerna", ("Lausanne", "CH"): "Lausana",
    ("Brussels", "BE"): "Bruselas", ("Antwerp", "BE"): "Amberes", ("Gent", "BE"): "Gante", ("Brugge", "BE"): "Brujas",
    ("Amsterdam", "NL"): "Ámsterdam", ("The Hague", "NL"): "La Haya", ("Luxembourg", "LU"): "Luxemburgo",
    ("Copenhagen", "DK"): "Copenhague", ("Stockholm", "SE"): "Estocolmo", ("Gothenburg", "SE"): "Gotemburgo",
    ("Reykjavík", "IS"): "Reikiavik", ("Prague", "CZ"): "Praga", ("Warsaw", "PL"): "Varsovia", ("Kraków", "PL"): "Cracovia",
    ("Budapest", "HU"): "Budapest", ("Bucharest", "RO"): "Bucarest", ("Athens", "GR"): "Atenas", ("Thessaloníki", "GR"): "Tesalónica",
    ("Belgrade", "RS"): "Belgrado", ("Istanbul", "TR"): "Estambul", ("Moscow", "RU"): "Moscú", ("Saint Petersburg", "RU"): "San Petersburgo",
    ("Lisbon", "PT"): "Lisboa", ("Porto", "PT"): "Oporto", ("Marrakesh", "MA"): "Marrakech", ("Tangier", "MA"): "Tánger",
    ("Fes", "MA"): "Fez", ("Casablanca", "MA"): "Casablanca", ("Tunis", "TN"): "Túnez", ("Cairo", "EG"): "El Cairo",
    ("Alexandria", "EG"): "Alejandría", ("Jerusalem", "IL"): "Jerusalén", ("New York City", "US"): "Nueva York",
    ("Philadelphia", "US"): "Filadelfia", ("New Orleans", "US"): "Nueva Orleans", ("Mexico City", "MX"): "Ciudad de México",
    ("Havana", "CU"): "La Habana", ("Tokyo", "JP"): "Tokio", ("Kyoto", "JP"): "Kioto", ("Beijing", "CN"): "Pekín",
    ("Seoul", "KR"): "Seúl", ("Singapore", "SG"): "Singapur", ("Cape Town", "ZA"): "Ciudad del Cabo",
    ("Rio de Janeiro", "BR"): "Río de Janeiro", ("Québec", "CA"): "Quebec", ("Montréal", "CA"): "Montreal",
    ("Stuttgart", "DE"): "Stuttgart", ("Bremen", "DE"): "Bremen", ("Hannover", "DE"): "Hannover",
}


def read_rows(zip_path):
    with zipfile.ZipFile(zip_path) as z, z.open("cities1000.txt") as f:
        for line in io.TextIOWrapper(f, encoding="utf-8"):
            p = line.rstrip("\n").split("\t")
            yield {"name": p[1], "lat": float(p[4]), "lon": float(p[5]), "code": p[7], "cc": p[8], "admin1": p[10],
                   "pop": int(p[14] or 0)}


def kept(row):
    if row["code"] in SKIP_CODES:
        return False
    if row["cc"] in IBERIA:
        return True
    if row["cc"] in EUROPE:
        return row["pop"] >= EUROPE_MIN
    return row["pop"] >= WORLD_MIN or row["code"] == "PPLC"


def size_class(population):
    return min(6, max(0, int(math.log10(max(population, 1000))) - 3))


def build(zip_path):
    rows = sorted((r for r in read_rows(zip_path) if kept(r)), key=lambda r: (r["lat"], r["lon"]))
    lines, last = [], 0
    for r in rows:
        lat = round(r["lat"] * 1000)
        lon = round(r["lon"] * 1000)
        spanish = SPANISH.get((r["name"], r["cc"]), "")
        region = r["admin1"] if r["cc"] == "ES" else ""
        name = r["name"].replace("\t", " ")
        lines.append("%s\t%s\t%d\t%d\t%d\t%s%s\n" % (name, spanish if spanish != name else "", lat - last, lon,
                                                   size_class(r["pop"]), r["cc"], region))
        last = lat
    return "".join(lines).encode("utf-8"), len(rows)


def main():
    check = "--check" in sys.argv
    folder = os.path.join(tempfile.gettempdir(), "vesper-geonames")
    os.makedirs(folder, exist_ok=True)
    zip_path = os.path.join(folder, "cities1000.zip")
    if not os.path.isfile(zip_path):
        request = urllib.request.Request(SOURCE, headers={"User-Agent": "vesper-tools"})
        with urllib.request.urlopen(request, timeout=120) as response, open(zip_path, "wb") as out:
            out.write(response.read())
    data, count = build(zip_path)
    packed = gzip.compress(data, 9, mtime=0)
    print("%d places, %d bytes, %d gzipped" % (count, len(data), len(packed)))
    if check:
        return
    os.makedirs(os.path.dirname(ASSET), exist_ok=True)
    with open(ASSET, "wb") as out:
        out.write(packed)
    print("written", os.path.relpath(ASSET))


if __name__ == "__main__":
    main()
