"""示例 Host 能力探针插件。

演示 ai_tool 插件如何通过 context["host"] 调用 App 的底层原生能力。
本插件在 manifest.json 的 permissions 里声明了所需权限：
  app_info / sdk_status 为公开能力（无需声明）；
  project.read 用于 list_projects；ui 用于 show_message。
"""
import json


def run(arguments, context):
    host = context.get("host")
    if not host:
        return {"ok": False, "error": "当前运行环境不支持 host 能力桥"}

    # 1) App 版本与架构（公开能力）
    info = host.call("app_info")
    # 2) SDK / 引擎 / 工具链 / Termux 状态（公开能力）
    sdk = host.call("sdk_status")
    # 3) 最近项目列表（需要 project.read 权限）
    projects = host.call("list_projects")

    result = {
        "app": info.get("result") if info.get("ok") else info.get("error"),
        "sdk": sdk.get("result") if sdk.get("ok") else sdk.get("error"),
        "projects": projects.get("result", {}).get("projects", [])
                    if projects.get("ok") else projects.get("error"),
    }

    # 4) 可选：弹出一条 Toast（需要 ui 权限）
    if arguments.get("toast"):
        host.call("show_message", text="Host 能力探针运行完成")

    return {"ok": True, "result": result, "plugin": "host_probe"}
