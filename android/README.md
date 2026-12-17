# Android App 源码

包名：`com.dsh.toybridge`；桌面名称：艾娃桥。

- 纯 Java（Android framework），无第三方依赖
- minSdk 26 / compileSdk 34 / targetSdk 34
- AGP 8.1.4；JDK 17；Gradle 8.0+
- 只实测过 SVAKOM Elva（Elva 一个型号）和 Android 14 环境
- 仓库**不含 APK、不提供预编译包、不包含任何签名密钥**

## 构建

1. 用 Android Studio 打开本目录，等待 Gradle 同步后执行 Build → Build Bundle(s)/APK(s) →
   Build APK(s)。
2. 或在已配置好的命令行环境中执行：

   ```bash
   gradle assembleDebug
   # 或 gradle assembleRelease
   ```

3. **使用你自己的签名密钥**签名；没有签名材料包含在本仓库中。若你已安装过其他签名的同包名
   App，需要先卸载或使用你自己的签名覆盖安装。
4. 本仓库未附带 Gradle Wrapper；如果本机没有兼容的 Gradle，请在 Android Studio 里生成或
   调整为你的 Android Studio 支持的 AGP/Gradle 组合。

## 代码结构

- `app/src/main/java/com/dsh/toybridge/MainActivity.java`
  — 扫描列表、权限、上限/强度/模式/档位 UI、状态轮询
- `app/src/main/java/com/dsh/toybridge/ToyService.java`
  — BLE FFE0/FFE1、GATT 连接、帧发送、安全计时、通知、本地 HTTP `127.0.0.1:8896`
- `app/src/main/res/layout/activity_main.xml` — 界面布局与底部提示
- `app/src/main/res/values/strings.xml` — App 名称

## 行为摘要

- 模式：0=手动强度，1–5=花样，6=智能模式（`55 03` 帧）
- 手动强度：0–100%（`55 04` 帧，内部映射 0–255）
- 上限：0–100，默认 100；只在 App 界面的「最高上限」滑块可改（SharedPreferences）
- 档位：1–5；受上限 30/45/65/80/100% 裁剪
- BLE 续命：1.4 秒重发当前帧
- 安全：最长 10 分钟；30 秒没有新的 `/set`/`/mode` 自动停；断开自动停；停止按钮随时可用
- 本地 HTTP：只监听 `127.0.0.1:8896`；所有接口需 `token=dsh-toy-2026`（源码常量，可改为你自己的值）

详细接口和 MCP 用法见根目录 `README.md`。

## 权限

- Android 11 及以下：`BLUETOOTH`、`BLUETOOTH_ADMIN`、`ACCESS_FINE_LOCATION`
- Android 12+：`BLUETOOTH_SCAN`（neverForLocation）、`BLUETOOTH_CONNECT`
- `POST_NOTIFICATIONS`（前台服务通知）
- `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_CONNECTED_DEVICE`
- `INTERNET`（本机回环 HTTP 所需）、`WAKE_LOCK`

权限用于本机蓝牙连接、前台服务通知和回环 HTTP；App 没有接入云服务。

## 安全与免责

**18+ 成年人专用。** 使用前请阅读根目录的 `DISCLAIMER.md` 和 `SAFETY.md`。
只写 FFE1；**绝不写 AE00/AE01（OTA）**。本软件按现状提供、无担保、作者不承担任何责任。
