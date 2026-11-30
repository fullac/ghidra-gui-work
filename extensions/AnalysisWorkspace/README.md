# Analysis Workspace

提供独立单窗口工作区与可安装到原 Ghidra 中的浮动工作区扩展。

## 独立工作区

在仓库根目录运行 `sh scripts/ghidra-workspace.sh`，选择已有 `.gpr` 项目或创建本地项目。点击 Import 导入程序，或双击 Project 树中的程序打开。

Read、Trace、Compare 预设作用于整个主窗口。固定参考使用原生 Decompiler 的断开联动快照：导航位置保持独立，名称与类型等编辑仍作用于同一份程序数据；关闭对应程序或退出时释放。

Go to 和 Search 打开原生跳转与文本搜索。工具配置在退出或 File → Save Tool 时保存，之后恢复。

Edit → Workspace Theme → Light / Dark 切换主题，默认使用明亮主题。设置、缓存与布局默认保存在本扩展的 `.runtime/workspace/`，原 `ghidraRun` 继续使用原界面。

## 构建扩展

设置 `GHIDRA_INSTALL_DIR` 和 `GHIDRA_JAVA_HOME` 后，在仓库根目录执行：

```sh
sh extensions/AnalysisWorkspace/scripts/build.sh
```

前者指向 Ghidra 12.2 安装目录，后者指向 JDK 25 根目录。脚本仅为自身进程选择 Java。

## 安装浮动工作区

1. 在 Ghidra 项目窗口选择 File → Install Extensions，用加号选择本扩展 `dist/` 中的 ZIP，重启 Ghidra。
2. 打开 CodeBrowser，在 File → Configure → Configure All Plugins 勾选 AnalysisWorkspacePlugin。
3. 通过 Window → Analysis Workspace 打开浮动工作区，按 F1 查看内置帮助。

浮动工作区的 Read、Trace、Compare 仅调整自身内部布局。预览使用原生反编译配色，程序编辑通过原生视图完成。Following 跟随原生导航，Fixed 固定当前位置，Pin for comparison 设置独立参考，Open in 将位置交给对应原生视图。
