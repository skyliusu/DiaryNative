#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""设置首页静态预览生成器。

为什么存在：任何链接了 `pronto_ui` 的本地可执行程序在本机加载期就会崩（0xC0000005，
缺 mingw dlltool 的历史问题），所以 `cargo run --bin pronto-ui-snapshot` 跑不了；
手上也没有真机（`adb devices` 为空）。唯一可行的视觉验证路径是：把 `theme.rs` 里的
真实 CSS 原文抽出来，套一份手写的、逐层镜像 `settings.rs` 里 `SettingsPage` RSX 结构
的 HTML，再用 Edge 无头截图看效果。

用法：
    python tools/settings-preview/build.py            # 抽取 → 生成 → 截图 → 校验
    python tools/settings-preview/build.py --skip-shot # 只出 css/html（改样式时快速迭代）

产物：
    rust/target/preview/settings.css   `theme::global_css()` 的逐字节还原
    rust/target/preview/settings.html  镜像 SettingsPage 的静态 DOM
    .workbuddy/shots/settings_rs_preview.png   360x800 CSS 视口 @2x 截图

约束：只读 `rust/crates/pronto-ui/src/*`，只写上面三个产物；纯幂等。
"""

from __future__ import annotations

import argparse
import html as htmllib
import re
import subprocess
import sys
from pathlib import Path

# ---------------------------------------------------------------- 路径

ROOT = Path(__file__).resolve().parents[2]
UI_SRC = ROOT / "rust" / "crates" / "pronto-ui" / "src"
THEME_RS = UI_SRC / "theme.rs"
SETTINGS_RS = UI_SRC / "settings.rs"
ICONS_RS = UI_SRC / "icons.rs"
ICONS_DATA_RS = UI_SRC / "icons_data.rs"

OUT_DIR = ROOT / "rust" / "target" / "preview"
SHOT_DIR = ROOT / ".workbuddy" / "shots"
SHOT_SH = ROOT / ".workbuddy" / "shot.sh"
CSS_OUT = OUT_DIR / "settings.css"
HTML_OUT = OUT_DIR / "settings.html"
PNG_OUT = SHOT_DIR / "settings_rs_preview.png"

VIEW_W, VIEW_H = 360, 800  # 与 shot.sh 的参数一致（CSS px，DRP=2）


def die(msg: str) -> "NoReturn":  # noqa: F821 - 只在类型注释里用
    print(f"\n[error] {msg}", file=sys.stderr)
    sys.exit(1)


def read_src(path: Path) -> str:
    if not path.is_file():
        die(f"缺少源文件：{path}")
    try:
        return path.read_text(encoding="utf-8")
    except OSError as exc:  # pragma: no cover - 只有权限/编码异常才会走到
        die(f"读取 {path} 失败：{exc}")


# ---------------------------------------------------------------- Rust 源码扫描小工具
#
# 只用标准库，所以自己写一个「跳过字符串/注释/字符字面量」的括号配对器。
# 这些文件没有 raw string 嵌套在需要配对的块里，但 raw string 也一并处理了。

_CHAR_LIT = re.compile(r"'(?:\\.|[^\\'])'")


def _skip_string(src: str, i: int) -> int:
    """i 指向开引号，返回闭引号之后的下标。"""
    i += 1
    n = len(src)
    while i < n:
        c = src[i]
        if c == "\\":
            i += 2
            continue
        if c == '"':
            return i + 1
        i += 1
    die("字符串字面量没有闭合（解析器被源码结构变化搞晕了）")


def _skip_raw_string(src: str, i: int) -> "int | None":
    """若 i 处是 raw string（r"..." / r#"..."# / br#"..."#），返回结束下标。"""
    j = i
    if src.startswith("br", j):
        j += 2
    elif src.startswith("r", j):
        j += 1
    else:
        return None
    hashes = 0
    while j < len(src) and src[j] == "#":
        hashes += 1
        j += 1
    if j >= len(src) or src[j] != '"':
        return None
    term = '"' + "#" * hashes
    end = src.find(term, j + 1)
    if end < 0:
        die("raw string 字面量没有闭合")
    return end + len(term)


