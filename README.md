# ToyBridge — SVAKOM Elva 安卓 BLE 桥

> **⚠️ 仅限 18+ 成年人 / ADULTS ONLY**
>
> 本项目涉及成人用品控制，仅限成年人阅读、下载、安装、修改或使用。开始前请先读
> [`DISCLAIMER.md`](DISCLAIMER.md)（边界责任声明与免责声明）和
> [`SAFETY.md`](SAFETY.md)（使用安全）。不同意其中任何一条，请立即停止使用并删除本项目。
>
> 本项目按“现状（AS IS）”提供，不提供任何担保、售后或责任承担；与 SVAKOM 官方无关。
> **绝不要向 AE00/AE01 等 OTA 固件通道写入数据**（可能永久变砖）。

**English (short):** Source-only Android BLE bridge and an optional local MCP wrapper for the
SVAKOM Elva. Adults 18+ only. Provided as-is, without warranty or liability; not affiliated with
SVAKOM. **Only SVAKOM Elva was tested** — do not assume other models, firmware, phones or Android
versions will work. Never write to the AE00/AE01 OTA channels. Read `DISCLAIMER.md` and `SAFETY.md`
before use. No installers/APKs are included in this repository.

---

## 这是什么

ToyBridge 是一个 Android 原生小 App（桌面名「艾娃桥」），把 **SVAKOM Elva（艾娃）** 的蓝牙控制
放在手机本机，并额外提供一个可选的 Python stdio MCP 包装器，方便接入支持 MCP 的 AI 客户端。

它是为了让「AI 控制艾娃」不依赖 Intiface、不依赖电脑/网页中继、不需要保持浏览器常亮而写的。

**本仓库只放源代码，不放 APK/安装包。**

- 版本：**0.4**（versionCode 4）
- 仅 Android（原生 Java，无第三方依赖）；本机 HTTP 只监听 `127.0.0.1:8896`
- 功能：
  - BLE：FFE0 服务 / FFE1 特征（**只写 FFE1**，绝不写 AE00/AE01）
  - 手动强度 0–100%（`55 04` 帧）
  - 5 种振动模式 + 5 个档位（`55 03` 帧）
  - **智能模式**（第 6 种，`mode=6`）
  - 前台服务；锁屏/后台保持（具体是否稳定取决于手机厂商的省电策略）
  - App 内最高上限（0–100，默认 100，**只能在 App 界面改**，外部接口改不了）
  - 安全兜底：单次连续最长 10 分钟；30 秒没有新的 `/set` 或 `/mode` 指令自动停；蓝牙断开自动停；
    随时停止；档位按 30/45/65/80/100% 受上限裁剪
  - 本机 HTTP + `toyctl.py` 小工具 + `elva_mcp.py`（MCP stdio，可选）

## 只实测了一个型号

**只实测过 SVAKOM Elva（艾娃）这一个型号，以及一台 Android 14 手机上的有限场景。**
其他型号、其他固件版本、其他 Android 版本/厂商、iOS、电脑蓝牙等均**未验证**，不要直接套用；
不同型号的 BLE 协议、模式数量、档位和特征可能完全不同。

已验证过的内容：

- 连接、手动强度、模式 1–5、档位 1–5、智能模式 `mode=6`（档位 1 实测有反应且节奏会变化）
- 停止帧、App 的 30 秒无新指令自动停、锁屏保持

未验证的内容：

- 连续满 10 分钟的自动停止（代码已实现，但未做满时长实测）
- 蓝牙断开自动停（代码已实现，但未单独实测）
- App 上限调低后对档位的裁剪（代码已实现，但未单独实测）
- 智能模式在档位 2–5 的逐一表现
- 其他 Android 版本/厂商、其他 Elva 批次或固件、其他 SVAKOM 型号
- 任何“医疗器械级”或“绝对安全”的效果（本项目不提供此类保证）

## 适用范围与边界（摘要）

- **18+ 成年人**，且在所处司法辖区合法；仅在双方**知情、自愿、可随时撤回同意**的前提下使用。
- **不是**医疗器械、避孕工具、性教育、医疗/心理建议；有健康问题、孕期、植入式医疗器械、
  皮肤/神经疾病或过敏史等请先咨询专业人士。
- **不是 SVAKOM 官方产品**，未获 SVAKOM、DeepSeek、M5Stack 等任何一方认可或授权。
- 仅用于**本机私有**控制；本项目不提供云服务、远程控制、账号系统或公网暴露功能。
- 不要用它绕过设备安全限制、平台规则、年龄限制或未经他人同意的远程控制。
- 完整边界、免责、责任限制和合规要求见 [`DISCLAIMER.md`](DISCLAIMER.md)；
  使用安全、设备/皮肤/数据安全见 [`SAFETY.md`](SAFETY.md)。

