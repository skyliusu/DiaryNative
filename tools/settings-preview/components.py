"""设置页组件回归预览：用 theme.rs 的真实 CSS 渲染本轮新增/改动的每个组件。

build.py 只镜像首页 SettingsPage，覆盖不到本轮机械转换的 27+5 处子页结构。
本脚本复用 build.py 的 CSS/图标抽取，手写覆盖全部新组件的 DOM，截图后做像素断言。

两个变体（因为 .guard-scrim 是 position:fixed 会盖住整页，必须分开截）：
  components — 分组/行/开关/说明卡/图标 tile/分类胶囊/danger 行
  dialog     — 恢复默认设置弹窗（scrim + confirm-dialog）

用法：python tools/settings-preview/components.py
"""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import build as B  # noqa: E402

# 独立产物路径：不覆盖 build.py 的首页预览 settings_rs_preview.png。
OUT_HTML = {
    "components": B.OUT_DIR / "settings_components.html",
    "dialog": B.OUT_DIR / "settings_dialog.html",
}
OUT_PNG = {
    "components": B.SHOT_DIR / "settings_components.png",
    "dialog": B.SHOT_DIR / "settings_dialog.png",
}
VIEW_W = 360
VIEW_H = {"components": 1500, "dialog": 800}

# LIGHT palette（theme.rs L56-L74），断言要查的就是这些
ACCENT = "#FF6900"   # --sg-accent：开状态开关轨道
ACTION = "#2B2D33"   # --sg-action：分类胶囊选中勾
DANGER = "#E5342A"   # --sg-danger：确认恢复按钮
BG = "#EEF0F4"       # --sg-bg：.app.settings 纯色底
SV = "#E3E6EC"       # --sg-surface-variant：关状态开关轨道 / 图标 tile 底


def switch(on: bool, label: str) -> str:
    """theme.rs L928-L941：轨道用 .switch[data-on]，滑块是 .switch::after（没有 .knob 元素）。"""
    return (
        f'<button class="switch" type="button" role="switch" aria-label="{label}" '
        f'aria-checked="{"true" if on else "false"}" '
        f'data-on="{"true" if on else "false"}"></button>'
    )


def link_row(title: str, note: str | None = None, *, chev: bool = True) -> str:
    chevron = f'<span class="chev">{CHEV}</span>' if chev else ""
    if note:
        main = (
            f'<span class="set-row-main"><span class="set-title">{title}</span>'
            f'<span class="set-note">{note}</span></span>'
        )
    else:
        main = f'<span class="set-title">{title}</span>'
    return f'<button class="set-row">{main}{chevron}</button>'


def switch_row(title: str, note: str | None, on: bool) -> str:
    main = (
        f'<span class="set-row-main"><span class="set-title">{title}</span>'
        + (f'<span class="set-note">{note}</span>' if note else "")
        + "</span>"
    )
    return f'<div class="set-row">{main}{switch(on, title)}</div>'


def group(title: str, body: str, note: str | None = None) -> str:
    note_html = f'<div class="set-hint">{note}</div>' if note else ""
    return (
        f'<div class="set-group"><div class="set-group-title">{title}</div>'
        f'{note_html}<div class="set-card">{body}</div></div>'
    )


