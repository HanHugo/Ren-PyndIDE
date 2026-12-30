# hello-extension 最小示例扩展

## 怎么打包并导入

在 `hello-extension` 目录里，把 `renpy-ext.json` 和 `hello_extension.rpy` 一起压进 zip（注意是**这两个文件直接在 zip 根目录**，不要再多套一层同名文件夹）：

```bash
cd examples/hello-extension
zip ../hello-extension.zip renpy-ext.json hello_extension.rpy
```

然后在 App 的「扩展」页导入这个 `hello-extension.zip`，预览确认静态检查通过后安装。

## 安装后落在哪里

包内没有 `game/` 目录，因此 `hello_extension.rpy` 被自动隔离安装到：

```
<项目>/game/extensions/com.example.hello/hello_extension.rpy
```

## 怎么验证生效

1. 安装完成后回到编辑器，点一次「编译」生成对应的 `.rpyc`。
2. 想立刻触发扩展效果，可以临时在游戏里某处写一行跳转（测试完删掉即可）：

   ```renpy
   jump ext_hello_extension
   ```

   或在游戏内 `Shift+O` 控制台（若开启 developer）执行 `renpy.jump("ext_hello_extension")`。
3. 不想保留时，在「扩展」页卸载本扩展即可——因为文件名带独立扩展 id，不会覆盖你的原游戏文件。
