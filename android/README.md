# 图片工具 · Android

返回仓库总览：[../README.md](../README.md)

一个轻量的 Android 图片编辑小工具，支持 **剪裁**、**按百分比缩放** 与 **90° 旋转**。

- **剪裁**：在图片上拖动四角 / 整体拖动 / 空白处重新框选，应用后裁出选区像素；
  支持自由、原图、1:1、4:3、3:4、16:9、9:16 比例，手势中始终保持比例，
  输出吸附到居中的最大精确整数像素矩形（比例先约分，避免独立四舍五入漂移）。
- **缩放**：按 10%~100% 百分比缩小（如 2048px → 1024px），内容不变只降采样；
  滑杆行程为 0~100（50% 位于正中央），有效百分比钳制不低于 10%，拖过头弹回下限；
  采用"逐级 1/2 步进 + 双线性滤波"的高质量下采样策略，避免大倍率一步缩放产生锯齿。
- **旋转**：向左 / 向右旋转 90°，可连续操作；旋转不回收源图。
- 编辑是循环式的：剪裁/缩放/旋转完成后按当前比例重新居中，可继续在上一步结果上操作，满意后一键保存。
- 保存写入系统相册的 `Pictures/图片工具/` 目录（MediaStore，无需存储权限）。
- 加载时自动按 EXIF 方向摆正照片。

## 界面（取景台 / Framing Studio · P0）

按已通过评审的改版方案完成 P0 视觉重构；图像算法与保存语义未变。

- **顶栏**：空态只保留品牌块与 `图片工具 / FRAMING STUDIO`；
  载入后展示文件身份区 + 次级「保存」胶囊。
  文件身份区整块可点（48dp 高）→ 重新打开系统选图器；文件名通过
  `ContentResolver` 查询 `OpenableColumns.DISPLAY_NAME`，取不到或为空时回退「未命名图片」，
  载入失败保持旧图与旧文件名。保存胶囊视觉 36dp 高，外层点击容器 48dp 高。
- **空态**：全屏单主按钮「选择一张图片」（56dp 高）；暖纸 / 夜拍画布各自配示例拼贴、取景角标与格式行。
  示例素材只随主题替换示例，不影响用户图片；矮屏可滚动兜底，320dp 宽屏等比缩放拼贴并收紧留白。
- **工作台**：全宽深色底部工作台（30dp 顶圆角），顶部拖动指示条 + 三段模式轨道
  （剪裁 / 缩放 / 旋转，选中为骨白实块）+ 148dp 最小内容区（缩放滑杆触控带 48dp）+ 固定底部槽位。
  两套主题共用同一组深色 `sheet_*` token；纸主题只替换画布与画布文字。
- **剪裁模式**：
  - 7 个纯文字比例格（40dp 高、12sp，只显示「自由 / 原图 / 1:1 …」文字，无图标），套与模式分段同款轨道底（`bg_tool_rail` + 3dp 内边距）成一组；
    ≥360dp 宽一屏一行，320–359dp 自动 4 + 3 两行、第二行 3 格按整行均分拉满宽且每格 ≥44dp，不横向滚动。
  - **四角直角（硬性规则）**：主照片容器 `photoFrame`、照片、裁剪选区和四角 L 形把手全部为
    0dp 圆角的直角形态；`photoFrame` 关闭轮廓裁切（`clipToOutline=false`），照片四角完整可见。
    L 形把手用单条 `Path` + 方头 + `Join.MITER` 绘制，避免圆头/圆角削掉照片角部。
    **缩放 / 旋转模式同样保持直角**：真实照片预览必须与输出像素矩形一致，不做装饰性圆角裁切；
    空态示例拼贴图是装饰素材，可由 `RoundedImageView` 单独圆角，不影响用户照片。模式切换仍重新映射坐标。
  - 遮罩 / 边框 / 三分线 / 四角把手的颜色与尺寸见 `CropOverlayView`；覆盖层独立于 `photoFrame`、不裁切。
  - 选中结果四角显示更新后的「输出 W × H」与「原图 W × H · 格式」；全图时「应用剪裁」禁用；「全图」复位。
