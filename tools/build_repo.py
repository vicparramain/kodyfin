"""Build the Kodi repository published on GitHub Pages.

Usage: python tools/build_repo.py [output_dir]      (default build/repo)

For every add-on in addons/: a zip per version (<id>/<id>-<version>.zip, with the
add-on folder inside, as Kodi expects) and the assets its addon.xml declares, so
Kodi can show them before installing. Then addons.xml, addons.xml.md5, and an
index.html linking the repository zip, which Kodi's file browser can open when
the Pages URL is added as a source.

Kodi only updates an add-on when its version goes up: bump addon.xml to publish.
"""

import hashlib
import shutil
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
ADDONS = REPO / "addons"
SKIP = {"__pycache__"}


def addon_dirs():
    for path in sorted(ADDONS.iterdir()):
        if (path / "addon.xml").exists():
            yield path


def zip_addon(source, target):
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
        for file in sorted(source.rglob("*")):
            if file.is_file() and not SKIP & set(file.parts) and file.suffix != ".pyc":
                archive.write(file, "{}/{}".format(source.name, file.relative_to(source).as_posix()))


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else REPO / "build" / "repo"
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True)
    entries = []
    repository_zip = None
    for source in addon_dirs():
        root = ET.parse(source / "addon.xml").getroot()
        addon_id, version = root.get("id"), root.get("version")
        if addon_id != source.name:
            sys.exit(f"{source.name}: addon.xml id is {addon_id}")
        folder = out / addon_id
        folder.mkdir()
        zip_name = f"{addon_id}-{version}.zip"
        zip_addon(source, folder / zip_name)
        for asset in root.iter("assets"):
            for item in asset:
                if item.text and (source / item.text).exists():
                    target = folder / item.text
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copy2(source / item.text, target)
        entries.append((source / "addon.xml").read_text(encoding="utf-8").split("?>", 1)[-1].strip())
        if addon_id == "repository.kodyfin":
            repository_zip = f"{addon_id}/{zip_name}"
        print(f"{addon_id} {version}")

    addons_xml = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<addons>\n{}\n</addons>\n'.format(
        "\n".join(entries))
    (out / "addons.xml").write_text(addons_xml, encoding="utf-8", newline="\n")
    (out / "addons.xml.md5").write_text(hashlib.md5(addons_xml.encode("utf-8")).hexdigest(), encoding="utf-8")
    if repository_zip:
        name = repository_zip.split("/")[-1]
        # Kodi's file browser lists a link of this page only when its text is its path
        # (CHTTPDirectory's NameMatchesLink): the page links the zip's copy at the root.
        (out / "index.html").write_text(
            "<!doctype html>\n<html><head><meta charset=\"utf-8\"><title>Kodyfin</title></head><body>\n"
            "<h1>Kodyfin</h1>\n<p>Kodi repository. In Kodi, add this page as a file source and install:</p>\n"
            "<a href=\"{0}\">{0}</a>\n</body></html>\n".format(name), encoding="utf-8", newline="\n")
        shutil.copy2(out / repository_zip, out / name)
    print(f"{len(entries)} add-ons -> {out}")


if __name__ == "__main__":
    main()
