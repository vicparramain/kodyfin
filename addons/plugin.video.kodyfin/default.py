import sys

QUERY = sys.argv[2] if len(sys.argv) > 2 else ""


def on_app_tile():
    from resources.lib import appsrow

    return bool(appsrow.focused_tile())


def on_youtube_card():
    """The focus on a video of Inicio's YouTube row (Home's 5010). Infolabels only: no GUI lock."""
    import xbmc

    return xbmc.getInfoLabel("System.CurrentControlId") == "5010"


def on_live_card():
    """The focus on a channel of En directo (Inicio's 5030, the page's rows). Infolabels only: no GUI lock."""
    import xbmc

    focused = xbmc.getInfoLabel("System.CurrentControlId")
    return focused.isdigit() and xbmc.getInfoLabel("Container({}).ListItem.Property(kind)".format(focused)) == "live"


def on_service_card():
    """The focus on another service's card in Seguir viendo (Home's 5000, the one control of that id): its
    menu needs neither the router nor a login. Infolabels only, which take no GUI lock."""
    import xbmc

    return xbmc.getInfoLabel("System.CurrentControlId") == "5000" and \
        xbmc.getInfoLabel("Container(5000).ListItem.Property(kind)") == "service"


if sys.argv[1:2] == ["search"]:
    # Buscar: RunScript(plugin.video.kodyfin,search) from the top bar (resources/lib/searchwindow.py)
    from resources.lib import searchwindow

    searchwindow.run()
elif sys.argv[1:2] == ["sleeptimer"]:
    # The player's Temporizador: RunScript(plugin.video.kodyfin,sleeptimer) from the OSD
    # (resources/lib/sleepmenu.py)
    from resources.lib import sleepmenu

    sleepmenu.run()
elif sys.argv[1:2] == ["settings"]:
    # Ajustes: RunScript(plugin.video.kodyfin,settings[,section]), the skin's $VAR[AjustesAction]
    # (resources/lib/settingswindow.py)
    from resources.lib import settingswindow

    settingswindow.run(sys.argv[2] if len(sys.argv) > 2 else None)
elif sys.argv[1:2] == ["trakt"]:
    # Trakt's device login for the setup wizard: RunScript(plugin.video.kodyfin,trakt), its result in
    # Window(Home).Property(kodyfin.trakt.login) (resources/lib/traktlogin.py)
    from resources.lib import traktlogin

    traktlogin.run()
elif sys.argv[1:2] == ["games"]:
    # Juegos' Mando dialog: RunScript(plugin.video.kodyfin,games,bluetooth) opens Android's pairing of a pad
    # (resources/lib/gamespage.py)
    from resources.lib import gamespage

    gamespage.script(sys.argv[2:])
elif QUERY.startswith("?page=games") or QUERY.startswith("?action=playgame"):
    # Juegos (docs/retro.md, path A): the games of one folder and RetroPlayer, without the router
    # (resources/lib/gamespage.py)
    # Kept, Juegos and its rows list at once from fastpage (kodyfin.pagecache) without gamespage's imports
    listed = False
    if QUERY.startswith("?page=games"):
        from resources.lib import fastpage

        listed = fastpage.attempt(sys.argv)
    if not listed:
        from resources.lib import gamespage

        gamespage.run(sys.argv)
elif QUERY.startswith("?page=live") or QUERY.startswith("?action=playlive") or QUERY.startswith("?row=live"):
    # En directo: Pluto TV's and Samsung TV Plus' channels, Inicio's row and the player's strip, without the
    # router (resources/lib/livepage.py, kodyfin.livetv)
    from resources.lib import livepage

    livepage.run(sys.argv)
elif QUERY.startswith("?row=youtube"):
    # Inicio's YouTube row, from the companion's file alone (resources/lib/youtuberow.py)
    from resources.lib import youtuberow

    youtuberow.run(sys.argv)
elif QUERY.startswith("?action=menu") and on_youtube_card():
    pass  # a video of YouTube's row: OK opens it in YouTube, and it has no menu of its own
elif QUERY.startswith("?action=menu") and on_live_card():
    pass  # a channel of En directo: OK plays it, and it has no menu of its own
elif QUERY.startswith("?row=apps"):
    # Inicio's Aplicaciones, on every Inicio: without the router's imports (resources/lib/appsrow.py)
    from resources.lib import appsrow

    appsrow.run(sys.argv)
elif QUERY.startswith("?action=menu") and on_app_tile():
    # The long press of OK on an app's tile: its own menu, with no Jellyfin login needed
    from resources.lib import appsrow

    appsrow.menu()
elif QUERY.startswith("?action=menu") and on_service_card():
    # The long press of OK on another service's card in Seguir viendo: Seguir en Netflix, Ocultar
    # (resources/lib/servicecards.py), without the router
    from resources.lib import servicecards

    servicecards.menu()
else:
    # A page or a page row kept from its last opening lists at once, without the router
    # (resources/lib/fastpage.py, kodyfin.pagecache); anything else, or one no longer good, goes on
    from resources.lib import fastpage

    if not fastpage.attempt(sys.argv):
        from resources.lib import router

        router.run(sys.argv)
