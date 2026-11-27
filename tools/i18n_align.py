#!/usr/bin/env python3
"""
i18n 对齐工具：保证翻译包 key 与源码 t("...") 调用同步。

用法：
  python3 tools/i18n_align.py scan          # 报告各包缺失/冗余 key
  python3 tools/i18n_align.py clean         # 删除各包中源码已不再使用的冗余 key
  python3 tools/i18n_align.py apply         # 应用 patches/<code>.json 里的译文到对应包
  python3 tools/i18n_align.py stats         # 输出各包覆盖率（相对源码 t() key 数）

设计：
- 源语言是简体中文，源码里 t("中文原文") 的中文原文即 key。
- 缺失 key 运行时回退中文（不空白、不泄漏 key），故缺失不致命，但应尽量减少。
- patches/ 下的补丁是 {"条目key": "译文"}，apply 时并入对应语言包（用户自定义包不受影响）。
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAVA = ROOT / "app/src/main/java"
PACKS = ROOT / "app/src/main/assets/translations"
PATCHES = Path(__file__).resolve().parent / "patches"
KEY_RE = re.compile(r'\bt\("((?:[^"\\]|\\.)*)"')


def source_keys():
    keys = set()
    for f in JAVA.rglob("*.kt"):
        keys.update(KEY_RE.findall(f.read_text(encoding="utf-8")))
    return keys


def load_pack(code):
    p = PACKS / f"{code}.json"
    return json.loads(p.read_text(encoding="utf-8")), p


def save_pack(p, data):
    data["entries"] = dict(sorted(data["entries"].items(), key=lambda kv: kv[0]))
    p.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def codes():
    return [p.stem for p in PACKS.glob("*.json")]


def cmd_scan():
    keys = source_keys()
    print(f"源码 t() 去重 key: {len(keys)}")
    for code in codes():
        data, _ = load_pack(code)
        have = set(data["entries"])
        print(f"  {code:6s} {len(have):4d} 条 | 缺失 {len(keys-have):4d} | 冗余 {len(have-keys):4d}")


def cmd_clean():
    keys = source_keys()
    for code in codes():
        data, p = load_pack(code)
        before = len(data["entries"])
        data["entries"] = {k: v for k, v in data["entries"].items() if k in keys}
        removed = before - len(data["entries"])
        if removed:
            save_pack(p, data)
        print(f"  {code}: 清理冗余 {removed} 条 -> {len(data['entries'])} 条")


def cmd_apply():
    if not PATCHES.exists():
        print("无 patches 目录"); return
    for code in codes():
        pf = PATCHES / f"{code}.json"
        if not pf.exists():
            continue
        patch = json.loads(pf.read_text(encoding="utf-8"))
        data, p = load_pack(code)
        added = 0
        for k, v in patch.items():
            if k not in data["entries"]:
                added += 1
            data["entries"][k] = v
        save_pack(p, data)
        print(f"  {code}: 应用补丁 {len(patch)} 条（新增 {added}）")


def cmd_stats():
    keys = source_keys()
    total = len(keys)
    print(f"源语言条目数: {total}")
    for code in codes():
        data, _ = load_pack(code)
        have = len(set(data["entries"]) & keys)
        print(f"  {code:6s} 覆盖 {have}/{total} = {have/total*100:.1f}%")


if __name__ == "__main__":
    cmd = sys.argv[1] if len(sys.argv) > 1 else "scan"
    {"scan": cmd_scan, "clean": cmd_clean, "apply": cmd_apply, "stats": cmd_stats}[cmd]()
