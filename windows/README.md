# 图片工具 · Windows

返回仓库总览：[../README.md](../README.md)

Windows 桌面图片小工具（WinUI 3 + .NET），支持**裁剪**、**按百分比缩放**与**90° 旋转**。

- **裁剪**：拖动四角 / 整体拖动 / 空白处重新框选（带三分网格、白框深描边、选区外压暗）；支持自由与 1:1、4:3、3:4、16:9、9:16、原图比例锁定，锁定后拖动四角或重新框选都保持比例。
- **缩放**：10%~100% 滑杆 + 25%/50%/75% 快捷键，实时预览目标像素尺寸。
- **旋转**：向左 / 向右 90°，只做像素重排、不插值，可连续旋转；旋转后宽高互换，并按当前剪裁比例重新居中选区。
- **编辑循环**：裁剪/缩放/旋转可在上一步结果上反复进行，满意后保存。
- **恒定压缩率**：目标字节数 = 源每像素字节 × 输出像素数；JPEG/有损 WebP 在 40~97 内二分搜最大质量，PNG/无损 WebP 保持无损直通（50% 缩放 ≈ 原体积 1/4，绝不因重新编码变大）。
- **加载**：自动按 EXIF 摆正方向；最长边超过 4096px 的工作区自动降采样。
- **格式保持**：按文件头魔数嗅探 JPEG/PNG/WebP/HEIF，保存保持原格式；HEIF 源回退 JPEG。
- **桌面化**：文件选择/另存为对话框（默认原格式单选）、拖放打开、命令行 `ImageResize.exe 图片路径` 直接打开、深浅色跟随系统。

## 构建 / 运行

```sh
dotnet build ImageResize.csproj -c Debug
bin\x64\Debug\net10.0-windows10.0.19041.0\ImageResize.exe [可选图片路径]
```

- 自包含部署（`WindowsAppSDKSelfContained=true`），无需安装 Windows App SDK 运行时。
- 单工程无解决方案文件，VS 直接打开 `ImageResize.csproj` 选 x64 平台即可。
- 工程默认平台为 x64，直接 `dotnet build` 即可；也可显式传 `-p Platform=x64`。

## 打包发布

### Release 目录包（自包含，免安装运行时）

```sh
dotnet publish ImageResize.csproj -c Release
```

产物：`bin\x64\Release\net10.0-windows10.0.19041.0\publish\`。
把**整个 publish 文件夹**拷给别人即可运行，目标机器无需安装 .NET 或 Windows App SDK 运行时。

### 打包单一 exe 文件

```sh
dotnet publish ImageResize.csproj -c Release -r win-x64 ^
  -p PublishSingleFile=true ^
  -p IncludeNativeLibrariesForSelfExtract=true ^
  -p EnableCompressionInSingleFile=true
```

产物：`bin\x64\Release\net10.0-windows10.0.19041.0\win-x64\publish\ImageResize.exe`（约 96 MB 的单个 exe）。

说明：

- 工程已内置 `EnableMsixTooling=true`——WASDK 2.x 单文件发布内嵌 resources.pri 所必需，缺了会直接报错。
- `IncludeNativeLibrariesForSelfExtract` 把 XAML / SkiaSharp 等原生 DLL 一并打进 exe，首次启动解压到临时目录（略慢），之后启动正常。
- 不加 `EnableCompressionInSingleFile=true` 则体积更大（约 +30 MB）但免去解压、启动更快。
- 旁边的 `*.pdb` 是调试符号，不需要随包分发。

## 已知问题（待修复）

### 画布缺少 12 像素内缩，剪裁框描边会溢出图片边界

三端对照里只有 Windows 没给画布中的图片留白：

| 端 | 实现 | 留白 |
| --- | --- | --- |
| macOS | `MainWindow.swift` → `canvasInset = 12`，`fittedRect()` 按 `size - 2 * canvasInset` 计算显示区 | 12pt |
| Android | `activity_main.xml` → `ivImage` 的 `android:padding="12dp"` | 12dp |
| Windows | `MainWindow.xaml.cs` → `SyncImageRect()` 直接用 `CanvasHost.ActualWidth/ActualHeight` 做 fitCenter，`ImageCtrl` 无 `Margin` | **无** |

原因在 macOS 侧的注释里写得很清楚：剪裁选框的白线 + 深色描边会向选框外扩约 3pt，图像铺满画布时外扩部分会落在覆盖层边界上被裁切（表现为边框"缺半条"）。Windows 上不会裁切，但白线会画进画布外的 16/8/16/12 margin 区，看起来像悬在图片外沿。

- **影响**：满图剪裁时白框压在图片边界上，与 macOS 观感不一致；旋转 90° 后宽高互换，贴边一侧更明显。
- **修复方向（二选一，推荐 A）**：
  - A. `SyncImageRect()` 里改用 `dw - 24` / `dh - 24` 计算 fitCenter，XAML 不动，覆盖层的 `SetImageRect` 自动跟随。
  - B. 给 `ImageCtrl` 加 `Margin="12"`，`SyncImageRect()` 改为按 `ImageCtrl.ActualWidth/ActualHeight` 计算；可读性好，但依赖布局时机。
- **验收**：满图剪裁白框与描边完整可见、不外溢；缩放/旋转后图片四周始终留 12（逻辑）像素，覆盖层与图片矩形严格对齐；与 macOS 同尺寸窗口对比留白一致。
