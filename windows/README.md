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
- **界面与材质**：单窗布局与 macOS 版一致——画布下方悬浮玻璃面板，顶行模式分段控件与选择/保存，有图后展开分隔线、单行操作区与信息行；窗口背景仅使用系统开箱即用的 Mica 材质。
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
