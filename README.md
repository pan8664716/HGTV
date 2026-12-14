<p align="center"><img src="docs/preview/app-logo.png" width="192" alt="HGTV 应用图标"></p>

<p align="center">
  <a href="https://github.com/pan8664716/HGTV/releases/latest"><img src="https://img.shields.io/github/v/release/pan8664716/HGTV?style=for-the-badge&logo=github&label=Release&color=2ea44f" alt="最新 Release"></a>
  <a href="https://github.com/pan8664716/HGTV/releases"><img src="https://img.shields.io/github/downloads/pan8664716/HGTV/total?style=for-the-badge&logo=github&label=Total%20Downloads&color=0969da" alt="Release 总下载次数"></a>
  <a href="https://t.me/hgtvhub"><img src="https://img.shields.io/badge/Telegram-hgtvhub-26A5E4?style=for-the-badge&logo=telegram&logoColor=white" alt="Telegram 交流群"></a>
  <br>
  <br>
  <a href="android/app/build.gradle.kts"><img src="https://img.shields.io/badge/Android-4.4%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 4.4 及以上"></a>
  <a href="android/feature-tv"><img src="https://img.shields.io/badge/Android%20TV-Remote%20Ready-3DDC84?style=for-the-badge&logo=androidtv&logoColor=white" alt="Android TV"></a>
  <a href="android/feature-phone"><img src="https://img.shields.io/badge/Phone%20%2F%20Tablet-Touch%20Ready-4285F4?style=for-the-badge&logo=android&logoColor=white" alt="手机和平板"></a>
 </p>

# HGTV（Android TV / 手机 / 平板，4.4+）

短剧客户端：单 APK、Kotlin + ExoPlayer，电视用遥控器、手机平板用触屏，装好联网即可看；不登录也能浏览播放，登录可同步云端收藏、历史与预约，同一局域网还可互联控制、投屏和迁移完整本机数据。

## 目录