## 目录结构

```text
.
├── android/                    Android App 源码（纯 Java，无第三方依赖）
│   ├── app/src/main/...        清单、布局、MainActivity、ToyService
│   ├── build.gradle            AGP 8.1.4 / compileSdk 34 / minSdk 26
│   └── README.md               构建与目录说明
├── elva_mcp.py                 本地 stdio MCP 服务（可选）
├── toyctl.py                   本机 HTTP 命令行小工具（可选）
├── docs/PROTOCOL.md            SVAKOM Elva BLE 协议笔记
├── DISCLAIMER.md               边界责任声明与免责声明（必读）
├── SAFETY.md                   使用安全（必读）
├── ACKNOWLEDGEMENTS.md         参考资料与致谢
├── CHANGELOG.md
├── LICENSE                     MIT
└── .gitignore
```

## 环境要求

- 一台 **SVAKOM Elva（艾娃）**；蓝牙打开
- 一台 **Android 8.0+（API 26+）** 手机（已实测环境为 Android 14；其它版本未验证）
- 构建需要 JDK 17、Android SDK Platform 34、兼容 AGP 8.1.4 的 Gradle（8.0+）
- MCP 脚本需要 Python 3（本项目只用标准库）；若接 AI，还需要支持 MCP（stdio）的客户端
- **本仓库不包含任何安装包、签名密钥或官方 App 资源**

## 构建（电脑端）

详见 [`android/README.md`](android/README.md)。简要：

1. 用 Android Studio 打开 `android/`，同步后构建 APK；或用已配置好的 Gradle 执行
   `gradle assembleDebug` / `gradle assembleRelease`。
2. **用你自己的签名密钥**签名（仓库里没有任何 keystore）。
3. 把构建出来的 APK 安装到你自己的手机。仓库不发布 APK，也不会提供预编译包。

> 本项目最早只在一台手机上写过，构建配置按 JDK 17 / AGP 8.1.4 / compileSdk 34 调整过。
> 不同 Android Studio/Gradle 版本组合可能需要你自行调整，仓库不承诺兼容性。

## 安装与使用

1. 关闭 SVAKOM 官方 App、其他会占用蓝牙的 App/服务（如浏览器 Web Bluetooth 页面）。
2. 打开艾娃电源；Android 打开蓝牙。
3. 安装你自己签名的 APK，打开 ToyBridge，允许「附近的设备」和「通知」权限。
4. 点「扫描设备」，在列表里选择 Elva（名称可能是 Elva、SVAKOM 或无名设备，可按信号强度判断）。
5. 状态变成「已连接 Elva」后：
   - 「最高上限」：0–100，默认 100，只在 App 界面可改；建议先调低试一下。
   - 「模式」：0=手动强度，1–5=5 种花样，6=智能模式；「模式档位」1–5。
   - 「手动强度」：0–100%（受上限约束）。
   - 「停止」：立即停止。
6. 安全行为（实际由 App 强制执行）：
   - 最后一次 `/set` 或 `/mode` 后 **30 秒** 没有新指令 → 自动停。
   - 单次连续运行最长 **10 分钟**。
   - 蓝牙断开 → 自动停。
   - App 的 BLE 层每 **1.4 秒** 重发当前帧续命；这不是新的逻辑指令，不会重置 30 秒空闲计时。
   - 要持续使用，客户端/人必须在 30 秒内再次发送指令（或接受它会自动停）。
7. 部分厂商会杀后台（即使有前台服务）。如果锁屏后断开，请在自己的手机设置里关闭 ToyBridge
   的省电限制并允许后台运行。本项目不保证所有机型都能锁屏保持。

## 本机 HTTP 接口

