#!/usr/bin/env python3
"""Converts the reader's 20px toolbar icons (reader/res/icons/20/*.svg: plain paths filled
with currentColor) to Android VectorDrawables tinted by the theme's control colour.
Usage: readerhost/scripts/icons.py NAME... (writes readerhost/src/main/res/drawable/readerhost_ic_NAME.xml,
'-' -> '_'). The reader fork is read from $READER, else ../reader beside this repository.
Handles filled or stroked <path>s, <g> wrappers and a full-size clipPath (dropped);
fails loudly on anything else, so a changed icon doesn't convert wrongly."""
import os, sys, xml.etree.ElementTree as ET

NS = "{http://www.w3.org/2000/svg}"
MODULE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
READER = os.environ.get("READER") or os.path.join(MODULE, "..", "..", "reader")
SRC = os.path.join(READER, "res", "icons", "20")
DST = os.path.join(MODULE, "src", "main", "res", "drawable")


def convert(name):
    root = ET.parse(os.path.join(SRC, name + ".svg")).getroot()
    vb = root.get("viewBox").split()
    paths = []

    def walk(parent):
        for el in parent:
            tag = el.tag.replace(NS, "")
            if tag == "g":
                walk(el)
            elif tag == "defs":
                for r in el.iter(NS + "rect"):
                    if (r.get("width"), r.get("height")) != (vb[2], vb[3]):
                        raise SystemExit(f"{name}: clip smaller than the icon")
            elif tag == "path":
                attrs = [f'android:pathData="{el.get("d")}"']
                if el.get("fill") == "currentColor":
                    attrs.append('android:fillColor="#FF000000"')
                elif el.get("stroke") == "currentColor":
                    attrs.append('android:strokeColor="#FF000000"')
                    attrs.append(f'android:strokeWidth="{el.get("stroke-width", "1")}"')
                else:
                    raise SystemExit(f"{name}: unsupported paint on a path")
                if el.get("fill-rule") == "evenodd":
                    attrs.append('android:fillType="evenOdd"')
                paths.append("    <path\n        " + "\n        ".join(attrs) + " />")
            else:
                raise SystemExit(f"{name}: unsupported element {tag}")

    walk(root)
    out = os.path.join(DST, "readerhost_ic_" + name.replace("-", "_") + ".xml")
    with open(out, "w") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n'
                f'<!-- zotero/reader res/icons/20/{name}.svg (AGPL-3.0) -->\n'
                '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
                '    android:width="24dp"\n    android:height="24dp"\n'
                f'    android:viewportWidth="{vb[2]}"\n    android:viewportHeight="{vb[3]}"\n'
                '    android:tint="?android:attr/colorControlNormal">\n')
        f.write("\n".join(paths) + "\n</vector>\n")


os.makedirs(DST, exist_ok=True)
for n in sys.argv[1:]:
    convert(n)
