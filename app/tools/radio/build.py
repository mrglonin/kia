#!/usr/bin/env python3
"""Run python3 tools/radio/build.py from apk/app with kotlinc and Java 17+ on PATH.
Build only from public Radiopedia pages already included in radio_cities.tsv.
No copy of the articles is shipped. The parser is the one in the Android client.
"""
import datetime
import json
import pathlib
import subprocess
import tempfile
import urllib.parse
import urllib.request

MAIN = pathlib.Path(__file__).resolve().parents[2] / "app/src/main"
ASSETS = MAIN / "assets"
API = "https://radiopedia.fandom.com/ru/api.php?"
PARSER = MAIN / "java/kia/app/media/domain/RadioDirectoryParser.kt"

RUNNER = """
package kia.app.media.domain
import java.io.File

fun main(args: Array<String>) {
    for (file in args) {
        val stations = RadioDirectoryParser.stations(File(file).readText())
        require(stations.isNotEmpty()) { "No stations in $file" }
        println(stations.entries.sortedBy { it.key.toDouble() }.joinToString("\\t") { "${it.key}=${it.value}" })
    }
}
"""


def build():
    cities = [row.split("\t") for row in (ASSETS / "radio_cities.tsv").read_text(encoding="utf8").splitlines()]
    assert len({row[0] for row in cities}) == len(cities)
    with tempfile.TemporaryDirectory() as tmp:
        directory = pathlib.Path(tmp)
        runner = directory / "Extract.kt"
        runner.write_text(RUNNER, encoding="utf8")
        jar = directory / "extract.jar"
        subprocess.run(["kotlinc", PARSER, runner, "-include-runtime", "-d", jar], check=True)
        articles = []
        for i in range(0, len(cities), 10):
            batch = cities[i:i + 10]
            params = dict(action="query", format="json", prop="revisions", rvprop="ids|content",
                          rvslots="main", titles="|".join(row[3] for row in batch))
            request = urllib.request.Request(API + urllib.parse.urlencode(params),
                                             headers={"User-Agent": "KiaRadioDirectory"})
            with urllib.request.urlopen(request, timeout=30) as response:
                pages = json.load(response)["query"]["pages"]
            revisions = {p["title"]: p["revisions"][0] for p in pages.values()}
            for city, _, _, title in batch:
                rev = revisions[title]
                path = directory / city
                path.write_text(rev["slots"]["main"]["*"], encoding="utf8")
                articles.append((city, rev["revid"], path))

        result = subprocess.run(["java", "-jar", jar, *(r[2] for r in articles)],
                                stdout=subprocess.PIPE, encoding="utf8", check=True)
        rows = result.stdout.splitlines()
        assert len(rows) == len(cities)
        lines = [
            "# Радиопедия, авторы страниц городов. Выборка частот FM и названий на " + str(datetime.date.today()),
            "# CC BY-SA https://www.fandom.com/ru/licensing-ru",
            "# Город, ссылка на редакцию источника, частота в МГц=название. Обновление через tools/radio/build.py",
        ]
        for (city, revision, _), row in zip(articles, rows):
            lines.append(f"{city}\thttps://radiopedia.fandom.com/ru/index.php?oldid={revision}\t{row}")
        (ASSETS / "radio_stations.tsv").write_text("\n".join(lines) + "\n", encoding="utf8")
        print(len(rows), "cities,", sum(len(row.split("\t")) for row in rows), "stations")


if __name__ == "__main__":
    build()