- **缩放模式**：54sp 大百分比数字 + 独立 `%` 单位、右侧目标尺寸与原始尺寸、独立 SeekBar 与 25/50/75 快捷档位。
  P0 不展示真实缩放 ghost 预览（实时预览与虚线参照框属于 P1，见下）；100% 时「应用缩放」禁用。
- **旋转模式**：两张 92dp 动作卡（向左 / 向右，点按立即执行）；摘要条实时显示当前方向、当前尺寸。
  不设 Apply，不重复旋转位图。
- **反馈**：画布下缘 / 工作台上方的深色胶囊；成功用青柠对勾圆点，错误用警示圆点 + 文案；
  普通 4.2 秒、错误 6 秒自动消失；保存文案用实际 `(bytes+1023)/1024` KB 数，完整路径写入无障碍描述。
  P0 不展示「查看」按钮，留给 P1 的 `SaveResult.uri`。
- **系统栏**：继续 edge-to-edge；根布局只吃状态栏 / 刘海 padding，工作台底部 padding 吃导航栏 inset。
  状态栏图标随主题（暖纸深色 / 夜拍浅色），导航栏图标始终浅色（因为底部永远是深色工作台）。
- **响应式**：竖屏底部工作台；手机横屏（高 <600dp 且宽 ≥480dp）右侧 330dp 深色侧栏；
  宽屏底部工作台限制总宽 744dp 并居中；旋转不重建 Activity，保留当前图片与编辑状态。

### 与后续阶段边界

- **P1（本次未做）**：真实缩放预览 + 100% 虚线参照、保存成功「查看」回跳、更换图片载入中状态等。
  当前 `README` 与代码不会把未实现按钮伪装成可用。
- **主题重建限制**：Manifest `configChanges` 不含 `uiMode`，系统切换 DayNight 会重建 Activity，
  当前编辑结果不保证恢复；按方案明确记录为现状限制，不做半成品恢复。
- **不纳入 P0（P2）**：撤销 / 重做、保存后分享、横屏 / 平板专属双栏、应用内主题开关。

## 深浅色适配

- 主题基于 `Theme.AppCompat.DayNight.NoActionBar`，跟随系统深色模式自动切换。
- 语义 token：
  - 日光（暖纸）：`canvas_bg #F3F0E8`、`text_primary #121611`、`text_secondary #656C62`、
    `text_faint #636B60`、`empty_accent #4F660B`、`brand_tile #141914 / #D7FF52`。
  - 夜拍（深墨）：`canvas_bg #080B0C`、`text_primary #F1F2EA`、`text_secondary #9AA49E`、
    `text_faint #7C8882`、`empty_accent #D7FF52`、`brand_tile #D7FF52 / #111500`。
  - 工作台（两主题一致）：`sheet_top #171C1D` → `sheet_bottom #0B0E0F`、`sheet_ink #F1F2EA`、
    `sheet_selected_bg #F1F2EA` / `sheet_selected_ink #0C1011`、`signal #D7FF52` / `on_signal #111500`。
- 正文、次级 / 提示文字、工作台标注、选中态、CTA 的对比度由 `ThemeColorsTest` 回归校验（正文 ≥7:1，其余 ≥4.5:1，选中态 ≥7:1）。
- 剪裁覆盖层画在用户照片上，使用固定半透明色（`crop_dim` / `crop_border` / `crop_grid` / `crop_handle`），不随主题变化。
- 字体：数字 / 拉丁用 Geist（500 / 600 / 700）与 Geist Mono 500 静态实例；
  中文使用系统 CJK 字体回退，不打包整套 Noto CJK。第三方许可见 [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) 与 APK assets 内许可。

## 压缩策略（恒定压缩率）

保存时**保持原格式**（按文件头魔数嗅探：JPEG / PNG / WebP / HEIF），并保证**体积与像素同比例收敛**：

- **目标字节数 = 源图每像素字节数 × 输出像素数**。即信息密度（压缩率）恒定：
  缩小 50% → 体积约为原图 1/4，绝不因重新编码而变大。
