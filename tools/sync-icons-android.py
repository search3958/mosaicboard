#!/usr/bin/env python3
"""Generates the Android renderer's 0f8 symbol artwork from web/icons.css.

The Web renderer paints `icon="name"` through the bundled 0f8 / 3958 Icons
(`web/icons.css`, 10x10 viewBox, 1-unit strokes masked with `currentColor`).
The Android renderer draws the same artwork itself, so the two platforms show
the same glyph: this script turns each data-URI SVG in `web/icons.css` into a
small list of draw operations (fill / stroke / masked stroke) in
`android/runtime/src/main/kotlin/dev/mosaicboard/runtime/IconArt.kt`.

Run from anywhere:  python3 tools/sync-icons-android.py
"""
import os
import re
import urllib.parse

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CSS = os.path.join(ROOT, "web", "icons.css")
OUT = os.path.join(
    ROOT, "android", "runtime", "src", "main", "kotlin", "dev", "mosaicboard", "runtime", "IconArt.kt"
)


def entities(s):
    return s.replace("&#10;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")


def attrs(tag):
    out = {}
    for m in re.finditer(r"([a-zA-Z:_-]+)\s*=\s*'([^']*)'", tag):
        out[m.group(1)] = m.group(2)
    return out


def kicker(s):
    return " ".join(s.split())


def rect_path(x, y, w, h, rx):
    if rx <= 0:
        return f"M{x:g} {y:g} H{x + w:g} V{y + h:g} H{x:g} Z"
    rx = min(rx, w / 2, h / 2)
    return (
        f"M{x + rx:g} {y:g} H{x + w - rx:g} A{rx:g} {rx:g} 0 0 1 {x + w:g} {y + rx:g} "
        f"V{y + h - rx:g} A{rx:g} {rx:g} 0 0 1 {x + w - rx:g} {y + h:g} H{x + rx:g} "
        f"A{rx:g} {rx:g} 0 0 1 {x:g} {y + h - rx:g} V{y + rx:g} A{rx:g} {rx:g} 0 0 1 {x + rx:g} {y:g} Z"
    )


def circle_path(cx, cy, r):
    return (
        f"M{cx - r:g} {cy:g} A{r:g} {r:g} 0 1 0 {cx + r:g} {cy:g} "
        f"A{r:g} {r:g} 0 1 0 {cx - r:g} {cy:g} Z"
    )


def shape_path(tag, a):
    if tag == "path":
        return kill(a.get("d", ""))
    if tag == "rect":
        return rect_path(
            float(a.get("x", 0)), float(a.get("y", 0)),
            float(a.get("width", 0)), float(a.get("height", 0)),
            float(a.get("rx", 0)),
        )
    if tag == "circle":
        return circle_path(float(a.get("cx", 0)), float(a.get("cy", 0)), float(a.get("r", 0)))
    return ""


def kill(s):
    return kicker(s)


def style_value(a, name):
    style = a.get("style", "")
    m = re.search(re.escape(name) + r"\s*:\s*([^;]+)", style)
    return m.group(1).strip() if m else None


def parse_icon(svg):
    """Returns a list of draw ops for one 0f8 icon."""
    masks = {}
    ops = []
    # masks first (they appear before the drawing elements)
    for m in re.finditer(r"(?s)<mask([^>]*)>(.*?)</mask>", svg):
        ma = attrs(m.group(1))
        body = m.group(2)
        children = []
        for c in re.finditer(r"(?s)<(path|rect|circle)([^>]*?)/?>", body):
            ca = attrs(c.group(2))
            fill = ca.get("fill") or style_value(ca, "fill") or ma.get("fill", "black")
            color = "white" if fill in ("white", "#fff", "#ffffff") else "black"
            children.append((color, shape_path(c.group(1), ca)))
        masks[ma.get("id", "")] = {
            "units": ma.get("maskUnits", ""),
            "fill": ma.get("fill", "black"),
            "children": children,
        }
    # drawing elements are the top-level paths / rects / circles outside mask/defs
    body = re.sub(r"(?s)<mask.*?</mask>", "", svg)
    body = re.sub(r"(?s)<defs>.*?</defs>", "", body)
    body = re.sub(r"(?s)<clipPath.*?</clipPath>", "", body)
    for c in re.finditer(r"(?s)<(path|rect|circle)([^>]*?)/?>", body):
        tag, raw = c.group(1), c.group(2)
        a = attrs(raw)
        d = shape_path(tag, a)
        if not d:
            continue
        fill = a.get("fill") or style_value(a, "fill")
        stroke = a.get("stroke") or style_value(a, "stroke")
        if fill and fill not in ("none",):
            ops.append({"kind": "fill", "d": d})
        if stroke and stroke not in ("none",):
            op = {
                "kind": "stroke",
                "d": d,
                "width": float(a.get("stroke-width", 1)),
                "cap": a.get("stroke-linecap", "butt") == "round",
                "join": a.get("stroke-linejoin", "miter") == "round",
            }
            ref = a.get("mask", "")
            mm = re.search(r"url\(#([^)]+)\)", ref)
            if mm and mm.group(1) in masks:
                mask = masks[mm.group(1)]
                white = [p for cls, p in mask["children"] if cls == "white"]
                black = [p for cls, p in mask["children"] if cls == "black"]
                # A mask that is white only inside the shape keeps the inner half
                # of the wide (2-unit) stroke; a black canvas with a white rect and
                # a black path keeps the outer half (everything except the path).
                if black:
                    op["clip"] = " ".join(black)
                    op["invert"] = True
                elif white:
                    op["clip"] = " ".join(white)
            ops.append(op)
        # transform on a rect (rotate around a point) — rare, kept as a matrix op
        if "transform" in a:
            m = re.search(r"rotate\((-?[\d.]+)\s+(-?[\d.]+)\s+(-?[\d.]+)\)", a["transform"])
            if m:
                for op in ops[-1:]:
                    op["rotate"] = tuple(float(m.group(i)) for i in (1, 2, 3))
    return ops


