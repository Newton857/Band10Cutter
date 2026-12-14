# 手环切图（Band10Cutter）v0.1.0 Demo

专为**小米 15 + 小米手环 10 NFC 版**设计的轻量级原生 Android 切图工具。解决手机 PDF/笔记截图直接传入手环相册快应用时因分辨率过高（如 `1200×2670`）撑爆手环运存导致卡死、打不开的问题。

## 功能特性（v0.1.0 Demo）
- **安全像素规格**：
  - `高清看字 (424×1040)`：单张控制在 ~110 KB 内，兼顾清晰度与手环流畅度
  - `极速最稳 (212×520)`：手环 10 原生屏幕分辨率，单张 ≤ 45 KB
- **横屏 90° 自动切片（默认）**：将截图宽度铺满手环长边，按页高切片并保留 10% 上下重叠防切腰字
- **复习辅助开关**：自动裁掉状态栏和白边、文字对比度增强、黑底白字 OLED 反色
- **极简相册存取**：一键保存到 `Pictures/手环切图` 并按页序递增时间戳，支持一键清空旧切图；支持从相册/微信直接「分享 → 手环切图」

## 本地绿色编译（不污染系统环境）
本项目的编译工具链全部位于 `.android-toolchain/`（已被 `.gitignore` 忽略），不写系统环境变量、不装 Android Studio：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build-apk.ps1
```

生成的安装包位于 `dist\Band10Cutter-v0.1.0-demo.apk`。如果以后不再编译 Android，直接删除 `.android-toolchain\` 目录即可释放全部工具空间。

## 安装到小米 15
1. 将 `dist\Band10Cutter-v0.1.0-demo.apk` 发送到小米 15 安装（或 USB 调试连接后运行 `.\.android-toolchain\sdk\platform-tools\adb.exe install -r .\dist\Band10Cutter-v0.1.0-demo.apk`）。
2. 打开「手环切图」选择截图 → 确认预览清晰度 → 点击「一键存入『手环切图』相册」。
3. 打开你手环上正在用的相册导入工具，从「手环切图」相册勾选导入即可。
