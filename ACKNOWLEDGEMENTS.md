# 参考资料与致谢

本项目参考了以下公开的教程、协议观察和社区讨论（**仅参考思路与公开协议事实，未复制其代码或
官方 App 资源**；本项目代码为独立实现）：

- [AZHi-xinxin/toy-mcp-guide](https://github.com/AZHi-xinxin/toy-mcp-guide)
  — ToyMCP / ToyADB 双方案教程；借鉴了用手机浏览器 Web Bluetooth 直连标准 Svakom 协议的思路。
- [vickyldr/svakom-ble-ai](https://github.com/vickyldr/svakom-ble-ai)
  — Svakom BLE 协议逆向记录：FFE0/FFE1 控制通道、帧格式、约 1.5 秒续命、AE00/AE01 的 OTA 警告。
- [buttplugio/buttplug issue #325](https://github.com/buttplugio/buttplug/issues/325)
  — 社区对 Svakom 蓝牙帧字段（kind / preset / intensity）的讨论。
- [daningzi50-hub/svakom-sl278h-ble](https://github.com/daningzi50-hub/svakom-sl278h-ble)
  — 其他 Svakom 型号的协议笔记，用于对照确认模式帧的写法与续命行为。

另外感谢所有公开分享 BLE 逆向记录、测试结果和安全提醒的人。

本项目只对 **SVAKOM Elva** 做过实测；上述资料中涉及的其他型号不在本项目的支持范围内。
第三方项目名称、商标和内容归各自作者/权利人所有；本项目与它们没有官方关联，也未获其认可。

如果认为某处引用不当或遗漏了应致谢的来源，欢迎指出。
