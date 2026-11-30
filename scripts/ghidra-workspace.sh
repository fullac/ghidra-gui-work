#!/bin/sh
# 用途：用隔离设置和指定 JDK 启动单窗口 Ghidra 工作区，保留原安装和原界面配置。
set -eu
workspace_root=$(CDPATH= cd -- "$(dirname -- "$0")/../extensions/AnalysisWorkspace" && pwd)
: "${GHIDRA_INSTALL_DIR:=$HOME/Documents/ghidra_12.2_PUBLIC}"
JAVA_HOME="${GHIDRA_JAVA_HOME:-$HOME/.local/share/jdks/temurin-25/Contents/Home}"
export GHIDRA_INSTALL_DIR JAVA_HOME
if [ "${1:-}" = "--help" ]; then
    printf '%s\n' 'Usage: sh scripts/ghidra-workspace.sh [--project /path/project.gpr]' \
        'Environment: GHIDRA_INSTALL_DIR, GHIDRA_JAVA_HOME, GHIDRA_WORKSPACE_HOME'
    exit 0
fi
if [ "$#" -ne 0 ]; then
    if [ "$#" -ne 2 ] || [ "$1" != "--project" ]; then
        printf '%s\n' 'Usage: sh scripts/ghidra-workspace.sh [--project /path/project.gpr]' >&2
        exit 1
    fi
    # 编译需要切换目录，项目相对路径仍按调用者的工作目录解析。
    case "$2" in
        /*) ;;
        *) set -- --project "$PWD/$2" ;;
    esac
fi
if [ ! -x "$JAVA_HOME/bin/java" ] || [ ! -f "$GHIDRA_INSTALL_DIR/Ghidra/application.properties" ]; then
    printf '%s\n' 'Ghidra or JDK not found. Set GHIDRA_INSTALL_DIR and GHIDRA_JAVA_HOME.' >&2
    exit 1
fi
workspace_profile=${GHIDRA_WORKSPACE_HOME:-"$workspace_root/.runtime/workspace"}
mkdir -p "$workspace_profile/settings" "$workspace_profile/cache" "$workspace_profile/temp"
cd "$workspace_root"
"$GHIDRA_INSTALL_DIR/support/gradle/gradlew" classes writeWorkspaceClasspath --no-daemon --console=plain
exec "$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED \
    --add-opens=java.desktop/sun.awt=ALL-UNNAMED \
    --add-opens=java.desktop/sun.swing=ALL-UNNAMED \
    -Dapple.awt.application.name='Ghidra Workspace' \
    -Dapplication.settingsdir="$workspace_profile/settings" \
    -Dapplication.cachedir="$workspace_profile/cache" \
    -Dapplication.tempdir="$workspace_profile/temp" \
    -Dworkspace.profile="$workspace_profile" \
    -cp "$(cat build/workspace-classpath.txt)" \
    local.analysisworkspace.WorkspaceApplication "$GHIDRA_INSTALL_DIR" "$@"
