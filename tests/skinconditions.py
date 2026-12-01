"""The skin's conditions worked out on given infolabels, for its tests, read as Kodi reads them: ! before +
before |, square brackets to group, $EXP[...] from the expressions given. The functions the tests meet:
String.IsEqual (its second side an infolabel when one of labels is named so, else text), String.IsEmpty,
Integer.IsGreater and Integer.IsEqual on labels ({infolabel: value}, a missing one empty); any other condition
(System.HasActiveModalDialog, Window.IsVisible(busydialog)...) is what flags says, false when it says nothing."""

import re


def expand(condition, expressions):
    while "$EXP[" in condition:
        condition = re.sub(r"\$EXP\[(\w+)\]", lambda found: "[" + expressions[found.group(1)] + "]", condition)
    return condition


def split_args(text):
    args, depth, current = [], 0, ""
    for char in text:
        if char == "," and depth == 0:
            args.append(current.strip())
            current = ""
            continue
        depth += {"(": 1, ")": -1}.get(char, 0)
        current += char
    return args + [current.strip()]


def number(text):
    try:
        return float(text)
    except ValueError:
        return 0.0


def atom(text, labels, flags):
    found = re.fullmatch(r"([\w.]+)\((.*)\)", text, re.S)
    name, args = (found.group(1), split_args(found.group(2))) if found else (text, [])
    if name == "String.IsEqual":
        return labels.get(args[0], "") == labels.get(args[1], args[1])
    if name == "String.IsEmpty":
        return labels.get(args[0], "") == ""
    if name == "Integer.IsGreater":
        return number(labels.get(args[0], "")) > number(labels.get(args[1], args[1]))
    if name == "Integer.IsEqual":
        return number(labels.get(args[0], "")) == number(labels.get(args[1], args[1]))
    return bool((flags or {}).get(text, False))


def holds(condition, expressions, labels, flags=None):
    """Whether condition holds on labels and flags."""
    python, depth, current = "", 0, ""

    def flush():
        nonlocal python, current
        if current.strip():
            python += " {} ".format(atom(current.strip(), labels, flags))
        current = ""

    for char in expand(condition, expressions):
        if depth == 0 and char in "!+|[]":
            flush()
            python += {"!": " not ", "+": " and ", "|": " or ", "[": "(", "]": ")"}[char]
            continue
        depth += {"(": 1, ")": -1}.get(char, 0)
        current += char
    flush()
    return eval(python, {"__builtins__": {}})
