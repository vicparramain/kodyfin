import sys

from resources.lib import setupwindow

# RunScript(script.kodyfin.setup): the whole setup, from the first step left to do.
# RunScript(script.kodyfin.setup,menu): Ajustes' row, its steps as a menu.
setupwindow.run(sys.argv[1] if len(sys.argv) > 1 else "")