def block_at(src: str, open_idx: int) -> "tuple[int, int]":
    """open_idx 指向 `{`、`[` 或 `(`，返回 (内容起点, 内容终点)。"""
    pairs = {"{": "}", "[": "]", "(": ")"}
    open_ch = src[open_idx]
    close_ch = pairs[open_ch]
    depth = 0
    i = open_idx
    n = len(src)
    while i < n:
        c = src[i]
        if c == "/" and src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j + 1
            continue
        if c == "/" and src.startswith("/*", i):
            j = src.find("*/", i + 2)
            if j < 0:
                die("块注释没有闭合")
            i = j + 2
            continue
        raw_end = _skip_raw_string(src, i)
        if raw_end is not None:
            i = raw_end
            continue
        if c == '"':
            i = _skip_string(src, i)
            continue
        if c == "'":
            m = _CHAR_LIT.match(src, i)
            if m:
                i = m.end()
                continue
            i += 1  # 生命周期 `'static`
            continue
        if c == open_ch:
            depth += 1
            if depth == 1:
                start = i + 1
        elif c == close_ch:
            depth -= 1
            if depth == 0:
                return start, i
        i += 1
    die(f"找不到与下标 {open_idx} 处 {open_ch!r} 配对的 {close_ch!r}")


def find_block_after(src: str, pattern: str, what: str) -> str:
    """找到 pattern 之后第一个开括号，返回块内容。"""
    m = re.search(pattern, src)
    if not m:
        die(f"在源码里找不到 {what}（模式：{pattern}）")
    idx = m.end() - 1
    if src[idx] not in "{[(":
        die(f"{what} 的模式没有以开括号结束：{pattern}")
    start, end = block_at(src, idx)
    return src[start:end]


def _next_open_brace(src: str, i: int) -> int:
    """从 i 起向后找第一个 `{`（跳过字符串 / 注释 / 字符字面量）。"""
    n = len(src)
    while i < n:
        c = src[i]
        if c == "/" and src.startswith("//", i):
            j = src.find("\n", i)
            i = n if j < 0 else j + 1
            continue
        if c == "/" and src.startswith("/*", i):
            j = src.find("*/", i + 2)
            if j < 0:
                die("块注释没有闭合")
            i = j + 2
            continue
        raw_end = _skip_raw_string(src, i)
        if raw_end is not None:
            i = raw_end
            continue
        if c == '"':
            i = _skip_string(src, i)
            continue
        if c == "'":
            m = _CHAR_LIT.match(src, i)
            if m:
                i = m.end()
                continue
            i += 1
            continue
        if c == "{":
            return i
        i += 1
    die(f"从下标 {i} 起找不到 `{{`")


def find_fn_body(src: str, pattern: str, what: str) -> str:
    """定位 `fn …( 参数 ) -> 返回类型 {` 的函数体（跳过参数列表里的括号）。"""
    m = re.search(pattern, src)
    if not m:
        die(f"在源码里找不到 {what}（模式：{pattern}）")
    i = m.end() - 1
    if i < len(src) and src[i] == "(":
        _, params_end = block_at(src, i)
        i = params_end + 1
    if i < len(src) and src[i] == "{":
        brace = i
    else:
        brace = _next_open_brace(src, i)
    start, end = block_at(src, brace)
    return src[start:end]


# ---------------------------------------------------------------- 1. theme.rs

def extract_base_css(src: str) -> str:
    m = re.search(r'const\s+BASE_CSS\s*:\s*&(?:#*\'?static\s+)?str\s*=\s*r(#*)"', src)
    if not m:
        die("theme.rs 里找不到 `const BASE_CSS: &str = r##\"…\"##`")
    hashes = m.group(1)
    terminator = '"' + hashes
    start = m.end()
    end = src.find(terminator, start)
    if end < 0:
        die("BASE_CSS 的原始字符串没有闭合")
    if src.find(terminator, end + len(terminator)) >= 0:
        print("[warn] BASE_CSS 内容里出现了多次结束标记，取第一处", file=sys.stderr)
    css = src[start:end]
    if not css.strip():
        die("BASE_CSS 抽出来是空的")
    return css


def _unescape_rust_string(raw: str) -> str:
    """把 Rust 普通字符串字面量的「源码内容」还原成真实字符。"""
    out = []
    i = 0
    n = len(raw)
    while i < n:
        c = raw[i]
        if c != "\\":
            out.append(c)
            i += 1
            continue
        nxt = raw[i + 1] if i + 1 < n else ""
        if nxt == "n":
            out.append("\n"); i += 2
        elif nxt == "t":
            out.append("\t"); i += 2
        elif nxt == "r":
            out.append("\r"); i += 2
        elif nxt == '"':
            out.append('"'); i += 2
        elif nxt == "\\":
            out.append("\\"); i += 2
        elif nxt == "\n":
            # 行续接：吃掉反斜杠、换行，以及下一行开头的空白
            i += 2
            while i < n and raw[i] in " \t":
                i += 1
        else:
            out.append(nxt); i += 2
    return "".join(out)


def _first_string_literal(body: str) -> "tuple[str, int, int]":
    """返回 (源码内容, 开引号下标, 闭引号后下标)。"""
    i = body.find('"')
    if i < 0:
        die("format! 的第一个参数里没有字符串字面量")
    j = i + 1
    n = len(body)
    while j < n:
        if body[j] == "\\":
            j += 2
            continue
        if body[j] == '"':
            return body[i + 1:j], i, j + 1
        j += 1
    die("format! 的格式串没有闭合")


