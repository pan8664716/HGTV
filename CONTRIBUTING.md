# 贡献指南

感谢关注 HGTV！请先读完本文件再提 Issue / PR。

## 分支与提交

- 所有开发代码在 `dev` 分支进行；`main` 只接收测试全部通过的合并结果。
- 提交标题使用祈使语气、遵循 [Conventional Commits](https://www.conventionalcommits.org/zh-hans/)：
  - `feat: add episode selector`
  - `fix: handle expired kernel versions`
  - `refactor(scope): ...` / `chore(...)` / `docs(...)`
- 一次提交只解决一个问题；改完即本地提交，保证每一步可回退。

## 仓库铁律（PR 审查必看）

1. **依赖方向单向**：`core ← shared ← feature-shell ← app`，由
   `checkDependencyDirection` 任务强制校验；不允许反向或横向依赖。
2. **源文件头**：所有 `.kt` / `.java` 第一行必须是
   `// SPDX-License-Identifier: GPL-3.0-only`（CI 任务 `checkSourceHeaders` 校验）。
3. **协议下沉原则**：任何平台专属的端点 / 签名 / 解析 / 格式规则，只能出现在
   对应内容插件模块；`core` / `shared` / `feature-shell` 保持平台无关。
4. **签名材料**：`keystore.properties`、密钥、令牌、本地 SDK 路径一律不进仓库。
5. **调试纪律**：用日志、异常栈、单元测试、ADB 输出定位问题，不用截图。

## 提交前检查

```bash
./android/gradlew -p android test              # 全量 JVM 测试
./android/gradlew -p android :app:lintRelease  # Release Lint
./android/gradlew -p android :app:assembleDebug
```

改动影响 API、插件、播放、共享状态或壳层路由时，三项全部必过；
播放相关改动请额外做真机回归（起播 / 暂停恢复 / 拖动 / 换集 / 内核切换）。

## 版本

应用版本号唯一来源：`tools/version.sh`；插件与内核版本各自通过对应
版本文件递增，禁止多处手写副本。

## 提交 Issue

- Bug 报告请附：设备型号 / Android 版本、构建版本（`tools/version.sh version`）、
  复现步骤、`HGTV-PAGE` / `HGTV-NET` 相关日志片段。
- 功能建议请说明目标页面与预期交互；涉及布局清单的，请附上
  对应 `layout.json` 片段。
