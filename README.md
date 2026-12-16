# 手环切图（Band10Cutter）

面向 **Android 10+**（`minSdk 29`）的轻量原生切图工具，专为**小米手环 10** 相册快应用优化。

## 为什么做这个工具（背景与痛点）

很多玩家会用**表盘自定义工具**在手环上安装**环间图库 / 腕间相册同步器**来查看笔记、资料或长截图，但直接把手机原图（如 `1200×2670` 的长截图或 PDF 导出图）同步到手环后，打开往往直接卡死甚至触发手环重启。

核心原因在于手环快应用运行环境受限于约 **1.5 MB 级运行内存**：高分辨率大图在手环端解码后会瞬间撑爆运存。**Band10Cutter** 作为前置切图工具，在手机端预先完成裁剪、安全分辨率缩放与体积压缩，保证同步到手环后秒开、流畅、不爆内存。

## 界面预览

| 固定横框手势裁剪 | 待存队列与体积控制 | 输出设置与相册一键存入 |
| :---: | :---: | :---: |
| <img src="assets/screenshot-cropper.jpg" width="240" alt="固定横框手势裁剪" /> | <img src="assets/screenshot-preview.jpg" width="240" alt="待存队列与体积控制" /> | <img src="assets/screenshot-settings.jpg" width="240" alt="输出设置与相册一键存入" /> |

> 注：预览图中的示例文档文字已作模糊脱敏处理。

## 核心功能

- **两档安全规格**：
  - `高清看字 (424×1040 级)`：单张控制在 `≤ 110 KB`，兼顾小字清晰度与手环流畅度
  - `极速最稳 (212×520 级)`：贴合手环 10 原生屏幕分辨率，单张控制在 `≤ 45 KB`
- **固定 `520:212` 横框手势裁剪**：
  - 单指拖动、双指自由缩放、双击重置宽度
  - 左侧绿条标示已切范围，「切这一张」后自动下移一屏（带重叠防漏字），支持按当前缩放一键「自动切全图」
- **手环横竖双显示模式（均由横框裁剪）**：
  - `手环横屏看`：顺时针旋转 90° 输出 `424×1040` / `212×520`，侧拿手环铺满长边
  - `手环竖屏看`：不旋转直接输出 `1040×424` / `520×212`，正拿手环左右滑看
- **复习辅助开关**：文字对比度增强、黑底白字 OLED 反色；切完后修改设置支持无损重渲染
- **零多余权限极简存取**：基于 Android `MediaStore` 一键存入 `Pictures/手环切图` 并按页序递增时间戳，支持一键清空旧切图；支持从相册或微信直接「分享 → 手环切图」

## 使用步骤

1. **前置准备**：通过米坛社区的「表盘自定义工具」在小米手环 10 上安装「环间图库」及配套相册同步器 —— 详见 **[完整配置与防爆内存全流程教程](docs/setup-guide.md)**。
2. **安装本 App**：前往本仓库 [Releases](https://github.com/Newton857/Band10Cutter/releases) 下载最新 APK 并安装到手机（Android 10+）。
3. **切图并同步**：
   - 打开「手环切图」（或从其他 App 分享图片到本 App），双指缩放对齐文字后逐张裁剪或「自动切全图」。
   - 点击「一键存入『手环切图』相册」。
   - 打开手机上的环间相册同步工具，从「手环切图」相册按顺序勾选导入手环即可。

## 从源码构建

### 标准构建（Android Studio / 命令行，需 JDK 17 + Android SDK 35）

- **Linux / macOS**：

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

- **Windows**：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

### 本机便携工具链构建（可选）

如果本机未安装 Android Studio，可按 `.android-toolchain/` 约定配置便携 JDK 17 / Android SDK 35 / Gradle 8.9 后运行：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build-apk.ps1
```

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