def parse_palette(src: str, name: str) -> dict:
    body = find_block_after(
        src,
        rf"pub\s+const\s+{name}\s*:\s*Palette\s*=\s*Palette\s*\{{",
        f"`pub const {name}: Palette`",
    )
    fields: dict = {}
    gm = re.search(r"bg_gradient\s*:\s*\[([^\]]*)\]", body)
    if gm:
        fields["bg_gradient"] = re.findall(r'"([^"]*)"', gm.group(1))
    for fm in re.finditer(r'^\s*(\w+)\s*:\s*"([^"]*)"\s*,', body, re.M):
        fields[fm.group(1)] = fm.group(2)
    if "bg" not in fields:
        die(f"{name} 解析出来没有 bg 字段（Palette 结构变了？）")
    return fields


def parse_vars_mapping(src: str) -> "tuple[list[tuple[str, tuple[str, int | None]]], str]":
    """解析 `fn vars`：返回 ([(css 变量名, (字段, 数组下标|None)), ...], 格式化模板串)。"""
    body = find_block_after(
        src, r"fn\s+vars\s*\(\s*p\s*:\s*&Palette\s*\)\s*->\s*String\s*\{", "`fn vars(p: &Palette)`"
    )
    fmt_raw, _, after = _first_string_literal(body)
    fmt = _unescape_rust_string(fmt_raw)

    args: dict = {}
    for m in re.finditer(r"(\w+)\s*=\s*p\.(\w+)(?:\[(\d+)\])?\s*,", body[after:]):
        args[m.group(1)] = (m.group(2), int(m.group(3)) if m.group(3) else None)

    pairs: list[tuple[str, tuple[str, int | None]]] = []
    placeholders = re.findall(r"--sg-([\w-]+):\{(\w+)\}", fmt)
    if not placeholders:
        die("`fn vars` 的格式串里没有 `--sg-*:{站位}` 形式的变量")
    for css_name, ph in placeholders:
        if ph not in args:
            die(f"`fn vars` 的格式串用了 {{{ph}}}，但没有对应的 `{ph} = p.…` 实参")
        pairs.append((f"--sg-{css_name}", args[ph]))
    leftover = set(re.findall(r"\{(\w+)\}", fmt)) - {ph for _, ph in placeholders}
    if leftover:
        die(f"`fn vars` 的格式串里还有未处理的站位：{sorted(leftover)}")
    return pairs, fmt


def parse_impl_consts(src: str, struct_name: str) -> dict:
    body = find_block_after(src, rf"impl\s+{struct_name}\s*\{{", f"`impl {struct_name}`")
    consts = {}
    for m in re.finditer(
        r'pub\s+const\s+(\w+)\s*:\s*&\s*(?:\'\w+\s*)?str\s*=\s*"([^"]*)"\s*;', body
    ):
        consts[m.group(1)] = m.group(2)
    if not consts:
        die(f"`impl {struct_name}` 里没解析出任何 `pub const … : &'static str`")
    return consts


def parse_global_css_shape(src: str) -> None:
    """确认 theme.rs 的 global_css() 仍然是我们镜像的那个形状，形状变了就报错。"""
    body = find_block_after(src, r"pub\s+fn\s+global_css\s*\(\s*\)\s*->\s*String\s*\{", "`pub fn global_css()`")
    problems = []
    if 'css.push_str(":root{")' not in body:
        problems.append('缺少 `css.push_str(":root{")`')
    if "&vars(&LIGHT)" not in body:
        problems.append("缺少 `&vars(&LIGHT)`（浅色变量）")
    if "&vars(&DARK)" not in body:
        problems.append("缺少 `&vars(&DARK)`（深色变量）")
    if "@media (prefers-color-scheme: dark){:root{" not in body:
        problems.append("缺少 `@media (prefers-color-scheme: dark){:root{` 片段")
    if "css.push_str(BASE_CSS)" not in body:
        problems.append("缺少 `css.push_str(BASE_CSS)`")
    if problems:
        die(
            "theme.rs 的 `global_css()` 结构和本工具镜像的不一样了：\n  - "
            + "\n  - ".join(problems)
            + "\n请更新 tools/settings-preview/build.py 的 compose_css()。"
        )


