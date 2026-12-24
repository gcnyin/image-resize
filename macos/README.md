# 图片工具 · macOS

桌面图片小工具，支持**裁剪**、**按百分比缩放**与**90° 旋转**。

返回仓库总览：[../README.md](../README.md)

## 构建 / 运行

依赖：Xcode 26+（Swift 6+），macOS 26+。所有命令都在本目录（`macos/`）执行。

```sh
swift build
.build/debug/ImageResize [可选图片路径]
```

- 单工程无 Xcode 项目文件，SPM 直出可执行文件。
- 验证 Liquid Glass 和系统控件外观时请运行打包后的 `.app`（见下）。`swift run` 启动的裸进程窗口行为不完整。

## 测试

```sh
swift test
```

## 打包发布

### 本地 .app bundle

```sh
Scripts/make_app.sh          # release（默认）
Scripts/make_app.sh debug    # debug
```

产物：`build/ImageResize.app`（含图标、ad-hoc 签名，双击即用）。

### 分发给别人

当前 bundle 是 **ad-hoc 签名**，拷给同一台机器没问题；分发到别的机器需要：

```sh
codesign --force --options runtime --sign "Developer ID Application: <你的证书>" build/ImageResize.app
xcrun notarytool submit <zip> --apple-id <id> --team-id <tid> --password <pwd>
xcrun stapler staple build/ImageResize.app
```