- [功能](#功能)
- [界面](#界面)
- [下载](#下载)
- [交流](#交流)

## 功能

- **多端界面**：单 APK 覆盖 Android TV、手机和平板，遥控器与触屏分别适配，内置 20 套新拟态主题。
- **浏览与搜索**：分区剧架、榜单、分类筛选；历史搜索、热搜榜、手机扫码输入，搜索源可切换。
- **播放**：清晰度、倍速、画面模式与缩放、自动连播、断点续播、弹幕、定时停止、硬解 / 软解切换。
- **收藏、记录与预约**：本机收藏、稍后看、观看历史与上线预约，登录后与云端同步。
- **设备互联**：同一局域网内手机可遥控电视、推送剧集；支持解密投屏、H.264 转码、后台听剧和画中画。
- **账号与其他**：扫码或手机号登录；卸载重装可恢复本机数据；内置镜像更新并校验签名；界面支持简繁中文。

## 界面

新拟态（Neumorphism）风格：全站只有一块材质，层次由「凸起 / 凹陷」与柔光表达；
播放界面不套新拟态，压在画面上的字与线固定暖白，避免和画面抢注意力。内置 20 套材质主题
（十套深色、十套浅色，默认深海蓝）。

交互原型（1280×720，含 20 套主题与各页面焦点态）：[`docs/prototype/index.html`](docs/prototype/index.html)。

### 手机 / 平板

手机界面自动适配平板：同一套布局按屏幕尺寸调整字号、卡片列数与横竖屏排布，平板无需单独版本。

竖屏：

<table>
<tr>
<td align="center"><img src="docs/preview/shots/phone-001.png" width="100%" alt="手机竖屏：播放"></td>
<td align="center"><img src="docs/preview/shots/phone-002.png" width="100%" alt="手机竖屏：推荐"></td>
<td align="center"><img src="docs/preview/shots/phone-003.png" width="100%" alt="手机竖屏：推荐列表"></td>
<td align="center"><img src="docs/preview/shots/phone-004.png" width="100%" alt="手机竖屏：首页"></td>
</tr>
<tr>
<td align="center"><img src="docs/preview/shots/phone-005.png" width="100%" alt="手机竖屏：剧集海报"></td>
<td align="center"><img src="docs/preview/shots/phone-006.png" width="100%" alt="手机竖屏：播放设置"></td>
<td align="center"><img src="docs/preview/shots/phone-007.png" width="100%" alt="手机竖屏：弹幕设置"></td>
<td align="center"><img src="docs/preview/shots/phone-008.png" width="100%" alt="手机竖屏：播放偏好"></td>
</tr>
</table>

横屏：

<table>
<tr>
<td align="center"><img src="docs/preview/shots/phone-009.png" width="100%" alt="手机横屏：系统设置"></td>
<td align="center"><img src="docs/preview/shots/phone-010.png" width="100%" alt="手机横屏：播放偏好"></td>
</tr>
<tr>
<td align="center"><img src="docs/preview/shots/phone-011.png" width="100%" alt="手机横屏：首页"></td>
<td align="center"><img src="docs/preview/shots/phone-012.png" width="100%" alt="手机横屏：详情与选集"></td>
</tr>
</table>

### TV

1280×720 设计画布，遥控器焦点导航。

<table>
<tr>
<td align="center"><img src="docs/preview/shots/tv-001.png" width="100%" alt="TV：播放"></td>
<td align="center"><img src="docs/preview/shots/tv-002.png" width="100%" alt="TV：我的"></td>
<td align="center"><img src="docs/preview/shots/tv-003.png" width="100%" alt="TV：推荐"></td>
</tr>
<tr>
<td align="center"><img src="docs/preview/shots/tv-004.png" width="100%" alt="TV：分类"></td>
<td align="center"><img src="docs/preview/shots/tv-005.png" width="100%" alt="TV：榜单"></td>
<td align="center"><img src="docs/preview/shots/tv-006.png" width="100%" alt="TV：设置"></td>
</tr>
<tr>
<td align="center"><img src="docs/preview/shots/tv-007.png" width="100%" alt="TV：历史记录"></td>
</tr>
</table>

## 下载

从 [Releases](https://github.com/pan8664716/HGTV/releases/latest) 下载最新正式 APK，拷到设备安装，或用 ADB 覆盖安装：

```sh
adb install -r HGTV_1.4.1.8.apk    # 文件名：<标识>_<版本号>.apk
```

应用内更新入口不主动弹窗；也可以在 Releases 手动下载覆盖安装（本机收藏、进度与设置保留）。
当前版本 `1.4.1.8`（versionCode 113），各版本改动见[变更记录](docs/CHANGELOG.md)。
应用内更新检查与安装包下载均走 gh 镜像；手动下载也可用[镜像地址](https://gh-proxy.org/https://github.com/pan8664716/HGTV/releases/latest)。
GitHub Release 只提供 APK、校验文件和更新元数据，不附带项目源码。

应用与内容平台官方无关联，内容接口为非官方实现，平台变化可能导致失效。

### 依赖

- Android TV、手机或平板，Android 4.4（API 19）及以上；设备形态可在设置里手动指定。
- APK 集成友盟统计与 [友盟 APM](https://www.umeng.com/apm)，原生库仅保留 ARM 32/64 位；视频解码能力取决于设备，
  遇到花屏、绿屏或音画不同步可在设置里改用软件解码。
- 换用别的签名重建后不能覆盖安装本仓库发布密钥签名的 APK（卸载会清除本机记录）。

### 友盟 APM 声明

本项目集成了友盟 APM，用于监控应用启动、页面渲染、网络请求、卡顿与崩溃等运行性能数据，帮助定位和修复影响使用的问题。友盟 APM 仅用于应用性能与稳定性分析，不会收集任何用户信息，也不会采集账号、观看记录、搜索内容等个人数据，请使用者放心。

友盟 APM 是什么、具备哪些能力，可前往官方页面查看：[友盟 APM 官方介绍](https://www.umeng.com/apm)。

## 交流

Telegram 交流反馈：[hgtvhub](https://t.me/hgtvhub)。能复现的问题仍建议开 Issue，方便留档与检索。

## 开源协议

本项目基于 [MIT](LICENSE) 协议开源，除单一例外（见下）全部源文件带有
`// SPDX-License-Identifier: MIT` 声明。

> **例外**：`core/crypto/MediaCrypto.kt` 源自 drpys（GPL-3.0）的适配实现，
> 按其原始协议保持 **GPL-3.0-only**，由构建任务的例外白名单单独校验。

- 正在进行的「壳 + 内容插件 + 播放内核」三层分离重构，完整源码在
  [`dev` 分支](https://github.com/pan8664716/HGTV/tree/dev)持续开发，
  架构说明见 [架构审核报告](https://github.com/pan8664716/HGTV/blob/dev/docs/壳内容内核分离架构审核.md)。
- 发布版本与源码的对应关系：Release 附带的 APK 由发布时的源码构建；
  重构版源码以 `dev` 分支最新提交为准。
