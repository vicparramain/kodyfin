"""Inicio's YouTube row (?row=youtube): the videos of YouTube's recommended channel on the TV, as the
companion syncs them into its file (kodyfin.apps.read_youtube). default.py runs this without the router:
no server, no login, only the companion's file. Each card opens YouTube on its video from the skin itself,
as another service's card in Seguir viendo does (Rows.xml: StartAndroidActivity with the card's launch
property, the service told first), and on a computer nothing opens. An old companion (0.8.0) gives no
channel per video: the card then says YouTube and the video's length.
"""

import urllib.parse

import xbmcaddon
import xbmcvfs

from kodyfin import apps, present
from resources.lib.fastpage import Item

PLUGIN = "plugin.video.kodyfin"
BASE = "plugin://{}/".format(PLUGIN)
OPENS = 31025  # "OK opens it in YouTube."
YOUTUBE = "YouTube"


class Words(present.Texts):
    """What the cards say: Kodyfin's minutes and hours, in the plugin's strings."""


def words(addon):
    texts = Words()
    string = addon.getLocalizedString
    for name, string_id in (("minutes", 30007), ("hours_minutes", 30008), ("hours", 30231)):
        value = string(string_id)
        if value:
            setattr(texts, name, value)
    return texts


def card(video, texts, opens):
    """(path, Item, folder) of a video: its picture cropped to the card, its title, channel and length under
    it, and in the hero its title, channel and length and what OK does. A path of its own, its row: a row
    listed again keeps the focus on the same video."""
    length = present.duration_text(video.duration / 1000.0, texts) if video.duration >= 1000 else ""
    listed = Item(video.title, offscreen=True)
    if video.image:
        listed.setArt({"landscape": video.image, "thumb": video.image})
    sub = texts.separator.join(part for part in (video.author or YOUTUBE, length) if part)
    listed.setProperties({
        "kind": "service", "service": YOUTUBE, "package": apps.YOUTUBE_TV, "launch": apps.youtube_launch(video),
        # Under the card (board L20): its title, then the channel and the length; in the hero the same line
        "chip": video.title, "sub": sub, "meta": sub, "plot": opens,
        # Its picture carries no title (a video's frame): the title shows in the hero, and over the tone
        # when there is no picture
        "titlemode": "text" if not video.image else "none", "titlesize": present.title_size(video.title),
        "tone": present.tone({"Id": "youtube-{}".format(video.row)}),
    })
    tag = listed.getVideoInfoTag()
    tag.setTitle(video.title)
    tag.setMediaType("video")
    listed.setProperty("IsPlayable", "false")
    return BASE + "?action=noop&youtube=" + urllib.parse.quote(str(video.row), safe=""), listed, False


def run(argv):
    from resources.lib import fastpage
    handle = int(argv[1])
    addon = xbmcaddon.Addon(PLUGIN)
    profile = xbmcvfs.translatePath("special://profile/addon_data/{}/".format(PLUGIN))
    _, videos = apps.read_youtube(apps.cards_folder(profile))
    texts, opens = words(addon), addon.getLocalizedString(OPENS)
    listed = [card(video, texts, opens) for video in videos]
    fastpage.finish(handle, [item.data(path, folder) for path, item, folder in listed], content=False)
