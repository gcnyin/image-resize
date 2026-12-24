# 图片工具（image-resize）

跨平台图片小工具合集：支持**裁剪**、**按百分比缩放**与**90° 旋转**；Android / Windows / macOS 三端均支持**常见比例剪裁**。三端基础算法与交互保持一致。
原先是三个独立仓库，现合并到本仓库的三个目录中，各自工程结构、构建方式保持不变。

| 目录 | 平台 | 技术栈 |
| --- | --- | --- |
| [`android/`](android/) | Android 10+ | Kotlin + AppCompat（Gradle） |
| [`windows/`](windows/) | Windows 10/11 | WinUI 3 + .NET 10 + SkiaSharp |
| [`macos/`](macos/) | macOS 26+ | SwiftUI + Image I/O + vendor libwebp |
| [`cli/`](cli/) | 跨平台命令行 | Go 标准库（仅缩放：JPEG/PNG） |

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

## WebP 无损识别

`VP8L` 是 WebP 的"无损"标记，但它不一定落在固定偏移：ICCP / EXIF / XMP 等元数据块长度不固定，
会把 `VP8L` 推后。三端都改为按 RIFF 结构逐个 chunk 遍历，用**首个图像数据块**
（`VP8L` / `VP8 `）判定，动图则看 `ANMF` 帧内的数据块；判定为无损的源保存时保持无损编码。

- Windows：`windows/Services/ImageFormat.cs` → `IsWebpLossless`
- Android：`android/app/src/main/kotlin/com/gcnyin/imagetool/ImageFormat.kt` → `isWebpLossless`
- macOS：`macos/Sources/ImageResize/Services/ImageFormat.swift` → `isWebpLossless`