def parse_extra_vars(src: str) -> list[tuple[str, str]]:
    """解析 global_css() 里 `[("--sg-r-sm", Radius::SM), …]` 这批常量变量。"""
    body = find_block_after(src, r"pub\s+fn\s+global_css\s*\(\s*\)\s*->\s*String\s*\{", "`pub fn global_css()`")
    out = []
    for m in re.finditer(r'\(\s*"(--sg-[\w-]+)"\s*,\s*(Radius|Space)::(\w+)\s*\)', body):
        out.append((m.group(1), f"{m.group(2)}::{m.group(3)}"))
    if not out:
        die("`global_css()` 里的 `--sg-r-*` / 间距变量一个都没解析到")
    return out


def palette_vars_text(pairs, palette: dict, which: str) -> str:
    parts = []
    for css_name, (field, idx) in pairs:
        if field not in palette:
            die(f"{which} 里没有字段 `{field}`（`fn vars` 引用了它）")
        value = palette[field]
        if idx is not None:
            if not isinstance(value, list) or idx >= len(value):
                die(f"{which}.{field}[{idx}] 不存在")
            value = value[idx]
        parts.append(f"{css_name}:{value};")
    return "".join(parts)


def compose_css(src: str) -> "tuple[str, dict]":
    """复刻 theme::global_css()：:root{vars(LIGHT)+常量} + 深色 media + BASE_CSS。"""
    parse_global_css_shape(src)

    light = parse_palette(src, "LIGHT")
    dark = parse_palette(src, "DARK")
    pairs, fmt = parse_vars_mapping(src)
    radius = parse_impl_consts(src, "Radius")
    space = parse_impl_consts(src, "Space")
    extras = parse_extra_vars(src)

    extra_parts = []
    for css_name, expr in extras:
        struct_name, const_name = expr.split("::")
        table = radius if struct_name == "Radius" else space
        if const_name not in table:
            die(f"`{struct_name}::{const_name}` 在 theme.rs 里没有定义")
        extra_parts.append(f"{css_name}:{table[const_name]};")

    base_css = extract_base_css(src)

    css = (
        ":root{"
        + palette_vars_text(pairs, light, "LIGHT")
        + "".join(extra_parts)
        + "}\n@media (prefers-color-scheme: dark){:root{"
        + palette_vars_text(pairs, dark, "DARK")
        + "}}\n"
        + base_css
    )

    # 变量自检：BASE_CSS 里 var(--sg-xxx) 用到的变量必须都定义过
    defined = {name for name, _ in pairs}
    defined |= {name for name, _ in extras}
    used = set(re.findall(r"var\((--sg-[\w-]+)", css))
    missing = sorted(used - defined)
    if missing:
        print(f"[warn] BASE_CSS 引用了但没有定义的变量：{missing}", file=sys.stderr)

    stats = {
        "palette_vars": len(pairs),
        "extra_vars": len(extras),
        "base_css_bytes": len(base_css.encode("utf-8")),
        "css_bytes": len(css.encode("utf-8")),
        "vars_used": len(used),
        "vars_missing": missing,
        "light_bg": light["bg"],
        "light_card": light["card"],
        "dark_bg": dark["bg"],
    }
    return css, stats


# ---------------------------------------------------------------- 2. icons

def parse_icons(src: str) -> "tuple[dict[str, tuple[str, bool]], dict[str, str], dict[str, str]]":
    body = find_block_after(
        src, r"pub\s+const\s+ICONS\s*:\s*&\[\(&str,\s*&str,\s*bool\)\]\s*=\s*&\[", "`pub const ICONS`"
    )
    icons: dict[str, tuple[str, bool]] = {}
    for m in re.finditer(
        r'\(\s*"([^"]+)"\s*,\s*"((?:[^"\\]|\\.)*)"\s*,\s*(true|false)\s*,?\s*\)', body, re.S
    ):
        icons[m.group(1)] = (m.group(2), m.group(3) == "true")
    if not icons:
        die("icons_data.rs 的 ICONS 表一个图标都没解析到")

    icons_rs = read_src(ICONS_RS)
    canon_body = find_block_after(
        icons_rs, r"fn\s+canonical\s*\(\s*name\s*:\s*&str\s*\)\s*->\s*&str\s*\{", "`fn canonical`"
    )
    canonical = {
        m.group(1): m.group(2)
        for m in re.finditer(r'"([^"]+)"\s*=>\s*"([^"]+)"\s*,', canon_body)
    }
    if not canonical:
        die("icons.rs 的 `fn canonical` 里没解析出任何 `\"短名\" => \"图形名\"` 映射")
    if not re.search(r"\w+\s*=>\s*\w+\s*,", canon_body):
        print(
            "[warn] icons.rs 的 canonical() 没有兜底分支，未列出的短名可能查不到",
            file=sys.stderr,
        )

    # 渲染规格直接从 icons.rs 的 rsx 里读，避免手抄尺寸
    def attr(name: str, fallback: str) -> str:
        m = re.search(rf'{name}\s*:\s*"([^"]*)"', icons_rs)
        return m.group(1) if m else fallback

    spec = {
        "view_box": attr("view_box", "0 0 24 24"),
        "stroke_width": attr("stroke_width", "1.8"),
        "stroke_linecap": attr("stroke_linecap", "round"),
        "stroke_linejoin": attr("stroke_linejoin", "round"),
    }
    return icons, canonical, spec


