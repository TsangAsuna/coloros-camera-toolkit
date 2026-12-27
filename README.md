# ColorOS 相机工具箱 (ColorOS Camera Toolkit)

一个 LSPosed 模块，面向 ColorOS 16 相机（`com.oplus.camera`，测试版本 6.020.951 / OnePlus Ace 5）。

## 功能

1. **启动相机时关闭自动 HDR**（可开关，默认开）
   - 相机每次启动会把 HDR 模式重置为 `auto`（`CameraSettingsConfig.parseDefaultMenuSettingConfigMap()` 里 `pref_camera_hdr_mode_key_default_back_camera = "auto"`）。
   - 模块 hook `CameraSettingsConfig.getOptionKeyDefaultValue("pref_camera_hdr_mode_key", isFront)` 返回 `off`，让相机默认用关闭 HDR。
2. **拍照图片质量**（滑块 30-100，默认 90；JPEG 与 HEIF 高效图片存储都生效）
   - 相机所有 JPEG 质量设置点都走 `CameraConfig.j(default, "com.oplus.jpeg.quality.value")`。
   - 模块 hook `CameraConfig.j(int, String)` 返回用户选择的质量，降低照片体积。

## 安装

1. 从 Actions 构建产物（或 Release）下载 `ColorOSCameraToolkit.apk`，安装到手机。
2. 在 LSPosed 管理器中启用「ColorOS 相机工具箱」，作用域勾选「相机」（`com.oplus.camera`）。
3. 重启手机（首次启用模块需要）。
4. 打开「ColorOS 相机工具箱」App，按需开关自动 HDR 关闭 / 调整 JPEG 质量；修改后下次启动相机生效。

## 兼容性

- 仅适配 ColorOS 16 相机 6.020.951；类名/方法找不到时 hook 会静默失败并在日志里记录（`[CameraToolkit]`），不影响相机正常使用。

## 构建

GitHub Actions：push 或手动触发 `Build APK` workflow，产物在 Artifacts。

本地构建（无 Gradle）：

```bash
# 需要 JDK 17+ 与 Android SDK（ANDROID_HOME 指向 SDK 根目录，含 build-tools 与 platforms）
bash scripts/build.sh
```

## 目录

- `src/` 模块代码（`XposedEntry` 为 LSPosed 入口，`MainActivity` 为设置页）
- `stubs/` Xposed API 编译桩（仅编译期使用，不打包）
- `assets/xposed_init` 模块入口声明
- `signing/` 固定签名 keystore（用于覆盖升级）
- `scripts/build.sh` aapt2 + javac + d8 + apksigner 构建脚本