def build_html(variant: str) -> str:
    back = B.icon_svg("back", ICONS, CANON, SPEC)
    check = B.icon_svg("check", ICONS, CANON, SPEC) if "check" in ICONS else ""
    shield = B.icon_svg("shield", ICONS, CANON, SPEC) if "shield" in ICONS else ""
    lock = B.icon_svg("lock", ICONS, CANON, SPEC) if "lock" in ICONS else ""

    parts: list[str] = []
    a = parts.append
    a("<!doctype html>")
    a('<html lang="zh-CN">')
    a("<head>")
    a('<meta charset="utf-8">')
    a('<meta name="viewport" content="width=device-width,initial-scale=1">')
    a(f"<title>拾光 · 设置组件回归（{variant}）</title>")
    a("<!-- 由 tools/settings-preview/components.py 生成，勿手改。")
    a("     CSS：theme::global_css() 逐字节还原。")
    a("     DOM：手写覆盖本轮新增组件 SetGroup / SetSwitch / SetLink(note) / SetInfoCard /")
    a("           SetActionRow / .set-tile / .cat-pill / .set-hint / .set-info-card / .switch。 -->")
    a("<style>")
    a(CSS)
    a("</style>")
    a("</head>")
    a("<body>")
    a('<div class="app settings">')
    a('  <header class="topbar center">')
    a(f'    <button class="round-btn" aria-label="返回">{back}</button>')
    a(f"    <h1>{'恢复默认设置' if variant == 'dialog' else '组件回归'}</h1>")
    a("  </header>")
    a('  <main class="set-list">')

    if variant == "components":
        # A. SetLink 带 note（子页主形态）
        a(
            group(
                "SetLink（带副标题）",
                link_row("版本", "versionCode 129 · 4.0.0-rc1")
                + '<div class="set-div"></div>'
                + link_row("检查更新", "已是最新版本"),
            )
        )

        # B. SetSwitch（ToggleRow 改造后的真开关，开/关两态）
        a(
            group(
                "SetSwitch（开 / 关）",
                switch_row("深色模式", "跟随系统", True)
                + '<div class="set-div"></div>'
                + switch_row("通知记忆", "独立空间已关闭", False),
            )
        )

        # C. SetGroup 带 note（.set-hint）
        a(
            group(
                "带说明的分组",
                link_row("当前数据源", "本地 SQLite", chev=False),
                note="说明文字用 .set-hint，12/16/500 on-3，缩进与卡片左内衬对齐。",
            )
        )

        # D. SetInfoCard（关于页更新日志形态）
        a(
            group(
                "SetInfoCard（更新日志）",
                '<div class="set-info-card">P3 收尾：备份恢复走 Rust 端到端写入。</div>'
                '<div style="height:8px"></div>'
                '<div class="set-info-card">P4 收尾：通知记忆独立空间 + MCP 自动恢复。</div>'
                '<div class="set-info-card" style="margin-top:8px">卡内 14/22/400 on-2。</div>',
            )
        )

        # E. SetActionRow（恢复默认设置，danger）
        a(group("SetActionRow", link_row("恢复默认设置", chev=False).replace(
            'class="set-row"', 'class="set-row action danger"'
        )))

        # F. SetLink 带图标 tile（SettingsIconTile）
        a(
            group(
                "带图标的行（.set-tile）",
                link_row("应用锁", "已开启")
                + '<div class="set-div"></div>'
                + '<button class="set-row"><span class="set-tile">'
                + f'<span class="ic">{shield or lock}</span></span>'
                + '<span class="set-row-main"><span class="set-title">隐私记忆</span>'
                + '<span class="set-note">独立空间已开启</span></span>'
                + f'<span class="chev">{CHEV}</span></button>',
            )
        )

        # G. cat-pill（个性化页分类选择，选中态用 .check + --sg-action）
        pills = ""
        for i, (name, color) in enumerate(
            [("生活", "#4C8DFF"), ("工作", "#34C759"), ("随手记", "#FF9F0A")]
        ):
            pills += (
                f'<button class="cat-pill" data-on="{"true" if i == 0 else "false"}">'
                f'<span class="cat-dot" style="background:{color}"></span>'
                f'<span class="cat-name">{name}</span>'
                + (f'<span class="check">{check}</span>' if i == 0 else "")
                + "</button>"
            )
        a(group("分类胶囊（.cat-pill）", f'<div class="cat-grid">{pills}</div>'))

    else:  # dialog
        a(group("恢复默认设置", link_row("点此确认", "弹窗在页面底部固定层")))
        a('<div class="guard-scrim">')
        a('  <div class="confirm-dialog">')
        a("    <h3>恢复默认设置</h3>")
        a("    <p>会把主题色、图标风格等偏好恢复为初始值。</p>")
        a('    <div class="confirm-actions">')
        a('      <button class="btn secondary">取消</button>')
        a('      <button class="btn danger">确认恢复</button>')
        a("    </div>")
        a("  </div>")
        a("</div>")

    a('    <p class="set-version">拾光 · Rust 4.0.0-rc1</p>')
    a("  </main>")
    a("</div>")
    a("</body>")
    a("</html>")
    a("")
    return "\n".join(parts)