只监听 `127.0.0.1:8896`，所有请求都要带 `token`（源码里默认是 `dsh-toy-2026`，可在两边源码里改）。
**不要把这个接口暴露到局域网/公网；默认 token 是公开的，不构成安全边界。**

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/status?token=...` | 连接/当前模式/档位/手动强度/上限/剩余时间 |
| GET | `/set?level=0-100&token=...` | 手动强度 0–100；0=停止；受 App 上限裁剪 |
| GET | `/mode?mode=1-6&level=1-5&token=...` | 模式 1–5=花样，6=智能模式；档位 1–5 |
| GET | `/stop?token=...` | 立即停止并清除模式/强度 |

`/status` 返回字段：`connected`、`level`、`mode`、`patternLevel`、`max`、`maxPatternLevel`、
`sessionLeftSec`、`idleLeftSec`。

示例（`toyctl.py` 可省略手写 URL）：

```bash
python3 toyctl.py status
python3 toyctl.py set 20
python3 toyctl.py mode 6 1
python3 toyctl.py stop
```

注意：手动强度 0–100 是对本地脚本的简化；App 内部通过 `55 04` 帧把 0–100% 映射到 0–255 的
原始强度值。档位 1–5 受到 App 上限（30/45/65/80/100% 五档）的约束；上限改动只能发生在 App 界面。
**这些限制只是软件辅助，不是安全保证**——详见 `SAFETY.md`。

## 接入 MCP（可选）

`elva_mcp.py` 是一个只依赖 Python 标准库的 stdio MCP 服务，把上面的本机 HTTP 接口包成 4 个工具：

- `toy_status`：查看是否连上、当前模式/档位/强度、上限、剩余时间
- `toy_set {level: 0-100}`：手动强度（0=停）
- `toy_mode {mode: 1-6, level: 1-5}`：模式 + 档位（mode 6=智能模式）
- `toy_stop`：立即停止

它会先确认 App 已连接 Elva 再发指令，避免“看似成功但没连上”；发送后会再次查询状态并返回实际值
（包括被 App 上限裁剪后的结果）。工具说明里也写了：**只在用户明确要求时才调用，不得 AI 主动发起；
用户说停/不要/等一下立刻调 `toy_stop`**。

环境变量（可选）：

- `ELVA_BRIDGE_URL`：默认 `http://127.0.0.1:8896`
- `ELVA_BRIDGE_TOKEN`：默认 `dsh-toy-2026`（必须和 App 里的常量一致）

常见 MCP 客户端配置（示例；路径改成你自己的）：

```json
{
  "mcpServers": {
    "elva_toy": {
      "command": "python3",
      "args": ["/absolute/path/to/elva_mcp.py"],
      "env": {
        "ELVA_BRIDGE_URL": "http://127.0.0.1:8896",
        "ELVA_BRIDGE_TOKEN": "dsh-toy-2026"
      }
    }
  }
}
```

> MCP 脚本必须运行在**手机本机**（或至少能访问 `127.0.0.1:8896` 的环境）。在电脑上跑 AI 而手机
> 跑 App 的用法，需要你自己修改网络暴露方案；原版 App 只监听回环地址，不提供远程控制。

若使用 DeepSeek Harness（DSH）的 MCP manager，可在 profile 的 `cordis.patch.yml` 中插入类似：

```yaml
- insert:
    - id: mcp-elva-toy
      name: "@deepseek-ai/dsh-mcp-manager/server"
      config:
        serverName: elva_toy
        toolLoading: on-demand
        transport: stdio
        command: /absolute/path/to/python3
        args:
          - /absolute/path/to/elva_mcp.py
        cwd: /absolute/path/to
```

改完按所用客户端的规则重载配置/重启会话。**给 AI 的提示词里应明确写出**：只有用户明确开口才可用、
不得主动发起、用户说停立刻停止、不要提高档位、不要尝试绕过上限。

本项目与 DeepSeek / DSH、SVAKOM、M5Stack 等均无隶属或授权关系。

## 参考资料与致谢

本项目参考了公开的协议资料和教程思路（**没有复制它们的代码或官方 App 资源**），详见
[`ACKNOWLEDGEMENTS.md`](ACKNOWLEDGEMENTS.md)：

- [AZHi-xinxin/toy-mcp-guide](https://github.com/AZHi-xinxin/toy-mcp-guide)
- [vickyldr/svakom-ble-ai](https://github.com/vickyldr/svakom-ble-ai)
- [buttplugio/buttplug#325](https://github.com/buttplugio/buttplug/issues/325)
- [daningzi50-hub/svakom-sl278h-ble](https://github.com/daningzi50-hub/svakom-sl278h-ble)

协议笔记见 [`docs/PROTOCOL.md`](docs/PROTOCOL.md)。

## 许可

代码以 **MIT License** 发布，详见 [`LICENSE`](LICENSE)。使用、复制、修改、再分发均适用该许可；
但**再分发/再发布时请保留 18+、安全与免责声明，并自行承担你的分发和使用责任**（见 `DISCLAIMER.md`）。

## 安全与免责（再次强调）

- **18+ 成年人**；未成年人请勿使用。
- 只在**知情、自愿、可随时撤回同意**的前提下使用；绝不可用于未成年人、无同意能力者、
  睡眠/无意识者，或任何非自愿、偷拍、胁迫、骚扰用途。
- **只写 FFE1**；**永远不要写 AE00/AE01（OTA）**。
- 从低强度开始；出现疼痛、麻木、灼热、头晕等立即停止并必要时就医。
- 本项目**按现状提供，不附带任何担保**；作者**不承担任何直接或间接责任**。
- 使用前请阅读全文：[`DISCLAIMER.md`](DISCLAIMER.md)、[`SAFETY.md`](SAFETY.md)。
