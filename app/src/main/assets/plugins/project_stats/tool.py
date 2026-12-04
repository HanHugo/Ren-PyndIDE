"""示例 AI 工具插件：统计当前项目的 .rpy 文件数与总行数。

实现 run(arguments, context) -> dict。启用后工具名 plugin_project_stats
会注册进 AI 助手的工具表，模型可按需调用。
"""
import os


def run(arguments, context):
    root = context.get("project_root", "")
    if not root:
        return {"ok": False, "error": "没有打开的项目", "plugin": "project_stats"}
    game = os.path.join(root, "game")
    files = 0
    lines = 0
    for dirpath, _, names in os.walk(game):
        for name in names:
            if name.endswith(".rpy"):
                files += 1
                try:
                    with open(os.path.join(dirpath, name), encoding="utf-8", errors="ignore") as f:
                        lines += sum(1 for _ in f)
                except OSError:
                    pass
    return {
        "ok": True,
        "files": files,
        "lines": lines,
        "plugin": "project_stats",
    }
