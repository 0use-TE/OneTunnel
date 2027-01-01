<img src="client/app/src/main/res/drawable-nodpi/onetunnel_logo.png" width="80" alt="OneTunnel Logo">

# OneTunnel

一个安卓 App，统一连接 Clash、WireGuard 和 Tailscale。

[官网](https://0use.net/OneTunnel/) · [开发文档](docs/DEVELOPMENT.md)

Android 8+ · ARM64 · [下载正式版](https://github.com/0use-TE/OneTunnel/releases/latest)

## 功能

- Clash 订阅、代理组与节点测速
- WireGuard 配置与扫码导入
- Tailscale 浏览器登录与设备互联
- 自定义分流、长按拖拽排序
- TCP/UDP 端口转发、局域网代理
- 网络活动、出口与规则查询、单条断开和最近 200 条已结束连接
- GitHub Releases 更新检查、下载与签名校验
- 明暗主题、桌面组件与快捷开关

## 界面

| 连接 | 代理组 |
| :---: | :---: |
| <img src="website/assets/screenshots/connections-light.webp" width="320" alt="OneTunnel 连接界面"> | <img src="website/assets/screenshots/proxies-dark.webp" width="320" alt="OneTunnel 代理组界面"> |

## 使用

添加连接，设置分流，开启总开关。修改自动保存。

打开「活动」，按域名、IP 或节点搜索。点击连接可查看命中规则和实际出口链。仅显示经过 OneTunnel 内核的连接，绕过 VPN 的流量不会出现。最近记录仅保存在内存里，停止或重载后清空。

「设置 → 应用更新」默认每 24 小时在打开应用时检查正式版。可以手动检查、关闭自动检查或接收 Alpha。安装由 Android 弹窗确认。

基于 [Mihomo](https://github.com/MetaCubeX/mihomo) · [GPL-3.0](LICENSE)