def icon_svg(name: str, icons, canonical, spec) -> str:
    key = canonical.get(name, name)
    if key not in icons:
        die(f"icons_data.rs 里找不到图标 `{name}`（canonical 后是 `{key}`）")
    d, filled = icons[key]
    fill = "currentColor" if filled else "none"
    stroke = "none" if filled else "currentColor"
    return (
        f'<svg class="ic" viewBox="{spec["view_box"]}" fill="{fill}" stroke="{stroke}"'
        f' stroke-width="{spec["stroke_width"]}"'
        f' stroke-linecap="{spec["stroke_linecap"]}"'
        f' stroke-linejoin="{spec["stroke_linejoin"]}">'
        f'<path d="{htmllib.escape(d, quote=True)}"/></svg>'
    )


# ---------------------------------------------------------------- 3. settings.rs 结构

_ROW_RE = re.compile(
    r'(?P<link>SetLink\s*\{\s*label\s*:\s*"(?P<link_label>(?:[^"\\]|\\.)*)")'
    r'|(?P<div>class\s*:\s*"set-div")'
    r'|(?P<danger>class\s*:\s*"set-row action danger")'
)


def parse_settings_page(src: str) -> dict:
    fn_body = find_fn_body(
        src, r"pub\s+fn\s+SettingsPage\s*\(", "`pub fn SettingsPage(…)`"
    )
    rsx_pos = fn_body.find("rsx!")
    if rsx_pos < 0:
        die("`SettingsPage` 里没有 rsx! 宏")
    brace = fn_body.find("{", rsx_pos)
    if brace < 0:
        die("`SettingsPage` 的 rsx! 后面没有 `{`")
    start, end = block_at(fn_body, brace)
    body = fn_body[start:end]

    # 「恢复默认设置」的确认弹窗（.guard-scrim + .confirm-dialog）默认不显示，
    # 预览不渲染它；截断掉，避免它的文案污染分组解析。
    cut = body.find("guard-scrim")
    if cut >= 0:
        body = body[: body.rfind("{", 0, cut)] if "{" in body[:cut] else body

    group_positions = [m.start() for m in re.finditer(r'class\s*:\s*"set-group"', body)]
    if not group_positions:
        die('`SettingsPage` 里一个 `class: "set-group"` 都没找到')

    groups = []
    for gi, gpos in enumerate(group_positions):
        seg_end = group_positions[gi + 1] if gi + 1 < len(group_positions) else len(body)
        seg = body[gpos:seg_end]

        tm = re.search(r'class\s*:\s*"set-group-title"\s*,\s*"((?:[^"\\]|\\.)*)"', seg)
        if not tm:
            die(f"第 {gi + 1} 个 set-group 没有 `set-group-title` 标题")
        title = tm.group(1)

        rows = []
        for m in _ROW_RE.finditer(seg):
            if m.group("link"):
                rows.append({"kind": "link", "label": m.group("link_label")})
            elif m.group("div"):
                rows.append({"kind": "divider"})
            else:
                dm = re.search(r'class\s*:\s*"set-title"\s*,\s*"((?:[^"\\]|\\.)*)"', seg[m.end():])
                if not dm:
                    die(f"分组「{title}」里的 danger 行找不到 `set-title` 文案")
                rows.append({"kind": "danger", "label": dm.group(1)})

        kinds = [r["kind"] for r in rows]
        if not any(k == "link" for k in kinds):
            die(f"分组「{title}」里没有解析到任何 `SetLink` 行")
        if kinds and kinds[-1] == "divider":
            print(
                f"[warn] 分组「{title}」最后一行是 set-div（真机会多出一条悬空的发丝线）",
                file=sys.stderr,
            )
        groups.append({"title": title, "rows": rows})

    vm = re.search(
        r'class\s*:\s*"set-version"\s*,\s*"((?:[^"\\]|\\.)*)"', body
    )
    if not vm:
        die('`SettingsPage` 里没有 `class: "set-version"` 的版本号')
    version = vm.group(1)

    hm = re.search(r'class\s*:\s*"topbar center"', body)
    if not hm:
        die('`SettingsPage` 的 header 不是 `class: "topbar center"`')

    title_m = re.search(r'h1\s*\{\s*"((?:[^"\\]|\\.)*)"\s*\}', body)
    page_title = title_m.group(1) if title_m else "设置"

    return {"groups": groups, "version": version, "page_title": page_title}


