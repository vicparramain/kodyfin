import sys

if sys.argv[1:2] == ["search"]:
    # Buscar: RunScript(plugin.video.kodyfin,search) from the top bar (resources/lib/searchwindow.py)
    from resources.lib import searchwindow

    searchwindow.run()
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
else:
    # A page or a page row kept from its last opening lists at once, without the router
    # (resources/lib/fastpage.py, kodyfin.pagecache); anything else, or one no longer good, goes on
    from resources.lib import fastpage

    if not fastpage.attempt(sys.argv):
        from resources.lib import router

        router.run(sys.argv)