- **JPEG / 有损 WebP**：在该目标体积内二分搜索最大编码质量（下限 40，上限 97），
  优先保证不超出目标，其次尽量高画质。
- **PNG / 无损 WebP**：保持无损直接编码（无损没有质量旋钮，体积由内容决定；
  由于像素变为 1/4，通常同样显著缩小）。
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
|---|---|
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
- `ThemeColorsTest`：暖纸 / 夜拍 token 对比度、两主题工作台 token 一致、资源解析与主题系统栏图标明暗。
- `ResponsiveLayoutTest`：竖屏底部工作台、横屏 330dp 侧栏、宽屏 744dp 限宽；320dp 下 7 比例换 4+3 两行且第二行拉满宽；
  所有模式 `photoFrame` 均为 0dp 直角且关闭裁切，`ivImage` 不持有裁切，
  以及居中 `photoFrame` 经窗口坐标换算后覆盖层与真实绘制矩形重合。
- `ThemeScreenshotTest`：Robolectric 原生图形渲染并输出到 `app/build/reports/screenshots/`：
  `light-empty`、`dark-empty`、`light-crop`、`dark-crop`、`light-resize`、`dark-resize`、
  `light-rotate`、`dark-rotate`、`light-narrow320`、`light-narrow320-empty`、`light-landscape`、`dark-saved`。
  旧示意图里的剪裁圆角不作为验收基准；新生成的 crop 截图用于人工确认四角直角完整、无圆角削边。
- `MainActivityBusyStateTest`：200ms 延迟置灰 / 转圈、忙碌期间防重入、
  空态与载入态切换、文件名回退与换图无障碍文案、全图 / 100% 禁用 CTA、4.2s / 6s 反馈自动消失、
  保存 KB 文案与路径描述。
- `MainActivityEditorFlowTest`：真实点击「应用缩放 / 应用旋转 / 应用剪裁」的协程完成烟测，
  校验当前尺寸、旋转摘要、成功胶囊与顶栏元数据同步更新。

## Release 构建

```sh
./gradlew assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`（**默认 debug 证书签名**，可直接安装；个人分发用）。

校验签名：

