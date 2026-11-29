"""Record sanitised Jellyfin responses as test fixtures (tests/fixtures/*.json).

Usage: python tools/record_fixtures.py [name ...]   (all fixtures by default)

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
        "CollectionType", "MediaType", "IsFolder", "OfficialRating", "Genres", "Status", "ChildCount", "Width",
        "Height", "MediaSourceCount"}
# Dates say when someone added or watched something: every one becomes this, keeping the shape.
FAKE_DATE = "2025-03-12T00:00:00.0000000Z"
DATES = {"PremiereDate", "EndDate", "DateLastMediaAdded"}
STREAM_KEYS = ("Type", "Codec", "Width", "Height", "VideoRange", "VideoRangeType", "Channels", "Language")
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
        kind = {"Episode": "Episode", "Season": "Season"}.get(item.get("Type"), "Title")
        out["Name"] = item["Name"] if keep_name else fakes.name(item["Name"], kind)
    for key in DATES & item.keys():
        out[key] = FAKE_DATE
    if "People" in item:
        out["People"] = [dict({"Id": fakes.id(person.get("Id")), "Name": fakes.name(person.get("Name"), "Person"),
                               "Type": person.get("Type")},
                              **({"Role": fakes.name(person["Role"], "Role")} if person.get("Role") else {}),
                              **({"PrimaryImageTag": fakes.tag(person["PrimaryImageTag"])}
                                 if person.get("PrimaryImageTag") else {}))
                         for person in item["People"]]
    if "RemoteTrailers" in item:
        out["RemoteTrailers"] = [{"Url": "https://www.youtube.com/watch?v=fakeTrail{:02d}".format(index),
                                  "Name": "Trailer"} for index, _ in enumerate(item["RemoteTrailers"], 1)]
    if "MediaSources" in item:
        out["MediaSources"] = [{"Id": fakes.id(source.get("Id")), "Bitrate": source.get("Bitrate"),
                                "MediaStreams": [{key: stream[key] for key in STREAM_KEYS if key in stream}
                                                 for stream in source.get("MediaStreams") or []
                                                 if stream.get("Type") in ("Video", "Audio")]}
                               for source in item["MediaSources"]]
    if "SeriesName" in item:
        out["SeriesName"] = fakes.name(item["SeriesName"], "Series")
    if item.get("Overview"):
        out["Overview"] = "Overview."
    if "ProviderIds" in item:
        out["ProviderIds"] = {source: str(100000 + int(fakes.id(value), 16)) for source, value in
                              item["ProviderIds"].items()}
    if "UserData" in item:
        out["UserData"] = {key: item["UserData"][key] for key in ("PlaybackPositionTicks", "PlayedPercentage",
                                                                  "Played", "UnplayedItemCount")
                           if key in item["UserData"]}
    if "MediaStreams" in item:
        out["MediaStreams"] = [{key: stream[key] for key in ("Type", "Width", "Height", "VideoRangeType")
                                if key in stream} for stream in item["MediaStreams"] if stream.get("Type") == "Video"]
    return out


def main():
    wanted = set(sys.argv[1:])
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
    # Item pages: the newest 4K film, and the series of the first next-up episode.
    k4 = next((view for view in views if "4K" in (view.get("Name") or "")), first_movies)
    movie_id = server.get("/Items/Latest", userId=user, parentId=k4["Id"], limit=1, includeItemTypes="Movie")[0]["Id"]
    next_up = responses["next_up"][0]
    series_id = next_up["SeriesId"]
    responses.update({
        "movie": server.get(f"/Items/{movie_id}", userId=user),
        "similar": server.get(f"/Items/{movie_id}/Similar", userId=user, limit=12, fields=FIELDS)["Items"],
        "series": server.get(f"/Items/{series_id}", userId=user),
        "seasons": server.get(f"/Shows/{series_id}/Seasons", userId=user, enableUserData="true",
                              fields="ChildCount,DateLastMediaAdded")["Items"],
        "episodes": server.get(f"/Shows/{series_id}/Episodes", userId=user, seasonId=next_up["SeasonId"],
                               fields="Overview,MediaStreams,RemoteTrailers,MediaSourceCount",
                               enableUserData="true")["Items"],
        "next_episode": server.get("/Shows/NextUp", userId=user, seriesId=series_id, limit=1, fields=FIELDS,
                                   enableResumable="true", enableUserData="true")["Items"][0],
    })
    # Pelis and Series rows: the newest films of the 4K library, the series of the first
    # series library with the newest episodes (as kodyfin.jellyfin.Client.library_items asks).
    first_shows = next(view for view in views if view.get("CollectionType") == "tvshows")
    for name, library, kind, sort in (("library_movies", k4, "Movie", "DateCreated,SortName"),
                                      ("library_shows", first_shows, "Series", "DateLastContentAdded,SortName")):
        responses[name] = server.get("/Items", userId=user, parentId=library["Id"], recursive="true",
                                     includeItemTypes=kind, sortBy=sort, sortOrder="Descending,Ascending", limit=20,
                                     fields=FIELDS, enableUserData="true", imageTypeLimit=1)["Items"]

    OUT.mkdir(parents=True, exist_ok=True)
    for name, items in responses.items():
        if wanted and name not in wanted:
            continue
        if isinstance(items, dict):
            items = sanitise(items, fakes)
        elif name != "views":
            items = [sanitise(item, fakes) for item in items]
        (OUT / f"{name}.json").write_text(json.dumps(items, indent=1, ensure_ascii=False) + "\n",
                                          encoding="utf-8", newline="\n")
        print(f"{name}: {len(items) if isinstance(items, list) else 'one item'}")


if __name__ == "__main__":
    main()
