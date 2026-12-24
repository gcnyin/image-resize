# 图片工具（image-resize）

跨平台图片小工具合集：支持**裁剪**、**按百分比缩放**与**90° 旋转**；Android / Windows / macOS 三端均支持**常见比例剪裁**。三端基础算法与交互保持一致。
原先是三个独立仓库，现合并到本仓库的三个目录中，各自工程结构、构建方式保持不变。

| 目录 | 平台 | 技术栈 |
| --- | --- | --- |
| [`android/`](android/) | Android 10+ | Kotlin + AppCompat（Gradle） |
| [`windows/`](windows/) | Windows 10/11 | WinUI 3 + .NET 10 + SkiaSharp |
| [`macos/`](macos/) | macOS 13+ | SwiftUI + Image I/O + vendor libwebp |
| [`cli/`](cli/) | 跨平台命令行 | Go 标准库（仅缩放：JPEG/PNG） |

## 共同功能

- **裁剪**：拖动四角 / 整体拖动 / 空白处重新框选（三分网格、白框深描边、选区外压暗）。
- **比例剪裁**：自由 / 原图 / 1:1 / 4:3 / 3:4 / 16:9 / 9:16；选比例后默认居中最大选区，拖动时锁定比例，应用时吸附到精确整数像素。
- **旋转**：向左 / 向右 90°，可连续旋转；旋转后按当前剪裁比例重新居中选区。
- **缩放**：10%~100% 滑杆、可直接输入的百分比和 25%/50%/75% 预设，实时显示目标像素尺寸。
- **编辑循环**：裁剪 / 缩放 / 旋转可反复在上一步结果上操作，满意后保存。
- **恒定压缩率**：目标字节数 = 源图每像素字节数 × 输出像素数；JPEG / 有损 WebP 在 40~97
  内二分搜索最大质量，PNG / 无损 WebP 无损直通。50% 缩放时体积约为原图 1/4，不会因重新编码而变大。
- **加载**：自动按 EXIF 方向摆正；最长边超过 4096px 的工作区自动降采样。
- **格式保持**：按文件头魔数嗅探 JPEG / PNG / WebP / HEIF，保存保持原格式。
- **界面**：三端均跟随系统深浅色。Android / Windows 使用悬浮玻璃底部面板 + 分段式模式控件；
  macOS 使用原生工具栏 + 右侧检查器，并补齐菜单栏、快捷键、撤销/重做和未导出修改保护。
  Android 把「选择图片 / 保存」独立到顶栏、空态用居中卡片。

## 平台差异

| 项 | Android | Windows | macOS |
| --- | --- | --- | --- |
| 编解码 | Android skia | SkiaSharp | Image I/O + libwebp 1.5.0 |
| HEIF 源 | 回退 JPEG | 回退 JPEG | 原生 HEIC 编码，保留 HEIC |
| 保存位置 | 相册 `Pictures/图片工具/` | 另存为对话框 | 另存为对话框 |
| 桌面能力 | — | 拖放 / 命令行打开 / Mica 材质 / 深浅色跟随 | 拖放 / 文件打开事件 / 菜单与快捷键 / 撤销重做 / 视图缩放 |
| 比例剪裁 | 支持 | 支持 | 支持 |
| 90° 旋转 | 支持 | 支持 | 支持 |
| 深浅色 | DayNight 主题自动切换 | 跟随系统 | 跟随系统 |
| 编辑面板 | 悬浮玻璃卡片；横屏改右侧工具栏 | Mica 悬浮玻璃卡片 | 原生工具栏 + 右侧检查器 |

Windows 最小窗口为 860×620；macOS 最小窗口为 680×500，可隐藏检查器给画布让位。Android 竖屏把文件操作独立到顶栏
（选择图片 / 保存），编辑面板只放模式分段 + 当前模式控件：裁剪比例 7 项等分一屏排开，
缩放快捷比例与应用同一行，无图时隐藏编辑面板；手机横屏（高度 < 600dp）把编辑面板移到右侧，
顶栏固定在上方。

## 构建

```sh
# Android
cd android && ./gradlew assembleDebug

# Windows（Windows 上执行）
cd windows && dotnet build ImageResize.csproj -c Debug -p Platform=x64

# macOS
cd macos && swift build

# CLI（任意平台）
cd cli && go build -o imgresize .
```

各平台的详细说明（测试、打包、签名、发布）见对应目录的 README。

## 目录结构

```
image-resize/
├── android/     # Android 工程（Gradle 根目录，含 app 模块与 test_img 样例）
├── windows/     # Windows 工程（单 csproj，含 samples 样例）
├── macos/       # macOS 工程（Swift Package，含 Vendor/libwebp 与测试）
├── cli/         # Go 命令行工程（仅缩放，无裁剪）
└── README.md
```

## WebP 无损识别

`VP8L` 是 WebP 的"无损"标记，但它不一定落在固定偏移：ICCP / EXIF / XMP 等元数据块长度不固定，
会把 `VP8L` 推后。三端都改为按 RIFF 结构逐个 chunk 遍历，用**首个图像数据块**
（`VP8L` / `VP8 `）判定，动图则看 `ANMF` 帧内的数据块；判定为无损的源保存时保持无损编码。

- Windows：`windows/Services/ImageFormat.cs` → `IsWebpLossless`
- Android：`android/app/src/main/kotlin/com/gcnyin/imagetool/ImageFormat.kt` → `isWebpLossless`
- macOS：`macos/Sources/ImageResize/Services/ImageFormat.swift` → `isWebpLossless`
