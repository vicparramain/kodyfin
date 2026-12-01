"""Kodi's calls that take no GUI lock, for the add-ons' tests (kodyfin.lockfree): xbmc.getInfoLabel reads
Window(home).Property(name) from a dict of Window(Home)'s properties, xbmc.executebuiltin runs SetProperty and
ClearProperty into it, split as Kodi splits them, and xbmc.executeJSONRPC answers XBMC.GetInfoBooleans. An
add-on's resources/lib/nolock.py is then loaded on them (load_nolock). The builtins run at once, as if Kodi's
main loop turned between two calls."""

import importlib.util
import json
import sys
from pathlib import Path

from kodyfin import lockfree

ADDONS = Path(__file__).resolve().parent.parent / "addons"
PROPERTY = "Window(home).Property("


def install(xbmc, home, conditions, labels=None, builtin=None, rpc=None, written=None):
    """xbmc's getInfoLabel, executebuiltin and executeJSONRPC on home ({name: value}, a cleared name
    removed). conditions: {condition: bool} or condition -> bool, what XBMC.GetInfoBooleans answers;
    labels: other infolabels; builtin(command): any other builtin; rpc(text): any other JSON-RPC call;
    written(name): each property set or cleared, in order, the marks of what Kodi has run left out."""

    def holds(condition):
        return conditions(condition) if callable(conditions) else conditions.get(condition, False)

    def get_info_label(label):
        if label.startswith(PROPERTY) and label.endswith(")"):
            return home.get(label[len(PROPERTY):-1], "")
        return (labels or {}).get(label, "")

    def execute_builtin(command, wait=False):
        function, params = lockfree.split_builtin(command)
        if function == "setproperty" and len(params) == 3 and params[2] == "home":
            home[params[0]] = params[1]
        elif function == "clearproperty" and len(params) == 2 and params[1] == "home":
            home.pop(params[0], None)
        elif builtin is not None:
            builtin(command)
            return
        else:
            return
        if written is not None and not params[0].endswith(".landed"):
            written(params[0])

    def execute_json_rpc(text):
        request = json.loads(text)
        if isinstance(request, dict) and request.get("method") == "XBMC.GetInfoBooleans":
            asked = request["params"]["booleans"]
            return json.dumps({"id": request.get("id"), "jsonrpc": "2.0",
                               "result": {condition: bool(holds(condition)) for condition in asked}})
        if rpc is None:
            raise AssertionError("JSON-RPC call not stood in for: " + text)
        return rpc(text)

    xbmc.getInfoLabel = get_info_label
    xbmc.executebuiltin = execute_builtin
    xbmc.executeJSONRPC = execute_json_rpc


def load_nolock(monkeypatch, addon, package=None):
    """The add-on's resources/lib/nolock.py as resources.lib.nolock, on the stand-ins installed in xbmc."""
    path = ADDONS / addon / "resources" / "lib" / "nolock.py"
    spec = importlib.util.spec_from_file_location("resources.lib.nolock", path)
    module = importlib.util.module_from_spec(spec)
    monkeypatch.setitem(sys.modules, "resources.lib.nolock", module)
    spec.loader.exec_module(module)
    if package is not None:
        monkeypatch.setattr(package, "nolock", module, raising=False)
    return module


def own(home):
    """Window(Home)'s properties less the marks of what Kodi has run (lockfree.Home's)."""
    return {name: value for name, value in home.items() if not name.endswith(".landed")}