def shot(variant: str) -> None:
    """壳页把该变体的 HTML 装进 VIEW_W x VIEW_H 的 iframe 再截图。"""
    html = OUT_HTML[variant]
    png = OUT_PNG[variant]
    h = VIEW_H[variant]
    if not B.SHOT_SH.is_file():
        B.die(f"找不到截图脚本：{B.SHOT_SH}")
    frame = B.OUT_DIR / f"_frame_{variant}.html"
    B.write_text(
        frame,
        "<!doctype html><html><head><meta charset=\"utf-8\">"
        "<style>html,body{margin:0;padding:0;overflow:hidden;background:#000}</style>"
        "</head><body>"
        f'<iframe src="{html.name}" scrolling="no"'
        f' style="display:block;width:{VIEW_W}px;height:{h}px;border:0"></iframe>'
        "</body></html>\n",
    )
    cmd = ["bash", str(B.SHOT_SH), str(frame), str(png), str(max(VIEW_W, 500)), str(h)]
    print(f"[shot {variant}] {' '.join(cmd)}")
    proc = subprocess.run(
        cmd, cwd=str(B.ROOT), capture_output=True, text=True, encoding="utf-8", errors="replace"
    )
    if proc.stdout.strip():
        print(f"[shot] {proc.stdout.strip()}")
    if proc.returncode != 0 or not png.is_file():
        B.die(
            "Edge 无头截图失败。\n"
            f"  退出码：{proc.returncode}\n"
            f"  stderr：{proc.stderr.strip() or '(空)'}\n"
            f"  产物：{png} {'存在' if png.is_file() else '不存在'}"
        )
    # crop_to_viewport() 用的是 build 的模块级 PNG_OUT/VIEW_W/VIEW_H，这里自己裁。
    from PIL import Image

    with Image.open(png) as im:
        dpr = im.size[1] / h
        want = (int(round(VIEW_W * dpr)), im.size[1])
        if im.size != want:
            if im.size[0] < want[0]:
                B.die(f"截图比预期窄：{im.size} < {want}")
            im.crop((0, 0, want[0], want[1])).save(png)


def hex_at(px, x: int, y: int) -> str:
    r, g, b = px[x, y]
    return f"#{r:02X}{g:02X}{b:02X}"


def count_color(px, w: int, h: int, target: str, step: int = 2) -> int:
    return sum(
        1 for y in range(0, h, step) for x in range(0, w, step) if hex_at(px, x, y) == target
    )


