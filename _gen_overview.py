# -*- coding: utf-8 -*-
"""扫描 momiji-tekuLib/src，生成"全部文件清单"章节并注入到 模组结构总览.md。

说明：
- 职责取"类声明正上方最近的 /** ... */"，而不是文件里第一个 javadoc
  （很多文件第一个 javadoc 属于静态字段）。
- 脚本可重复运行：每次重写文档第 7 节，前面的分析文字不动。
"""
import re
from pathlib import Path

ROOT = Path(r"C:\Users\HONOR\Desktop\DSH-工作区\momiji-tekuLib")
SRC = ROOT / "src"
DOC = ROOT / "模组结构总览.md"
ASSETS = ROOT / "assets" / "content"
ANCHOR = "## 7. 附录：全部文件清单（自动生成）"

json_types = set()
for p in ASSETS.rglob("*.json"):
    json_types.update(re.findall(r'"type"\s*:\s*"([^"]+)"', p.read_text(encoding="utf-8", errors="ignore")))

DECL = re.compile(r"(?m)^\s*public\s+(?:final\s+|abstract\s+)?(class|interface|enum)\s+(\w+)([^{]*)\{")


def class_javadoc(text: str, decl_start: int) -> str:
    """取类声明之前最近的 javadoc 块。"""
    head = text[:decl_start].rstrip()
    end = head.rfind("*/")
    if end < 0 or end < len(head) - 4000:
        return ""
    start = head.rfind("/**", 0, end)
    if start < 0:
        return ""
    block = head[start + 3:end]
    for line in block.splitlines():
        t = line.strip().lstrip("*").strip()
        if not t or t.startswith("@") or t in ("<p>", "</p>"):
            continue
        t = re.sub(r"\{@\w+\s+([^}]+)\}", r"\1", t)
        t = re.sub(r"\{@link\s+([^}]+)\}", r"\1", t)
        t = re.sub(r"</?p>", "", t)
        return t
    return ""


files = []
for p in SRC.rglob("*.java"):
    text = p.read_text(encoding="utf-8", errors="ignore")
    rel = p.relative_to(SRC).as_posix()
    pkg = rel.rsplit("/", 1)[0] if "/" in rel else "(default)"

    m = DECL.search(text)
    decl, cls, desc = "", "", ""
    if m:
        cls = m.group(2)
        rest = re.sub(r"\s+", " ", m.group(3).strip())
        decl = f"{m.group(1)} {cls}" + (f" {rest}" if rest else "")
        desc = class_javadoc(text, m.start())

    desc = desc.replace("|", "\\|")
    if len(desc) > 46:
        desc = desc[:46] + "…"

    tags = []
    if re.search(r"Events\.run\(Trigger\.", text):
        tags.append("⏱")
    if re.search(r"setAccessible|getDeclaredField|getDeclaredMethod|Class\.forName|MethodHandles", text):
        tags.append("⚙")
    if re.search(r"void write\(Writes|void read\(Reads", text):
        tags.append("💾")
    if pkg.endswith(".net") or "extends Packet" in text:
        tags.append("🌐")
    if "/ui/" in rel or pkg.endswith(".ui") or "extends BaseDialog" in text:
        tags.append("🖼")
    if cls and cls in json_types:
        tags.append("📄")

    files.append({"rel": rel, "pkg": pkg, "lines": len(text.splitlines()),
                  "decl": decl, "desc": desc, "tags": "".join(tags)})

groups = {}
for f in files:
    groups.setdefault(f["pkg"], []).append(f)


def pkg_key(p):
    if p == "momijiLib":
        return (0, p)
    if p.startswith("polyblock"):
        return (2, p)
    return (1, p)


out = [f"共 **{len(files)}** 个文件、**{sum(f['lines'] for f in files):,}** 行，分属 **{len(groups)}** 个包。\n"]
if any(not f["decl"] for f in files):
    out.append("> 注：`decl` 为空表示该文件没有 `public` 顶层类型。\n")
for pkg in sorted(groups, key=pkg_key):
    items = sorted(groups[pkg], key=lambda x: x["rel"])
    total = sum(i["lines"] for i in items)
    out.append(f"### `{pkg}` — {len(items)} 文件 / {total:,} 行\n")
    out.append("| 文件 | 行 | 类型 | 职责（类注释） | 标记 |")
    out.append("|---|---:|---|---|---|")
    for i in items:
        out.append(f"| `{i['rel'].split('/')[-1]}` | {i['lines']} | {i['decl']} | {i['desc']} |{(' ' + i['tags']) if i['tags'] else ''} |")
    out.append("")

table = "\n".join(out)
doc = DOC.read_text(encoding="utf-8")
idx = doc.find(ANCHOR)
if idx < 0:
    raise SystemExit("anchor not found")
DOC.write_text(doc[:idx] + ANCHOR + "\n\n" + table, encoding="utf-8")
print(f"ok: {len(files)} files / {len(groups)} packages / doc {len(DOC.read_text(encoding='utf-8').splitlines())} lines")
print(f"missing decl: {sum(1 for f in files if not f['decl'])}  missing desc: {sum(1 for f in files if not f['desc'])}")
