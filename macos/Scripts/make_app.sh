#!/bin/sh
# 构建 ImageResize.app（自包含 bundle，免安装运行）。
# 用法: Scripts/make_app.sh [debug|release]   （默认 release）
set -euo pipefail
cd "$(dirname "$0")/.."

CONFIG=${1:-release}
SDK_VERSION="$(xcrun --sdk macosx --show-sdk-version)"
set -- -c "$CONFIG"
if [ "${SDK_VERSION%%.*}" -ge 26 ]; then
  # Swift Build 可能把链接 SDK 记为部署目标，影响系统对 Liquid Glass 的启用。
  MIN_VERSION="$(/usr/libexec/PlistBuddy -c 'Print :LSMinimumSystemVersion' Resources/Info.plist)"
  set -- "$@" -Xlinker -platform_version -Xlinker macos -Xlinker "$MIN_VERSION" -Xlinker "$SDK_VERSION"
fi
swift build "$@"
BIN="$(swift build "$@" --show-bin-path)"

APP="${APP_DIR:-build}/ImageResize.app"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources"

cp "$BIN/ImageResize" "$APP/Contents/MacOS/ImageResize"
cp Resources/Info.plist "$APP/Contents/Info.plist"
if [ -f Resources/AppIcon.icns ]; then
  cp Resources/AppIcon.icns "$APP/Contents/Resources/AppIcon.icns"
fi

# ad-hoc 签名：本机可直接运行；分发给别人前需 Developer ID 签名 + 公证
codesign --force --sign - "$APP"

echo "已生成 $APP"
