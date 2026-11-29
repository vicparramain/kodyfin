import sys

if sys.argv[1:2] == ["search"]:
    # Buscar: RunScript(plugin.video.kodyfin,search) from the top bar (resources/lib/searchwindow.py)
    from resources.lib import searchwindow

    searchwindow.run()
else:
    from resources.lib import router

    router.run(sys.argv)