# ---------------------------------------------------------------- 4. 拼 HTML

def render_html(page: dict, icons, canonical, spec, css: str, stats: dict) -> str:
    back = icon_svg("back", icons, canonical, spec)
    chev = icon_svg("chevron", icons, canonical, spec)
    esc = htmllib.escape

    lines: list[str] = []
    add = lines.append
    add("<!doctype html>")
    add('<html lang="zh-CN">')
    add("<head>")
    add('<meta charset="utf-8">')
    add('<meta name="viewport" content="width=device-width,initial-scale=1">')
    add(f"<title>拾光 · {esc(page['page_title'])}（预览）</title>")
    add("<!-- 由 tools/settings-preview/build.py 生成，勿手改。")
    add("     CSS：theme::global_css() 的逐字节还原（变量来自 LIGHT/DARK + Radius/Space 常量）。")
    add("     DOM：手写镜像 rust/crates/pronto-ui/src/settings.rs 的 SettingsPage RSX，逐层类名一致。")
    add("     图标：<path> 来自 icons_data.rs 的 ICONS 表（back→arrowback、chevron→chevronright），")
    add("           viewBox / stroke-width / linecap / linejoin 直接取自 icons.rs 的 rsx。")
    add("     局限：没有 Dioxus 的交互与动效（:active 缩放、confirm 弹窗都不会出现）。 -->")
    add("<style>")
    add(css)
    add("</style>")
    add("</head>")
    add("<body>")
    add('<div class="app settings">')
    add('  <header class="topbar center">')
    add(f'    <button class="round-btn" aria-label="返回">{back}</button>')
    add(f"    <h1>{esc(page['page_title'])}</h1>")
    add("  </header>")
    add('  <main class="set-list">')
    for gi, group in enumerate(page["groups"]):
        add('    <div class="set-group">')
        add(f'      <div class="set-group-title">{esc(group["title"])}</div>')
        add('      <div class="set-card">')
        for row in group["rows"]:
            if row["kind"] == "divider":
                add('        <div class="set-div"></div>')
            elif row["kind"] == "link":
                add(
                    '        <button class="set-row">'
                    f'<span class="set-title">{esc(row["label"])}</span>'
                    f'<span class="chev">{chev}</span>'
                    "</button>"
                )
            else:  # danger
                add(
                    '        <button class="set-row action danger">'
                    f'<span class="set-title">{esc(row["label"])}</span>'
                    "</button>"
                )
        add("      </div>")
        add("    </div>")
        if gi != len(page["groups"]) - 1:
            pass
    add(f'    <p class="set-version">{esc(page["version"])}</p>')
    add("  </main>")
    add("</div>")
    add("</body>")
    add("</html>")
    add("")
    return "\n".join(lines)


# ---------------------------------------------------------------- 5. 截图 + 校验

def run_shot() -> None:
    if not SHOT_SH.is_file():
        die(f"找不到截图脚本：{SHOT_SH}")
    # 注意：shot.sh 内部用 `cygpath -w "$(cd $(dirname …) && pwd)/$(basename …)"`，
    # 相对路径在这个 shell 里会被 cd 到别处，必须传绝对路径。
    #
    # 坑：headless Edge 的 --window-size 拿不到窄布局视口 —— 实测 DPR=2 时布局视口被夹到
    # 483 CSS px（DPR=1 时 492），`--window-size=360,800` 出来的 720x1600 PNG 其实是
    # 483px 布局的裁剪图，页面会横向溢出。所以截的是一个把 settings.html 装进
    # 360x800 iframe 的壳页面（实测 iframe 内的 100vw 正好是 360）。
    frame = OUT_DIR / "_frame.html"
    write_text(
        frame,
        "<!doctype html><html><head><meta charset=\"utf-8\">"
        "<style>html,body{margin:0;padding:0;overflow:hidden;background:#000}</style>"
        "</head><body>"
        f'<iframe src="{HTML_OUT.name}" scrolling="no"'
        f' style="display:block;width:{VIEW_W}px;height:{VIEW_H}px;border:0"></iframe>'
        "</body></html>\n",
    )
    # 壳页要足够宽，才不会反过来被 483px 的夹取影响
    cmd = [
        "bash",
        str(SHOT_SH),
        str(frame),
        str(PNG_OUT),
        str(max(VIEW_W, 500)),
        str(VIEW_H),
    ]
    print(f"[shot] {' '.join(cmd)}")
    try:
        proc = subprocess.run(
            cmd, cwd=str(ROOT), capture_output=True, text=True, encoding="utf-8", errors="replace"
        )
    except FileNotFoundError:
        die("找不到 `bash`：截图这一步需要 MSYS/Git Bash 在 PATH 里")
    if proc.stdout.strip():
        print(f"[shot] {proc.stdout.strip()}")
    if proc.returncode != 0 or not PNG_OUT.is_file():
        die(
            "Edge 无头截图失败。\n"
            f"  退出码：{proc.returncode}\n"
            f"  stderr：{proc.stderr.strip() or '(空)'}\n"
            f"  产物：{PNG_OUT} {'存在' if PNG_OUT.is_file() else '不存在'}"
        )
    crop_to_viewport()


