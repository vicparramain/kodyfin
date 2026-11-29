import sys

from resources.lib import setupwindow

# RunScript(script.kodyfin.setup): the whole setup, from the first step left to do.
# RunScript(script.kodyfin.setup,menu): Ajustes' row, its steps as a menu.
# RunScript(script.kodyfin.setup,preview,<screen>): a screen with made-up values.
setupwindow.run(",".join(sys.argv[1:]))
