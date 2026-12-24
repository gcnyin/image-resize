# 图片工具 · macOS

Windows 桌面图片小工具 [image-resize-win](../windows) 的 macOS 版（SwiftUI + Image I/O + vendor libwebp），支持**裁剪**、**按百分比缩放**与**90° 旋转**。
返回仓库总览：[../README.md](../README.md)

- **裁剪**：拖动四角 / 整体拖动 / 空白处重新框选（带三分网格、白框深描边、选区外压暗）。
- **比例裁剪**：自由 / 原图 / 1:1 / 4:3 / 3:4 / 16:9 / 9:16；选比例后默认居中最大选区，拖动时锁定比例，应用时吸附到精确整数像素。右侧检查器可直接输入位置与宽高像素值。
- **旋转**：向左 / 向右 90°，可连续旋转；旋转后未应用的裁剪选区会随图片一起旋转，固定比例自动交换横纵。
- **缩放**：10%~100% 滑杆、可直接输入的百分比和 25%/50%/75% 预设，实时预览目标像素尺寸。
- **视图缩放**：与输出缩放分开；支持实际大小、适合窗口、放大、缩小和滚动平移，100% 按屏幕物理像素呈现。
- **编辑循环**：裁剪 / 缩放 / 旋转可反复在上一步结果上操作；Edit 菜单提供带操作名称的撤销、重做（⌘Z / ⇧⌘Z）。
- **恒定压缩率**：目标字节数 = 源每像素字节 × 输出像素数；JPEG/有损 WebP 在 40~97 内二分搜最大质量，PNG/无损 WebP 保持无损直通（50% 缩放 ≈ 原体积 1/4，绝不因重新编码变大）。
- **加载**：自动按 EXIF 摆正方向；最长边超过 4096px 的工作区自动降采样。
- **格式保持**：按文件头魔数嗅探 JPEG/PNG/WebP/HEIF，导出保持原格式。
- **原生桌面行为**：标准标题栏与工具栏、原生右侧检查器、系统按钮 / 分段控件 / 滑杆 / 菜单；File 菜单提供打开…与导出…，拖放时有目标高亮与类型提示，命令行 `ImageResize 图片路径` 仍可直接打开，Finder 的“打开方式”通过系统打开事件接入。
- **导出与保护**：“导出…”始终生成副本并在成功后记录已导出基线；有未导出修改时，打开其他图片、拖入新图、关闭窗口或退出前都会询问。窗口标题显示源文件名，修改后带“已编辑”状态。
- **可访问性**：裁剪支持像素数值输入与 Tab / Full Keyboard Access 键盘路径；操作结果通过状态栏和 VoiceOver 公告反馈；字体使用语义样式，控件保留系统对比度和增加对比度行为。

## 与 Windows 版的差异

| 项 | Windows（SkiaSharp） | macOS（本工程） |
|---|---|---|
| HEIF 源 | 无法编码，回退 JPEG | ImageIO 原生 HEIC 编码，**保留 HEIC** |
| WebP 编码 | Skia 内置 libwebp | ImageIO 只能解码，vendor libwebp 1.5.0 编码（`Vendor/libwebp`，Apache-2.0） |
| 无损 WebP | Skia 无损直通 | libwebp `lossless=1` 无损直通（有单元测试逐像素验证） |
| 大图降采样 | 逐级 1/2 手工下采样 | `CGImageSourceCreateThumbnailAtIndex` 一次完成摆正 + 高质量降采样（上限同为 4096） |
| 裁剪角手柄 | 臂画在边框线上（圆头端帽，HiDPI 下过渡发糊） | 臂同样压在边框线上融合为一条粗线，但用平头端帽，臂端与细线过渡整齐（四边像素级验证） |
| 元数据 | 重新编码不保留 EXIF | 同样不保留（行为一致） |

## 构建 / 运行

依赖：Xcode 15+（Swift 5.9+），macOS 13+。所有命令都在本目录（`macos/`）执行。

```sh
swift build
.build/debug/ImageResize [可选图片路径]
```

- 单工程无 Xcode 项目文件，SPM 直出可执行文件。
- 验证原生工具栏和系统控件外观时请运行打包后的 `.app`（见下）。`swift run` 启动的裸进程窗口行为不完整。

## 菜单与快捷键

| 命令 | 快捷键 |
|---|---|
| 打开… | ⌘O |
| 导出… | ⇧⌘E |
| 撤销 / 重做 | ⌘Z / ⇧⌘Z |
| 实际大小 / 适合窗口 | ⌘0 / ⌘9 |
| 放大 / 缩小 | ⌘+ / ⌘− |
| 显示 / 隐藏检查器 | ⌥⌘I |

## 测试

```sh
swift test
```

覆盖：魔数嗅探、WebP 无损判定（RIFF 遍历，含元数据块后与动图帧）、目标尺寸（.5 靠偶数，与 .NET `MathF.Round` 一致）、质量二分、缩放/裁剪尺寸、比例选区约束与整数像素吸附、90° 旋转尺寸与像素方向、旋转后的选区与比例映射、撤销/重做历史与导出基线、大图上限降采样、JPEG 恒定压缩率、PNG 无损回路、HEIC 保留、无损 WebP 逐像素一致、有损 WebP 恒定压缩率。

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

## 目录结构

```
macos/
├── Package.swift              # SPM 清单（Clibwebp + ImageResize + 测试）
├── Sources/ImageResize/
│   ├── ImageResizeApp.swift   # 入口：窗口场景、菜单命令、退出与未导出保护
│   ├── MainWindow.swift       # 主窗口布局、工具栏与状态栏
│   ├── Views/
│   │   ├── CanvasView.swift   # 画布、视图缩放、拖放目标与进度浮层
│   │   ├── CropOverlay.swift  # 裁剪覆盖层（手势 + Canvas 直绘，支持比例锁定与指针反馈）
│   │   ├── InspectorView.swift# 右侧检查器与像素级裁剪输入
│   │   └── WindowAccessor.swift # 窗口标题/代表文件与关闭保护
│   ├── Models/
│   │   ├── EditorModel.swift  # 编辑状态、文件流程、导出与未导出保护
│   │   ├── EditorHistory.swift# 可重放的操作历史、撤销/重做与选区恢复
│   │   ├── LoadedImage.swift
│   │   └── CropAspectRatio.swift # 常见比例与纯选框约束数学
│   └── Services/
│       ├── ImageFormat.swift  # 魔数嗅探 + WebP 无损位探测
│       ├── ImageLoader.swift  # EXIF 摆正 + 4096 上限
│       ├── ImageOps.swift     # 逐级下采样缩放、归一化裁剪
│       ├── ImageEncoder.swift # 恒定压缩率：二分搜质量（ImageIO: JPEG/PNG/HEIC）
│       ├── WebPEncoder.swift  # libwebp 封装（有损/无损）
│       ├── ImageMath.swift    # 纯数学，独立可测
│       └── Panels.swift       # 打开/导出窗口 sheet
├── Tests/ImageResizeTests/    # 单元测试
├── Resources/                 # Info.plist、AppIcon.icns
├── Scripts/make_app.sh        # 打包 .app bundle
└── Vendor/libwebp/            # libwebp 1.5.0（enc+dec+dsp+utils+sharpyuv，Apache-2.0）
```