def white_runs(px, w: int, h: int, min_run: int = 40) -> list[tuple[int, int]]:
    runs: list[tuple[int, int]] = []
    run = 0
    start = 0
    for y in range(h):
        if px[w // 2, y] == (255, 255, 255):
            if run == 0:
                start = y
            run += 1
        else:
            if run >= min_run:
                runs.append((start, y))
            run = 0
    if run >= min_run:
        runs.append((start, h))
    return runs


def verify_components(png: Path) -> list[str]:
    from PIL import Image

    problems: list[str] = []
    with Image.open(png) as im:
        im = im.convert("RGB")
        w, h = im.size
        px = im.load()

        # .app.settings 纯色底（改造前是首页渐变，左右会不一致）
        for side, x in (("左", 4), ("右", w - 4)):
            c = hex_at(px, x, h // 2)
            if c != BG:
                problems.append(f"右侧留白底色 {c} ≠ {BG}（.app.settings 未生效）" if side == "右"
                               else f"左侧留白底色 {c} ≠ {BG}（.app.settings 未生效）")

        # 分组卡片：中轴应扫到 ≥6 段纯白
        cards = white_runs(px, w, h)
        if len(cards) < 6:
            problems.append(f"中轴只扫到 {len(cards)} 张卡片，应 ≥6（分组卡片没渲染出来）")

        # 开状态开关轨道 = --sg-accent #FF6900
        n_accent = count_color(px, w, h, ACCENT)
        if n_accent < 10:
            problems.append(f"开状态开关轨道没渲染（--sg-accent {ACCENT} 命中 {n_accent}）")

        # 关状态开关轨道 + 图标 tile 底 = --sg-surface-variant #E3E6EC
        n_sv = count_color(px, w, h, SV)
        if n_sv < 10:
            problems.append(f"关状态开关/图标 tile 底没渲染（--sg-surface-variant {SV} 命中 {n_sv}）")

        # 分类胶囊选中勾 = --sg-action #2B2D33（也是正文色，量级应明显）
        n_action = count_color(px, w, h, ACTION)
        if n_action < 10:
            problems.append(f"分类胶囊选中勾没渲染（--sg-action {ACTION} 命中 {n_action}）")

        # danger 行文字 = --sg-danger #E5342A
        n_danger = count_color(px, w, h, DANGER)
        if n_danger < 4:
            problems.append(f"danger 行没渲染（--sg-danger {DANGER} 命中 {n_danger}）")

    return problems


def verify_dialog(png: Path) -> list[str]:
    from PIL import Image

    problems: list[str] = []
    with Image.open(png) as im:
        im = im.convert("RGB")
        w, h = im.size
        px = im.load()

        # scrim 会压暗底色 → 中轴背景不再是纯 #EEF0F4，说明遮罩生效
        bg_mid = hex_at(px, w // 2, h - 8)
        if bg_mid == BG:
            problems.append("scrim 没生效（页面底色仍是纯 #EEF0F4，confirm 弹窗没盖上）")

        # 弹窗卡片：中轴上方应有 ≥100px 连续纯白
        cards = white_runs(px, w, h, min_run=100)
        if not cards:
            problems.append("没找到 ≥100px 的纯白弹窗卡片")

        # 确认按钮 = --sg-danger #E5342A
        n_danger = count_color(px, w, h, DANGER, step=1)
        if n_danger < 200:
            problems.append(f"确认恢复按钮没渲染（--sg-danger {DANGER} 命中 {n_danger}）")

    return problems


def main() -> int:
    global CSS, ICONS, CANON, SPEC, CHEV

    print(f"[root] {B.ROOT}")

    theme_src = B.read_src(B.THEME_RS)
    icons_src = B.read_src(B.ICONS_DATA_RS)

    print("[1/3] 从 theme.rs 抽取 CSS …")
    CSS, stats = B.compose_css(theme_src)
    print(f"      合计 {stats['css_bytes']} 字节")

    print("[2/3] 从 icons_data.rs 抽取图标 …")
    ICONS, CANON, SPEC = B.parse_icons(icons_src)
    CHEV = B.icon_svg("chevron", ICONS, CANON, SPEC)
    print(f"      ICONS {len(ICONS)} 枚，别名 {len(CANON)} 条")

    print("[3/3] 渲染 + 截图 + 断言 …")
    B.OUT_DIR.mkdir(parents=True, exist_ok=True)
    B.SHOT_DIR.mkdir(parents=True, exist_ok=True)

    all_problems: list[str] = []
    for variant in ("components", "dialog"):
        text = build_html(variant)
        B.write_text(OUT_HTML[variant], text)
        print(f"      → {OUT_HTML[variant]}（{len(text.encode('utf-8'))} 字节）")
        shot(variant)
        png = OUT_PNG[variant]
        if not png.is_file():
            B.die(f"截图没生成：{png}")
        problems = verify_components(png) if variant == "components" else verify_dialog(png)
        if problems:
            all_problems += [f"[{variant}] {p}" for p in problems]
        else:
            print(f"      ✓ {variant} 断言通过（{png.name}, {png.stat().st_size} 字节）")

    if all_problems:
        B.die("组件回归没通过：\n  - " + "\n  - ".join(all_problems))

    print(f"[ok] 组件回归全部通过：{OUT_PNG['components']} / {OUT_PNG['dialog']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
