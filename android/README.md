# 图片工具 · Android

返回仓库总览：[../README.md](../README.md)

一个轻量的 Android 图片编辑小工具，支持 **剪裁**、**按百分比缩放** 与 **90° 旋转**。

- **剪裁**：在图片上拖动四角 / 整体拖动 / 空白处重新框选，应用后裁出选区像素；
  支持自由、原图、1:1、4:3、3:4、16:9、9:16 比例，手势中始终保持比例，
  输出吸附到居中的最大精确整数像素矩形（比例先约分，避免独立四舍五入漂移）。
- **缩放**：按 10%~100% 百分比缩小（如 2048px → 1024px），内容不变只降采样；
  采用"逐级 1/2 步进 + 双线性滤波"的高质量下采样策略，避免大倍率一步缩放产生锯齿。
- **旋转**：向左 / 向右旋转 90°，可连续操作；旋转不回收源图。
- 编辑是循环式的：剪裁/缩放/旋转完成后按当前比例重新居中，可继续在上一步结果上操作，满意后一键保存。
- 保存写入系统相册的 `Pictures/图片工具/` 目录（MediaStore，无需存储权限）。
- 加载时自动按 EXIF 方向摆正照片。

## 界面（对齐 macOS / Windows 桌面版）

- **顶栏只放文件操作**：左侧图标 +「图片工具」标题，右侧「选择图片」「保存」。
  未选图时「选择图片」为实心主按钮、「保存」置灰；选图后「保存」为主按钮，选择图片降为玻璃描边按钮。
  文件操作与编辑操作不再共用一行。
- **空态**：未选图时隐藏编辑面板，画布居中显示玻璃空态卡片（图标块 + 标题 + 引导 + 支持格式）。
- **底部编辑玻璃面板**：24dp 圆角悬浮卡片（渐变填充 + 顶部亮边描边 + 阴影），左右与底部留白；
  只放编辑操作：`剪裁 / 缩放 / 旋转` 三段式分段控件 → 当前模式控件 → 应用 → 信息条。
  模式选中用强调色 tonal 块；主操作（选择图片 / 保存 / 应用剪裁 / 应用缩放）用实心强调色，
  其余按钮为 1dp 描边的玻璃芯片。
  - 剪裁：7 个比例（自由 / 原图 / 1:1 / 4:3 / 3:4 / 16:9 / 9:16）等宽一屏排开，不再横向滚动；
    「全图」+「应用剪裁」一行。
  - 缩放：滑杆一行；`25% / 50% / 75% / 应用缩放` 一行。
  - 旋转：「向左旋转90°」/「向右旋转90°」一行。
- **信息 / 反馈**：信息条放在面板最底部，最多两行；反馈是画布底部的玻璃胶囊
  （成功绿点 / 失败红点 / 提示蓝点，4s / 6s 自动消失）；载入大图超过 200ms 才显示转圈并隐藏空态卡片。
- **响应式**：竖屏用底部编辑面板；手机横屏（高度 < 600dp 且宽 ≥ 480dp）把编辑面板移到右侧，
  顶栏固定在上方、画布独占剩余宽度；宽屏（平板）底部面板限总宽 744dp（内容 720dp）并居中。
  旋转不重建 Activity，编辑状态保留。
- 浅色 / 深色两套玻璃配色见 `values/colors.xml` 与 `values-night/colors.xml`。

## 深浅色适配

- 主题基于 `Theme.AppCompat.DayNight.NoActionBar`，跟随系统深色模式自动切换，无需手动设置。
- 调色板按语义拆分：`values/colors.xml`（浅色）+ `values-night/colors.xml`（深色），
  布局只引用语义色（`canvas_bg` / `panel_bg` / `text_primary` / `text_secondary` / `text_hint`
  / `panel_glass_*` / `chip_*` / `empty_card_*` 等）。
- 浅色：浅灰画布 `#F2F3F7` + 白色面板；深色：`#141414` + `#1E1E1E`（保持原有深色观感）。
- 状态栏 / 导航栏图标明暗跟随模式（`windowLightStatusBar` / `windowLightNavigationBar`）。
- 正文、次要文字、提示文字的对比度均 ≥ 4.5:1（WCAG AA），由 `ThemeColorsTest` 回归校验。
- 剪裁选框画在照片上，使用固定色（白框 + 深色描边），不随主题变化，白底 / 黑底照片上都清晰。

