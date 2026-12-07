#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""DiaryNative 死代码可达性分析。

从入口（MainActivity + AndroidManifest 声明的组件）出发做图遍历，
凡是不可达的 .kt 文件即为「无引用」候选，删除不会影响编译或运行。
"""
import os
import re
import sys
from collections import defaultdict

ROOT = r"C:\Users\Administrator\Desktop\DiaryNative"
SRC = os.path.join(ROOT, "app", "src", "main")

# ---------- 收集源码 ----------
files = []
for dirpath, _dirs, names in os.walk(os.path.join(SRC, "java")):
    for n in names:
        if n.endswith(".kt"):
            files.append(os.path.join(dirpath, n))

kotlin_kw = {
    "class", "object", "interface", "fun", "typealias", "val", "var",
    "package", "import", "return", "when", "if", "else", "for", "while",
    "internal", "private", "public", "companion", "data", "sealed", "enum",
    "const", "expect", "actual", "annotation", "inline", "suspend",
}

decl_re = re.compile(
    r"^\s*(?:(?:private|internal|public|protected)\s+)?"
    r"(?:data\s+|sealed\s+|enum\s+|annotation\s+|inline\s+|value\s+|expect\s+|actual\s+|external\s+)*"
    r"(class|object|interface|typealias|fun)\s+(\w+)"
    r"|^\s*(?:const\s+)?(?:private|internal|public|protected)?\s*"
    r"(?:const\s+)?(val|var)\s+(\w+)"
    r"|^\s*(@\w+[\w.:()\s,]*\s*)*(?:internal|public)?\s*fun\s+(\w+)",
    re.M,
)

# 简化：分别用更稳的正则抽取顶层符号
TOP_CLASS = re.compile(r"^(?:@\w+[\w.:()\[\]\s,'\"]*\s*)*(?:(?:private|internal|public|protected)\s+)?(?:data\s+|sealed\s+|enum\s+|value\s+|annotation\s+|inline\s+|expect\s+|actual\s+)*(class|object|interface|typealias)\s+(\w+)", re.M)
TOP_FUN   = re.compile(r"^(?:@\w+[\w.:()\[\]\s,'\"]*\s*)*(?:(?:private|internal|public|protected)\s+)?(?:inline\s+|suspend\s+|expect\s+|actual\s+|external\s+|operator\s+|infix\s+)*fun\s+(?:<[^>]*>\s*)?(\w+)", re.M)
TOP_PROP  = re.compile(r"^(?:@\w+[\w.:()\[\]\s,'\"]*\s*)*(?:(?:private|internal|public|protected)\s+)?(?:const\s+)?(?:inline\s+)?(val|var)\s+(\w+)", re.M)

decls = {}          # file -> set(symbol)
for f in files:
    try:
        with open(f, "r", encoding="utf-8", errors="ignore") as fh:
            content = fh.read()
    except OSError:
        continue
    # 去掉注释，避免把注释里的名字当声明
    content_nc = re.sub(r"/\*.*?\*/", " ", content, flags=re.S)
    content_nc = re.sub(r"//[^\n]*", "", content_nc)
    syms = set()
    for rx, grp in ((TOP_CLASS, 2), (TOP_FUN, 1), (TOP_PROP, 2)):
        for m in rx.finditer(content_nc):
            name = m.group(grp)
            if name and name not in kotlin_kw:
                syms.add(name)
    decls[f] = syms

# ---------- 符号 -> 声明文件 ----------
owner = defaultdict(set)
for f, syms in decls.items():
    for s in syms:
        owner[s].add(f)

def rel(p):
    return os.path.relpath(p, ROOT).replace("\\", "/")

def read_nc(path):
    with open(path, "r", encoding="utf-8", errors="ignore") as fh:
        c = fh.read()
    c = re.sub(r"/\*.*?\*/", " ", c, flags=re.S)
    c = re.sub(r"//[^\n]*", "", c)
    return c

# ---------- 入口集合 ----------
roots = set()
manifest = os.path.join(SRC, "AndroidManifest.xml")
manifest_names = set()
if os.path.exists(manifest):
    mc = read_nc(manifest)
    for m in re.finditer(r'android:name\s*=\s*"([^"]+)"', mc):
        v = m.group(1).strip()
        short = v.split(".")[-1]
        manifest_names.add(short)
        manifest_names.add(v)
for f in files:
    syms = decls[f]
    if any(s in manifest_names for s in syms):
        roots.add(f)
main = os.path.join(SRC, "java", "com", "diary", "app", "MainActivity.kt")
if os.path.exists(main):
    roots.add(main)

print("== 入口文件 ==")
for r in sorted(roots):
    print("  " + rel(r))

# ---------- 建边：文件引用了哪些文件 ----------
cache = {f: read_nc(f) for f in files}

def refs_of(target, symbol_table):
    """找出 target 文件代码中使用的、归属于其它文件的符号。"""
    c = cache[target]
    used = set(re.findall(r"\b[A-Za-z_]\w*\b", c))
    out = set()
    for s in used:
        for owner_f in symbol_table.get(s, ()):  # 可能多个同名
            if owner_f != target:
                out.add(owner_f)
    return out

# ---------- BFS ----------
reachable = set(roots)
frontier = list(roots)
while frontier:
    cur = frontier.pop()
    for nxt in refs_of(cur, owner):
        if nxt not in reachable:
            reachable.add(nxt)
            frontier.append(nxt)

allrel = sorted(files, key=rel)
dead = [f for f in allrel if f not in reachable]
alive = [f for f in allrel if f in reachable]

print("\n== 可达（仍在使用）文件 %d 个 ==" % len(alive))
for f in alive:
    print("  L  " + rel(f))
print("\n== 不可达（疑似无引用）文件 %d 个 ==" % len(dead))
for f in dead:
    print("  D  " + rel(f))
