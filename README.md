<div align="center">

# HGTV

**壳 + 内容插件 + 播放内核 完全分离的 Android 短剧客户端**

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
![Platform](https://img.shields.io/badge/Platform-Android%20TV%20%7C%20Phone-green)
![JDK](https://img.shields.io/badge/JDK-17%20%E2%80%93%2023-orange)
![Gradle](https://img.shields.io/badge/AGP-8.11-9cf)

</div>

---

## 项目简介

HGTV 是一个以「**壳 / 内容插件 / 播放内核**」三层分离为核心设计的 Android 短剧客户端：

- **壳（Shell）**：提供基础页面模板（首页 / 分类 / 榜单 / 我的 / 详情 / 播放 / 设置 / 登录）与五项基础设施（网络、缓存、存储、插件加载、页面挂载）。壳本身不含任何平台业务逻辑。
- **内容插件（`.hgtvc`）**：以 DexClassLoader 动态加载，承载全部平台协议（接口、签名、解析、加密、会话）。协议变更只需替换插件包，**宿主 APK 零改动**。
- **播放内核（`.hgtvk`）**：同样动态加载（IJK / MPV / Media3），当前默认使用内置 Exo 内核；内核行为通过声明式 `PlayerKernelBehavior` 由宿主裁决，零 kernelId 硬编码。
- **布局清单（`layout.json`）**：内容插件用一份 JSON 声明导航页 / tab / 栏目 / 数据源绑定，壳负责解析、三层合并（清单 < 用户全局 < 形态）、条件显隐与降级兜底。

## 核心特性

- ✅ 声明式 SPI（约 90 个纯 Java 接口）：内容 / 账号 / 推荐 / 搜索 / 弹幕 / 设置 / 登录 / 页面挂载全覆盖
- ✅ 动态插件：下载 / 导入 / 卸载 / 暂存更新（stagedUpdate），签名校验 + Manifest 兼容判定
- ✅ JSON 布局清单：三级降级链（坏清单 → 上次良好 → 内置布局，永不白屏）
- ✅ 多源聚合：搜索 / 首页并行，`platformId` 全链路路由
- ✅ 协议热修：签名算法、CDN 模板、心跳 header、封面改写全部在插件内，换包即生效
- ✅ 设备互联（TV ↔ Phone 投屏）、弹幕、离线快照、备份恢复

## 架构一览

```
feature-shell（壳 UI：TV / 手机页面模板 + 渲染器）
        ▲
     shared（跨端公共层：ContentService / PluginPageCoordinator / ShellLayoutComposer）
        ▲
     core（纯 JVM：模型 / 缓存 / 路由契约 / 传输基础 / 播放状态机）
        ▲                       ▲
content-api（纯 Java SPI）   content-host（DexClassLoader / Trust / Manifest）
        ▲
动态内容插件（.hgtvc：plugin.json + classes.dex + layout.json，不进 APK）
```

模块依赖单向：`core ← shared ← feature-shell ← app`，由 Gradle 任务
`checkDependencyDirection` 强制校验。详见
[架构审核报告](docs/壳内容内核分离架构审核.md) 与
[布局清单协议设计](docs/壳布局声明协议-JSON方案.md)。

## 环境要求

| 项 | 版本 |
| --- | --- |
| JDK | 17 – 23（超出范围构建脚本会快速失败并给出指引） |
| Android SDK | compileSdk 36 |
| Kotlin / AGP | 2.1.20 / 8.11.0 |

## 构建命令

```bash
# 全量 JVM 单元测试
./android/gradlew -p android test

# 快速跑核心模块测试
./android/gradlew -p android :core:test

# Release Lint
./android/gradlew -p android :app:lintRelease

# 构建 Debug APK（outputs/apk/debug/）
./android/gradlew -p android :app:assembleDebug

# 构建签名 Release APK
./android/gradlew -p android :app:assembleRelease

# 校验共享层没有越界引用 ExoPlayer
./android/gradlew -p android :app:verifyNoExoImports
```

### 一键脚本

```bash
tools/build-kotlin.sh          # 测试 + Lint + 构建，产物复制到 outputs/
tools/content-plugins/build.sh # 构建 .hgtvc 内容插件（含签名与 layout.json 自检）
tools/player-kernels/build.sh  # 构建 .hgtvk 动态播放内核
tools/version.sh version       # 读取唯一应用版本号
```

### 签名

签名材料通过 `android/keystore.properties` 或环境变量提供（**禁止提交仓库**）：

```bash
HGTV_KEYSTORE / HGTV_STORE_PASSWORD / HGTV_KEY_ALIAS / HGTV_KEY_PASSWORD
```

## 内容插件

插件包结构：

```
plugin.json    # 清单：id / 版本 / 入口类 / capabilities
classes.dex    # 协议实现（SPI 契约的逻辑体）
layout.json    # 壳布局声明（导航页 / tab / 栏目 / 数据源绑定）
plugin.sig     # 官方签名（trusted 插件必需）
```

插件作者只需：

1. 实现 `content-api` 里需要的 Provider 接口；
2. （可选）提供 `layout.json` 声明壳布局；
3. 通过 `tools/content-plugins/build.sh` 打包，用户在「设置 → 内容平台」导入。

## 仓库结构

```
├── LICENSE                # MIT
├── docs/                  # 架构审核 / 布局协议设计 / 专项研究文档
├── android/               # Gradle 根：全部模块
│   ├── content-api/       # 纯 Java 内容平台 SPI
│   ├── content-host/      # 插件装载 / 签名校验 / layout.json 校验
│   ├── core/              # 纯 JVM：模型 / 缓存 / 契约 / 传输
│   ├── shared/            # 跨端公共层
│   ├── feature-shell/     # TV / 手机页面模板
│   ├── player-*/          # 播放内核 SPI 与实现
│   └── app/               # Manifest / 启动路由 / 签名
├── tools/                 # 插件 / 内核打包脚本与版本元数据
└── outputs/               # 构建产物（不入库）
```

## 参与贡献

欢迎 Issue 与 PR。请先阅读
[CONTRIBUTING.md](CONTRIBUTING.md)：所有开发在 `dev` 分支进行，提交遵循
Conventional Commits，合并前必须通过测试、Lint 与构建。

## 免责声明

1. 本项目仅供学习、研究与个人技术探讨使用，**不提供、不分发、不存储任何影视内容**；
2. 全部内容均由用户自行安装的第三方内容插件从公开接口获取，**与本项目开发者和仓库无关**；
3. 本项目与任何内容平台 / 版权方不存在隶属或合作关系；
4. 请遵守所在地区的法律法规，支持正版。

## License

本项目基于 [MIT](LICENSE) 协议开源：允许自由使用、修改与再分发（含商业用途），
只需在副本中保留版权与许可声明；除下列单一例外，所有源文件第一行均带有
`// SPDX-License-Identifier: MIT` 声明。

> **例外**：`core/crypto/MediaCrypto.kt` 源自 [drpys](https://github.com/drpyS/drpys
> （GPL-3.0）的适配实现，按其原始协议保持 **GPL-3.0-only**，
> 由 `checkSourceHeaders` 白名单单独校验。