## 压缩策略（恒定压缩率）

保存时**保持原格式**（按文件头魔数嗅探：JPEG / PNG / WebP / HEIF），并保证**体积与像素同比例收敛**：

- **目标字节数 = 源图每像素字节数 × 输出像素数**。即信息密度（压缩率）恒定：
  缩小 50% → 体积约为原图 1/4，绝不因重新编码而变大。
- **JPEG / 有损 WebP**：在该目标体积内二分搜索最大编码质量（下限 40，上限 97），
  优先保证不超出目标，其次尽量高画质。
- **PNG / 无损 WebP**：保持无损直接编码（无损没有质量旋钮，体积由内容决定；
  由于像素变为 1/4，通常同样显著缩小，见下方实测）。
- **HEIF/HEIC 源**：Android 不支持 HEIF 编码，回退为 JPEG（同样按恒定压缩率搜索质量）。
- 下采样采用"逐级 1/2 步进 + 双线性滤波"，避免大倍率一步缩放的锯齿。

实测（50% 缩放，`test_img/` 样例，桌面同算法参考值）：

| 样例 | 原体积 | 旧实现（固定 q92） | 新实现 |
| --- | --- | --- | --- |
| sample_q30.jpg（低质量 JPEG） | 40KB | 44KB（**+11% 反而变大**） | 16KB（39.9%） |
| sample_q85.jpg | 103KB | 44KB（44%） | 25KB（24.7%） |
| sample_lossy.webp | 44KB | （转 JPEG，更大） | 11KB（25.0%） |
| sample_lossless.webp | 418KB | （转 JPEG） | 128KB（30.6%，保持无损） |
| original.png | 717KB | — | 213KB（29.7%，保持无损） |

## 环境

| 组件 | 版本 |
| --- | --- |
| Gradle | 9.8.2（brew 安装，已生成 wrapper 可用 `./gradlew`） |
| Android Gradle Plugin | 9.5.0（内置 Kotlin 编译，无需 kotlin-android 插件） |
| compileSdk / targetSdk | 36 |
| minSdk | 29（Android 10+） |
| JDK | 17 |

## 构建

```sh
./gradlew assembleDebug          # 或：gradle :app:assembleDebug
./gradlew testDebugUnitTest      # 单元测试
```

产物：`app/build/outputs/apk/debug/app-debug.apk`（debug 签名，可直接安装）。

## 测试

```sh
./gradlew testDebugUnitTest
```

- `ImageMathTest`：尺寸换算与编码质量搜索的纯逻辑测试。
- `CropAspectRatioTest`：比例约分、居中整数选区、精确比例吸附与手势边界的纯逻辑测试。
- `ImageOpsTest`：Robolectric 验证 90° 旋转尺寸 / 像素方向、源图保留及比例剪裁精确输出。
- `ImageEncoderPipelineTest`：Robolectric 跑真实 skia 解码/缩放/编码管线，
  用 `test_img/` 内的样例做端到端体积验证（50% 缩放后输出必须小于原图）。
  样例缺失时自动跳过；首次运行会经阿里云镜像下载 android-all 运行时。
- `ThemeColorsTest`：浅色 / 深色两套资源解析、布局取色、状态栏图标明暗，
  玻璃面板 layer-list 背景与阴影、以及正文对比度（WCAG AA ≥ 4.5:1）的回归测试。
- `ThemeScreenshotTest`：Robolectric 原生图形渲染主界面，输出空态（浅 / 深）、
  选图后的剪裁 / 缩放 / 旋转、320dp 窄屏与横屏截图到 `app/build/reports/screenshots/`，
  没有模拟器时也能核对配色与布局。
- `ResponsiveLayoutTest`：竖屏底部面板、手机横屏右侧工具栏、宽屏底部面板限宽的回归测试。
- `MainActivityBusyStateTest`：延迟置灰、转圈、空态卡片切换与反馈胶囊自动消失。

## Release 构建

```sh
./gradlew assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`（正式签名，可直接安装）。

校验签名：

