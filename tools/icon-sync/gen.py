import re, pathlib

ROOT = pathlib.Path(__file__).resolve().parents[2]
src = (ROOT / "app/src/main/java/com/mt/pronto/ui/SgIcons.kt").read_text(encoding="utf-8")


def fmt(v: str) -> str:
    v = v.strip().rstrip("f").strip()
    f = float(v)
    return str(int(f)) if f == int(f) else f"{f:g}"


def round_rect(x1, y1, x2, y2, r):
    x1, y1, x2, y2, r = (float(v) for v in (x1, y1, x2, y2, r))
    return (f"M{x1+r:g} {y1:g}H{x2-r:g}A{r:g} {r:g} 0 0 1 {x2:g} {y1+r:g}V{y2-r:g}"
            f"A{r:g} {r:g} 0 0 1 {x2-r:g} {y2:g}H{x1+r:g}A{r:g} {r:g} 0 0 1 {x1:g} {y2-r:g}"
            f"V{y1+r:g}A{r:g} {r:g} 0 0 1 {x1+r:g} {y1:g}Z")


def circle(cx, cy, r):
    cx, cy, r = (float(v) for v in (cx, cy, r))
    return (f"M{cx-r:g} {cy:g}a{r:g} {r:g} 0 1 0 {2*r:g} 0a{r:g} {r:g} 0 1 0 {-2*r:g} 0Z")


def parse_body(body: str) -> str:
    body = re.sub(r"//[^\n]*", "", body)
    out = []
    for raw in re.split(r"[;\n]", body):
        stmt = raw.strip()
        if not stmt:
            continue
        m = re.match(r"(\w+)\((.*)\)$", stmt, re.S)
        if not m:
            continue
        fn = m.group(1)
        args = [fmt(a) for a in m.group(2).split(",") if a.strip()]
        if fn == "moveTo":
            out.append(f"M{args[0]} {args[1]}")
        elif fn == "lineTo":
            out.append(f"L{args[0]} {args[1]}")
        elif fn == "quadTo":
            out.append(f"Q{args[0]} {args[1]} {args[2]} {args[3]}")
        elif fn == "curveTo":
            out.append(f"C{args[0]} {args[1]} {args[2]} {args[3]} {args[4]} {args[5]}")
        elif fn == "close":
            out.append("Z")
        elif fn == "circle":
            out.append(circle(*args))
        elif fn == "roundRect":
            out.append(round_rect(*args))
        else:
            print("skip", fn)
    return "".join(out)


icons = []
pattern = re.compile(r"val (\w+): ImageVector = (lineIcon|filledIcon)\(\"Sg\w+\"\) \{(.*?)\n    \}", re.S)
for m in pattern.finditer(src):
    name, kind, body = m.group(1), m.group(2), m.group(3)
    icons.append((name.lower(), parse_body(body), kind == "filledIcon"))

lines = [
    "// 由 tools/icon-sync/gen.py 从 app/src/main/java/com/mt/pronto/ui/SgIcons.kt 生成，勿手改。",
    "// 规格与 Kotlin 原图一致：24×24 网格、1.8px 描边、圆角端点/连接、无填充（点状图标除外）。",
    "pub const ICONS: &[(&str, &str, bool)] = &[",
]
for name, d, filled in icons:
    lines.append(f'    ("{name}", "{d}", {str(filled).lower()}),')
lines.append("];")
out = ROOT / "rust/crates/pronto-ui/src/icons_data.rs"
out.write_text("\n".join(lines) + "\n", encoding="utf-8")
print(f"{len(icons)} icons -> {out}")
