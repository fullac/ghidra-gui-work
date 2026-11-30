# ghidra-gui-work

基于 Ghidra 12.2 的单窗口分析工作区，整合原生项目树、汇编、反编译、函数图与引用面板。

## 启动

准备 Ghidra 12.2 与 JDK 25，在仓库根目录执行：

```sh
export GHIDRA_INSTALL_DIR="/path/to/ghidra_12.2_PUBLIC"
export GHIDRA_JAVA_HOME="/path/to/jdk-25"
sh scripts/ghidra-workspace.sh
# 打开已有项目：
sh scripts/ghidra-workspace.sh --project "/path/demo.gpr"
```

`GHIDRA_JAVA_HOME` 指向包含 `bin/java` 的 JDK 根目录，macOS JDK 通常使用 `Contents/Home`。

## 工作区操作

- **Read**：汇编与反编译并排显示。
- **Trace**：函数图与反编译并排，下方显示引用与调用。
- **Compare**：当前函数与固定参考并排；通过 **Pin reference** 固定、**Clear** 清除参考。
- **Sidebar / Bottom**：折叠侧栏或底栏；**Window → Restore Workspace Layout** 恢复当前布局。
- **Edit → Workspace Theme → Light / Dark**：切换并保存主题，默认明亮。

保留原生右键菜单、快捷键、编辑与跳转历史。新版设置和布局保存在扩展目录的 `.runtime/workspace/`；可用 `GHIDRA_WORKSPACE_HOME` 指定其他目录。

[扩展构建与安装说明](extensions/AnalysisWorkspace/README.md)