```sh
~/Library/Android/sdk/build-tools/36.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

### 签名说明

- 签名密钥为本目录（Gradle 根目录）的 `imagetool-release.jks`（alias `imagetool`，RSA 2048，有效期 10000 天），
  密码记录在 `keystore.properties`。两者均已 gitignore，**务必备份**——丢失后无法以同一签名发布更新。
- `keystore.properties` 与 `storeFile` 均相对本目录（Gradle 根目录）解析，签名配置在 `app/build.gradle.kts`：存在 `keystore.properties` 时自动签名 release；
  文件缺失时 release 不签名（不可直接安装，仅 debug 可装）。
- 更换机器 / 重建密钥：

  ```sh
  keytool -genkeypair -v -keystore imagetool-release.jks -alias imagetool \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass <你的密码> -keypass <你的密码> \
    -dname "CN=ImageTool, OU=Personal, O=gcnyin, C=CN"
  ```

  然后在 `keystore.properties` 中填入四项：`storeFile` / `storePassword` / `keyAlias` / `keyPassword`。

## 安装

```sh
adb install app/build/outputs/apk/release/app-release.apk   # release（推荐）
adb install app/build/outputs/apk/debug/app-debug.apk       # debug
```

或把 APK 传到手机上直接点击安装（需允许安装未知来源应用）。

## 使用

1. 「选择图片」→ 从相册/文件中选择一张图。
2. 面板头部切换 **剪裁 / 缩放 / 旋转** 模式：
   - 剪裁：在图上拖动选框，7 个比例一屏排开；「全图」切回自由比例并复位，「应用剪裁」；
   - 缩放：拖动滑杆或点 25%/50%/75% 快捷按钮（实时显示目标像素尺寸），「应用缩放」与快捷按钮同行；
   - 旋转：点「向左旋转90°」/「向右旋转90°」立即应用，可连续旋转。
3. 可继续对结果再次剪裁/缩放/旋转，「保存」写入相册 `Pictures/图片工具/`。

## 工程结构

```
app/src/main/kotlin/com/gcnyin/imagetool/
├── MainActivity.kt          # 界面与编辑流程编排
├── ImageLoader.kt           # Uri 解码 + EXIF 摆正 + 大图降采样（工作区上限 4096px）
├── ImageFormat.kt           # 文件头魔数识别格式（JPEG/PNG/WebP/HEIF），保存保持原格式
├── ImageOps.kt              # 逐级下采样缩放 / 90° 旋转 / 精确比例剪裁
├── ImageEncoder.kt          # 恒定压缩率编码（二分搜质量）+ 无损直通
├── ImageSaver.kt            # MediaStore 保存到相册
├── CropOverlayView.kt       # 剪裁选框覆盖层（归一化坐标，手势保持所选比例）
├── CropAspectRatio.kt       # 纯 Kotlin 比例枚举 / 居中整数选区 / 比例吸附数学
└── ImageMath.kt             # 纯尺寸/质量计算（被单元测试覆盖）
app/src/test/kotlin/com/gcnyin/imagetool/
├── ImageMathTest.kt             # 尺寸换算 / 质量搜索纯逻辑测试
├── CropAspectRatioTest.kt       # 比例约分 / 居中选区 / 精确吸附 / 手势边界
├── ImageOpsTest.kt              # Robolectric 验证旋转像素方向与比例剪裁
├── ImageEncoderPipelineTest.kt  # Robolectric 端到端体积验证（读 test_img/）
└── ThemeColorsTest.kt / ThemeScreenshotTest.kt # 深浅色与截图回归
test_img/                  # 端到端测试样例（PNG / JPEG / WebP）
```

## 网络 / 镜像配置

- 依赖仓库：阿里云镜像优先（`google` / `gradle-plugin` / `public`），配置在 `settings.gradle.kts`，
  `google()`、`mavenCentral()` 作为回退。
- Gradle 代理（`127.0.0.1:7890`）配置在用户级 `~/.gradle/gradle.properties`（`systemProp.http(s).proxyHost/Port`），
  同时该文件指定 `org.gradle.java.home` 为本机 JDK 17。
- `local.properties` 指向 SDK：`/Users/smith/Library/Android/sdk`（不入库）。