def crop_to_viewport() -> None:
    """壳页截图里只有左侧 360 CSS px 是应用，裁掉右侧多余部分，产物正好是 360x800@2x。"""
    try:
        from PIL import Image
    except ImportError:
        print("[warn] 没装 Pillow，保留未裁剪的壳页截图", file=sys.stderr)
        return
    with Image.open(PNG_OUT) as im:
        dpr = im.size[1] / VIEW_H
        want = (int(round(VIEW_W * dpr)), im.size[1])
        if im.size == want:
            return
        if im.size[0] < want[0]:
            die(f"截图比预期窄：{im.size} < {want}")
        cropped = im.crop((0, 0, want[0], want[1]))
        cropped.load()
    cropped.save(PNG_OUT)


def verify_png(expected_bg: str, expected_card: str) -> dict:
    try:
        from PIL import Image
    except ImportError:
        print("[warn] 没装 Pillow，跳过像素校验", file=sys.stderr)
        return {}

    if not PNG_OUT.is_file():
        die(f"截图产物不存在：{PNG_OUT}")
    with Image.open(PNG_OUT) as im:
        rgb = im.convert("RGB")
        size = im.size
        dpr = size[0] / VIEW_W

        def css_px(x: float, y: float) -> tuple[int, int]:  # CSS → 设备像素
            return int(round(x * dpr)), int(round(y * dpr))

        def hex2rgb(s: str) -> tuple[int, int, int]:
            s = s.lstrip("#")
            return int(s[0:2], 16), int(s[2:4], 16), int(s[4:6], 16)

        white = (255, 255, 255)
        gap_tol = int(round(2 * dpr))  # 合并 1px 发丝线（.set-div）切出的缝

        # 沿中轴线向下扫，数「纯白连续段」再把被分割线切碎的段合并回去，
        # 得到这一列穿过的卡片。比硬编码采样点稳：卡片位置会随行数/字号变化。
        cx = css_px(VIEW_W / 2, 0)[0]
        runs: list[list[int]] = []
        run_start = None
        for y in range(size[1]):
            if rgb.getpixel((cx, y)) == white:
                if run_start is None:
                    run_start = y
            elif run_start is not None:
                if runs and run_start - runs[-1][1] <= gap_tol:
                    runs[-1][1] = y - 1  # 与上一段只隔了一条分割线，接上
                else:
                    runs.append([run_start, y - 1])
                run_start = None
        if run_start is not None:
            if runs and run_start - runs[-1][1] <= gap_tol:
                runs[-1][1] = size[1] - 1
            else:
                runs.append([run_start, size[1] - 1])
        min_run = int(round(20 * dpr))  # 至少 20 CSS px 高才算一张卡
        cards = [r for r in runs if r[1] - r[0] + 1 >= min_run]

        # 页面底色：左右两条 20px 外边距里各取一点（避开顶栏的模糊层）
        gutter_y = (cards[0][0] + cards[0][1]) // 2 if cards else size[1] // 3
        samples = {
            "左侧留白": rgb.getpixel((css_px(6, 0)[0], gutter_y)),
            "右侧留白": rgb.getpixel((css_px(VIEW_W - 6, 0)[0], gutter_y)),
        }
        card_px = rgb.getpixel((cx, (cards[0][0] + cards[0][1]) // 2)) if cards else None

        colors = rgb.getcolors(maxcolors=1 << 24) or []
        colors.sort(reverse=True)

        # 页面总高（内容比视口长时说明下面还有分组，属正常）
        total_h = size[1] / dpr

    print(f"[png] 尺寸 = {size[0]}x{size[1]} px（CSS 视口 {VIEW_W}x{VIEW_H} @{dpr:g}x）")
    print(f"[png] 中轴线扫到 {len(cards)} 张卡片（纯白连续段 ≥20 CSS px）：", end="")
    print("、".join(f"y≈{a / dpr:.0f}-{b / dpr:.0f}" for a, b in cards[:8]) or "无")
    for name, px in samples.items():
        print(f"[png] {name} 底色 = RGB{px}")
    print(f"[png] 卡片底色 = RGB{card_px}")

    top = ", ".join(f"#{r:02X}{g:02X}{b:02X}×{n}" for n, (r, g, b) in colors[:5])
    print(f"[png] 颜色数 = {len(colors)}，占比前 5：{top}")

    bg_px = samples["左侧留白"]
    problems = []
    if len(colors) < 8:
        problems.append(f"画面只有 {len(colors)} 种颜色，基本可以断定没渲染出来")
    if len(cards) < 3:
        problems.append(
            f"中轴线只扫到 {len(cards)} 张卡片（视口内至少应看到 3 张）——卡片样式可能没套上"
        )
    if card_px != white:
        problems.append(
            f"卡片底色不是纯白 RGB(255,255,255)，实得 RGB{card_px}"
            f"（--sg-card = {expected_card}）"
        )
    bg_target = hex2rgb(expected_bg)
    if max(abs(a - b) for a, b in zip(bg_px, bg_target)) > 16:
        problems.append(
            f"设置页底色 RGB{bg_px} ≠ --sg-bg {expected_bg}"
            "（.app.settings 应是纯色，不该再叠渐变与 brand 径向高光）"
        )
    if problems:
        die("截图校验没通过：\n  - " + "\n  - ".join(problems))

    return {
        "size": size,
        "dpr": dpr,
        "card": card_px,
        "bg": bg_px,
        "bg2": samples["右侧留白"],
        "cards": len(cards),
        "colors": len(colors),
        "visible_h": total_h,
    }


# ---------------------------------------------------------------- main

def write_text(path: Path, text: str) -> None:
    """统一写 LF：Windows 上 write_text 默认会把 \\n 变成 \\r\\n，破坏 CSS 的逐字节保真。"""
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(text)


def main() -> int:
    ap = argparse.ArgumentParser(description="生成并截图设置首页的静态预览")
    ap.add_argument("--skip-shot", action="store_true", help="只生成 css/html，不跑 Edge 截图")
    args = ap.parse_args()

    print(f"[root] {ROOT}")

    theme_src = read_src(THEME_RS)
    settings_src = read_src(SETTINGS_RS)
    icons_src = read_src(ICONS_DATA_RS)

    # 1) CSS
    print("[1/4] 从 theme.rs 抽取 CSS …")
    css, stats = compose_css(theme_src)
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    write_text(CSS_OUT, css)
    print(
        f"      配色变量 {stats['palette_vars']} 个 + 常量变量 {stats['extra_vars']} 个，"
        f"BASE_CSS {stats['base_css_bytes']} 字节，合计 {stats['css_bytes']} 字节"
    )
    print(f"      → {CSS_OUT}")

    # 2) 图标
    print("[2/4] 从 icons_data.rs / icons.rs 抽取图标 …")
    icons, canonical, spec = parse_icons(icons_src)
    print(
        f"      ICONS {len(icons)} 枚，别名 {len(canonical)} 条；"
        f"back→{canonical.get('back', 'back')}，chevron→{canonical.get('chevron', 'chevron')}；"
        f"viewBox={spec['view_box']} stroke-width={spec['stroke_width']}"
    )

    # 3) HTML
    print("[3/4] 镜像 settings.rs 的 SettingsPage 结构 …")
    page = parse_settings_page(settings_src)
    total_rows = sum(1 for g in page["groups"] for r in g["rows"] if r["kind"] != "divider")
    total_div = sum(1 for g in page["groups"] for r in g["rows"] if r["kind"] == "divider")
    print(f"      {len(page['groups'])} 个分组 / {total_rows} 行 / {total_div} 条分割线")
    for g in page["groups"]:
        n = sum(1 for r in g["rows"] if r["kind"] != "divider")
        print(f"        - {g['title']}：{n} 行")
    html_text = render_html(page, icons, canonical, spec, css, stats)
    write_text(HTML_OUT, html_text)
    print(f"      → {HTML_OUT}（{len(html_text.encode('utf-8'))} 字节）")

    # 4) 截图 + 校验
    if args.skip_shot:
        print("[4/4] --skip-shot：跳过截图")
        return 0
    print(f"[4/4] Edge 无头截图 {VIEW_W}x{VIEW_H} @2x …")
    SHOT_DIR.mkdir(parents=True, exist_ok=True)
    run_shot()
    info = verify_png(stats["light_bg"], stats["light_card"])
    print(f"[ok] 完成：{PNG_OUT}")
    if info:
        print(
            f"[ok] 校验通过：{info['size'][0]}x{info['size'][1]}px，"
            f"{info['cards']} 张卡片，卡片 RGB{info['card']}，"
            f"页面底色 左 RGB{info['bg']} / 右 RGB{info['bg2']}"
        )
    return 0


if __name__ == "__main__":
    sys.exit(main())
