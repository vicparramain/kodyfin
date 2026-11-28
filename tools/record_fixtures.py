"""Record sanitised Jellyfin responses as test fixtures (tests/fixtures/*.json).

Usage: python tools/record_fixtures.py

Real responses show someone's viewing history, so nothing identifying survives:
ids, names, overviews, provider ids and image tags become stable fakes, dates
are dropped, and only the fields the code reads are kept. Library names stay;
they are already in docs/spec.md and the prefix tests need them.
"""

import json
import sys

from devenv import REPO, Jellyfin

sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
from kodyfin.jellyfin import FIELDS  # noqa: E402

OUT = REPO / "tests" / "fixtures"
KEEP = {"Type", "IndexNumber", "ParentIndexNumber", "ProductionYear", "CommunityRating", "RunTimeTicks",
        "CollectionType", "MediaType", "IsFolder"}
IDS = {"Id", "SeriesId", "SeasonId", "ParentBackdropItemId", "ParentThumbItemId", "ParentLogoItemId",
       "ParentPrimaryImageItemId"}
TAGS = {"SeriesPrimaryImageTag", "ParentThumbImageTag", "ParentLogoImageTag", "ParentPrimaryImageTag"}
TAG_LISTS = {"BackdropImageTags", "ParentBackdropImageTags"}


class Fakes:
    """Stable replacements, so links between items (SeriesId and so on) still hold."""

    def __init__(self):
        self.values = {}

    def get(self, kind, real, make):
        key = (kind, real)
        if key not in self.values:
            count = sum(1 for k in self.values if k[0] == kind) + 1
            self.values[key] = make(count)
        return self.values[key]

    def id(self, real):
        return self.get("id", real, lambda n: "%032x" % n)

    def tag(self, real):
        return self.get("tag", real, lambda n: "%032x" % (0xA000 + n))

    def name(self, real, kind):
        return self.get(kind, real, lambda n: "{} {}".format(kind, n))


def sanitise(item, fakes, keep_name=False):
    out = {key: item[key] for key in KEEP if key in item}
    for key in IDS & item.keys():
        out[key] = fakes.id(item[key])
    for key in TAGS & item.keys():
        out[key] = fakes.tag(item[key])
    for key in TAG_LISTS & item.keys():
        out[key] = [fakes.tag(tag) for tag in item[key]]
    if "ImageTags" in item:
        out["ImageTags"] = {kind: fakes.tag(tag) for kind, tag in item["ImageTags"].items()}
    if "Name" in item:
        out["Name"] = item["Name"] if keep_name else fakes.name(
            item["Name"], "Episode" if item.get("Type") == "Episode" else "Title")
    if "SeriesName" in item:
        out["SeriesName"] = fakes.name(item["SeriesName"], "Series")
    if item.get("Overview"):
        out["Overview"] = "Overview."
    if "ProviderIds" in item:
        out["ProviderIds"] = {source: str(100000 + int(fakes.id(value), 16)) for source, value in
                              item["ProviderIds"].items()}
    if "UserData" in item:
        out["UserData"] = {key: item["UserData"][key] for key in ("PlaybackPositionTicks", "PlayedPercentage",
                                                                  "Played") if key in item["UserData"]}
    if "MediaStreams" in item:
        out["MediaStreams"] = [{key: stream[key] for key in ("Type", "Width", "Height", "VideoRangeType")
                                if key in stream} for stream in item["MediaStreams"] if stream.get("Type") == "Video"]
    return out


def main():
    server = Jellyfin()
    user = server.get("/Users/Me")["Id"]
    fakes = Fakes()
    views = server.get("/UserViews", userId=user)["Items"]
    first_movies = next(view for view in views if view.get("CollectionType") == "movies")
    responses = {
        "views": [sanitise(view, fakes, keep_name=True) for view in views],
        "resume": server.get("/UserItems/Resume", userId=user, limit=20, mediaTypes="Video", fields=FIELDS,
                             enableUserData="true", imageTypeLimit=1)["Items"],
        "next_up": server.get("/Shows/NextUp", userId=user, limit=20, fields=FIELDS, enableResumable="false",
                              enableRewatching="false", enableUserData="true", imageTypeLimit=1)["Items"],
        "latest_movies": server.get("/Items/Latest", userId=user, parentId=first_movies["Id"], limit=20,
                                    includeItemTypes="Movie", fields=FIELDS, enableUserData="true",
                                    imageTypeLimit=1),
    }
    OUT.mkdir(parents=True, exist_ok=True)
    for name, items in responses.items():
        if name != "views":
            items = [sanitise(item, fakes) for item in items]
        (OUT / f"{name}.json").write_text(json.dumps(items, indent=1, ensure_ascii=False) + "\n",
                                          encoding="utf-8", newline="\n")
        print(f"{name}: {len(items)} items")


if __name__ == "__main__":
    main()
