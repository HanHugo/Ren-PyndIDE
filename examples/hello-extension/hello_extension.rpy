# 最小示例扩展脚本
# 不含 game/ 目录时，本文件会被映射到项目 game/extensions/com.example.hello/hello_extension.rpy。
# 独立命名 label，避免与原游戏同名 label/screen 冲突（Ren'Py 会因同名 label 冲突拒绝编译）。

label ext_hello_extension:
    "Hello，扩展已安装并正常运行！"
    return
