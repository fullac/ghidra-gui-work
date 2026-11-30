#!/bin/sh
# 用途：用指定的 JDK 和 Ghidra SDK 构建扩展，不修改默认 Java 或原安装。
set -eu
cd "$(dirname "$0")/.."
: "${GHIDRA_INSTALL_DIR:=$HOME/Documents/ghidra_12.2_PUBLIC}"
JAVA_HOME="${GHIDRA_JAVA_HOME:-$HOME/.local/share/jdks/temurin-25/Contents/Home}"
export GHIDRA_INSTALL_DIR JAVA_HOME
exec "$GHIDRA_INSTALL_DIR/support/gradle/gradlew" buildExtension writeWorkspaceClasspath --no-daemon "$@"
