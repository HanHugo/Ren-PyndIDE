// Java 脚本示例：Ren'PyndIDE 内置 BeanShell 引擎解释执行
// 宿主已注入全局方法：sdkStatus()/appInfo()/listProjects()/log()/toast()/addItem() 等
// 用 log() 写插件目录下的 log.txt（运行结果弹窗会展示）

void onStart() {
    log("=== Java 插件启动 ===");
    String app = appInfo();
    String sdk = sdkStatus();
    log("应用信息: " + app);
    log("环境状态: " + sdk);
    addItem("检测环境", "onCheck");
    addItem("项目列表", "onProjects");
    log("已注册菜单：检测环境 / 项目列表");
}

void onCheck() {
    log("--- 环境检测 ---");
    log(sdkStatus());
    toast("环境检测完成，详见日志");
}

void onProjects() {
    log("--- 项目列表 ---");
    log(listProjects());
    toast("项目列表已写入日志");
}

void onStop() {
    log("=== Java 插件停止 ===");
}
