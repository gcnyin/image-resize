// swift-tools-version:6.2
import PackageDescription

let package = Package(
    name: "ImageResize",
    platforms: [.macOS(.v26)],
    targets: [
        // Vendor 的 libwebp 编码器（ImageIO 只能解码 WebP，不能编码）
        .target(
            name: "Clibwebp",
            path: "Vendor/libwebp",
            publicHeadersPath: "src/webp",
            cSettings: [.headerSearchPath(".")]
        ),
        .executableTarget(
            name: "ImageResize",
            dependencies: ["Clibwebp"],
            path: "Sources/ImageResize"
        ),
        .testTarget(
            name: "ImageResizeTests",
            dependencies: ["ImageResize"],
            path: "Tests/ImageResizeTests"
        ),
    ],
    // 部署目标抬到 macOS 26 以用原生 Liquid Glass；语言模式暂留 v5，避免 Swift 6 严格并发连带改造全工程。
    swiftLanguageModes: [.v5]
)