```sh
~/Library/Android/sdk/build-tools/36.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

### 签名说明

- 默认（本目录无 `keystore.properties`）：release 使用本机 debug 证书（`~/.android/debug.keystore`，构建过 debug 后自动存在）签名，
  产物可直接安装，也能覆盖安装同台机器打的 debug 版，不再产出未签名包。debug 证书由各机器自行生成，换机器后签名不同，覆盖安装前需先卸载旧版。
- 正式签名（可选）：把正式密钥 `imagetool-release.jks`（alias `imagetool`，RSA 2048，有效期 10000 天）与密码文件 `keystore.properties`
  放回本目录（Gradle 根目录），存在 `keystore.properties` 时构建自动改用正式 release 签名（`storeFile` 同样相对本目录解析，配置见 `app/build.gradle.kts`）。
  两者均已 gitignore，**务必备份**——丢失后无法以同一正式签名发布更新。
- 重建正式密钥（仅正式签名需要）：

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

1. 空态点底部「选择一张图片」→ 从相册 / 文件中选择一张图；载入失败保留旧态并显示错误胶囊。
2. 顶栏文件身份区整块可点 → 换图；点右侧「保存」按原格式与恒定压缩率写入相册。
3. 底部工作台切换 **剪裁 / 缩放 / 旋转**：
   - 剪裁：在图上拖动选框 / 选区内移动；7 个比例一屏排开（320–359dp 为 4+3 两行）；
     剪裁时照片与选框保持直角；「全图」复位；选好比例后「应用剪裁」；
   - 缩放：拖滑杆或点 25% / 50% / 75% 快捷档位，实时显示目标像素尺寸；「应用缩放」在 100% 时禁用；
   - 旋转：点「向左旋转」/「向右旋转」立即应用，可连续旋转；底部摘要实时显示方向与尺寸。
4. 可继续对结果再次剪裁 / 缩放 / 旋转，满意后保存。成功胶囊显示实际 KB 数并自动退场。

## 工程结构

```
app/src/main/kotlin/com/gcnyin/imagetool/
├── MainActivity.kt             # 界面与编辑流程编排：换图、文件名、insets、坐标映射、反馈
├── PhotoFrameLayout.kt         # 主照片容器（始终直角，不对用户照片做圆角裁切）
├── CropOverlayView.kt          # 剪裁选框覆盖层（单 Path 方头直角 L、48dp 热区、归一化坐标）
├── RatioRailLayout.kt          # 7 比例格轨道：一屏一行 / 320dp 4+3 两行第二行拉满宽（外层套 bg_tool_rail）
├── IconTabRadioButton.kt       # 模式 tab：图标 + 文字整体居中
├── RoundedImageView.kt         # 空态示例图圆角（不参与用户照片裁切）
├── RulerTicksView.kt           # 画布两侧装饰刻度
├── ViewfinderCornersView.kt    # 空态四角取景框
├── TiledTextureDrawable.kt     # 空态纸纹 / 颗粒平铺（Shader）
├── ImageLoader.kt              # Uri 解码 + EXIF 摆正 + 大图降采样（工作区上限 4096px）
├── ImageFormat.kt              # 文件头魔数识别格式（JPEG/PNG/WebP/HEIF），保存保持原格式
├── ImageOps.kt                 # 逐级下采样缩放 / 90° 旋转 / 精确比例剪裁
├── ImageEncoder.kt             # 恒定压缩率编码（二分搜质量）+ 无损直通
├── ImageSaver.kt               # MediaStore 保存到相册
├── CropAspectRatio.kt          # 纯 Kotlin 比例枚举 / 居中整数选区 / 比例吸附数学
└── ImageMath.kt                # 纯尺寸/质量计算（被单元测试覆盖）
app/src/main/res/
├── layout/activity_main.xml    # 空态、顶栏、画布、工作台三模式、底部反馈
├── values/ + values-night/     # 语义色 token、主题、样式、文案、dimens
├── drawable/ + color/ + font/  # 背景 selector、矢量图标、Geist 静态字体
└── drawable-nodpi/ + drawable-night-nodpi/ # 示例照片（纸 / 夜）与纹理
app/src/main/assets/licenses/   # OFL / ISC 许可全文
app/src/test/kotlin/com/gcnyin/imagetool/
├── ImageMathTest.kt             # 尺寸换算 / 质量搜索纯逻辑测试
├── CropAspectRatioTest.kt       # 比例约分 / 居中选区 / 精确吸附 / 手势边界
├── ImageOpsTest.kt              # Robolectric 验证旋转像素方向与比例剪裁
├── ImageEncoderPipelineTest.kt  # Robolectric 端到端体积验证（读 test_img/）
├── ThemeColorsTest.kt           # 语义色、对比度与资源解析
├── ThemeScreenshotTest.kt       # 12 张截图回归到 build/reports/screenshots
├── ResponsiveLayoutTest.kt      # 响应式、窄屏、四角直角与覆盖层映射
├── MainActivityBusyStateTest.kt # 忙碌态、CTA 禁用、反馈与文件身份
└── MainActivityEditorFlowTest.kt # 缩放 / 旋转 / 剪裁主流程烟测
test_img/                        # 端到端测试样例（PNG / JPEG / WebP）
THIRD_PARTY_NOTICES.md           # 字体 / 图标 / 示例照片来源与许可说明
```

## 网络 / 镜像配置

- 依赖仓库：阿里云镜像优先（`google` / `gradle-plugin` / `public`），配置在 `settings.gradle.kts`，
  `google()`、`mavenCentral()` 作为回退。
- Gradle 代理（`127.0.0.1:7890`）配置在用户级 `~/.gradle/gradle.properties`（`systemProp.http(s).proxyHost/Port`），
  同时该文件指定 `org.gradle.java.home` 为本机 JDK 17。
- `local.properties` 指向 SDK：`/Users/smith/Library/Android/sdk`（不入库）。