def kstr(s):
    return '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'


def emit_op(op):
    parts = []
    if op["kind"] == "fill":
        parts.append(f"IconOp(kind = IconOp.Kind.FILL, path = {kstr(op['d'])})")
    else:
        parts.append(f"IconOp(kind = IconOp.Kind.STROKE, path = {kstr(op['d'])}, strokeWidth = {op['width']:g}f")
        if op.get("cap"):
            parts.append(", roundCap = true")
        if op.get("join"):
            parts.append(", roundJoin = true")
        if op.get("clip"):
            parts.append(f", clip = {kstr(op['clip'])}")
            if op.get("invert"):
                parts.append(", clipInvert = true")
        if op.get("rotate"):
            a, cx, cy = op["rotate"]
            parts.append(f", rotate = {a:g}f, rotateX = {cx:g}f, rotateY = {cy:g}f")
        parts.append(")")
        return "".join(parts)
    return "".join(parts)


def main():
    css = open(CSS, encoding="utf-8").read()
    icons = dict(re.findall(r"--icon-([a-z0-9_-]+): url\(\"data:image/svg\+xml,(.*?)\"\);", css))
    lines = []
    lines.append("package dev.mosaicboard.runtime")
    lines.append("")
    lines.append("/** One draw operation of a 0f8 icon (10x10 user units, SVG path syntax). */")
    lines.append("internal data class IconOp(")
    lines.append("    val kind: Kind,")
    lines.append("    val path: String,")
    lines.append("    val strokeWidth: Float = 1f,")
    lines.append("    val roundCap: Boolean = false,")
    lines.append("    val roundJoin: Boolean = false,")
    lines.append("    /** Mask shape: the op is visible inside it (or outside it when [clipInvert]). */")
    lines.append("    val clip: String? = null,")
    lines.append("    val clipInvert: Boolean = false,")
    lines.append("    /** Optional rotation about a pivot, in degrees. */")
    lines.append("    val rotate: Float = 0f,")
    lines.append("    val rotateX: Float = 0f,")
    lines.append("    val rotateY: Float = 0f,")
    lines.append(") {")
    lines.append("    enum class Kind { FILL, STROKE }")
    lines.append("}")
    lines.append("")
    lines.append("/**")
    lines.append(" * The bundled 0f8 (3958 Icons) artwork of `web/icons.css`, one entry per icon name.")
    lines.append(" *")
    lines.append(" * Generated by `tools/sync-icons-android.py` from `web/icons.css`; edit the")
    lines.append(" * stylesheet and re-run the script rather than editing this file.")
    lines.append(" */")
    lines.append("internal val MosaicIconArt: Map<String, List<IconOp>> = mapOf(")
    for name in sorted(icons):
        svg = entities(urllib.parse.unquote(icons[name]))
        ops = parse_icon(svg)
        if not ops:
            continue
        lines.append(f"    {kstr(name)} to listOf(")
        for op in ops:
            lines.append(f"        {emit_op(op)},")
        lines.append("    ),")
    lines.append(")")
    lines.append("")
    with open(OUT, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))
    print(f"wrote {OUT}: {len(icons)} icons")


if __name__ == "__main__":
    main()
