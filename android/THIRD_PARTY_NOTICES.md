# 第三方素材与许可

## Geist / Geist Mono

- 文件：`app/src/main/res/font/geist_medium.ttf`、`geist_semibold.ttf`、`geist_bold.ttf`、`geist_mono_medium.ttf`
- 来源：Geist / Geist Mono（Vercel / The Geist Project Authors），由设计稿附带的可变字体 WOFF2 用 fontTools 实例化为静态字重（500 / 600 / 700）。
- 许可：SIL Open Font License 1.1；许可全文见 `app/src/main/assets/licenses/OFL-1.1.txt`。
- 中文不打包整套 Noto CJK，使用系统字体回退，避免 APK 增大十数 MB。

## Lucide 图标

- 文件：`app/src/main/res/drawable/ic_*.xml` 中的线性图标（scan、check、download、crop、scaling、rotate、refresh、move、chevron、plus、arrow、alert 等）。
- 来源：Lucide（https://lucide.dev），按 Android VectorDrawable 重新导出。
- 许可：ISC License；许可全文见 `app/src/main/assets/licenses/ISC-Lucide.txt`。

## 示例照片与纹理

- 文件：`app/src/main/res/drawable-nodpi/empty_*`、`app/src/main/res/drawable-night-nodpi/empty_*`。
- 来源：`outputs/image-resize-android-ux/assets/photos` 与 `assets/textures`（设计说明标注示例照片来自 Lorem Picsum）。已按设计目标转为 WebP / 平铺纹理，仅用于空态演示。
- **示例照片仅作界面占位，版权与商用授权未确认；正式发布前请替换为品牌自有或已获授权的素材。** Geist 与 Lucide 的许可文件随 APK 的 assets 一并分发。
