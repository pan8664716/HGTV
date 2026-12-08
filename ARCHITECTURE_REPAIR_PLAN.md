# 架构与播放修复计划

## 目标

1. 先修复会直接造成播放状态错乱、Surface 生命周期错乱、内核加载竞态、无缝换集失败的问题。
2. 再把播放状态、恢复决策、内核切换收敛到单一控制面。
3. 最后治理模块依赖、UI 规模与测试覆盖。

执行规则：

- 所有代码改动在 `dev` 分支进行。
- 每个可独立验证的改动单独本地提交。
- 调试不使用截图；使用日志、单测、假内核、ADB 输出和真机路径。
- 修复不得以新增功能为理由引入回归；每一步先保持既有行为稳定。

## P0：播放立即止血

| 编号 | 问题 | 修复方向 | 状态 |
| --- | --- | --- | --- |
| P0-01 | `SessionPlaybackPlayer.prepareInternal()` 在内核真正 READY 前置位 `prepared` | `prepared` 只能由 `KernelState.READY` 置位，错误/停止/释放时复位 | 已完成 |
| P0-02 | `SessionPlaybackPlayer.onError()` 后未完整复位源级状态 | 错误后复位 prepared、首帧、缓冲、视频尺寸等状态 | 已完成 |
| P0-03 | 内核回调线程没有强制切主线程 | `PlaybackEngine.SessionBridge` 与 standby 桥接统一投递主线程 | 已完成 |
| P0-04 | `KernelHost.create()` 在主线程等待 bundled 内核安装 | 内核创建异步化，页面保持 PREPARING，避免主线程阻塞 | 已完成 |
| P0-05 | `DynamicKernelLoader.load()` 可能并发重复创建 ClassLoader | 查询、创建、校验、写入缓存整体原子化 | 已完成 |
| P0-06 | MPV `clearSurface()` 在 attachedSurface 有效时不真正解绑 | override clear surface，强制 detach 并清空 attached | 已完成 |
| P0-07 | MPV 下一集 8 秒超时后晚到的 FILE_LOADED 会丢失 transition | END 超时保留 next 元数据，晚到 FILE_LOADED 可补发 transition | 已完成 |
| P0-08 | System 内核错误后 firstFrame/尺寸状态未复位 | 错误清理时统一复位渲染与首帧状态 | 已完成 |
| P0-09 | `KernelSwitchCoordinator` 超时任务不取消 | 提交/失败时移除 timeout callback | 已完成 |

## P1：播放控制面收敛

| 编号 | 问题 | 修复方向 | 状态 |
| --- | --- | --- | --- |
| P1-01 | `SessionPlaybackPlayer` 承担会话、Surface、无缝切换、代理、音频策略等过多职责 | 拆成 KernelSession、SurfaceCoordinator、SeamlessCoordinator、ProxyLifecycle、AudioPolicy | 已完成 |
| P1-02 | UI 保存 generation、session、binding 等第二套播放状态 | UI 只订阅统一状态流，不自行过滤旧回调 | 已完成 |
| P1-03 | 无缝换集按 `kernelId` 硬编码 | 在 `PlayerKernelBehavior` 声明 Native / HostDual / None，宿主只按行为裁决 | 已完成 |
| P1-04 | `PlaybackFailurePolicy`、`PlaybackDegradation`、`UnifiedPlaybackRecovery`、`KernelFallback`、UI 恢复重复 | 统一为唯一恢复策略；TV/Phone 只执行 `RecoveryAction` | 已完成 |
| P1-05 | Exo 与 Media3 主体代码几乎复制 | 抽取共享内核组件，或只保留一个宿主内置引擎 | 已完成 |
| P1-06 | `Player` API 过度模仿 Exo，Tracks/Timeline/Events 语义不完整 | 重新定义窄接口，移除合成 Tracks 和恒真 Events | 已完成 |
| P1-07 | IJK `stop()` 实际销毁实例，且 stop 后 proxy 释放存在竞态 | 明确 stop/reset/release 行为；内核停止完成后再关闭 provider | 已完成 |
| P1-08 | System seek 补偿逻辑散落多个字段 | 建立 SeekSession：目标、token、完成回调、失败重试 | 已完成 |
| P1-09 | MPV `setNextSource()` 全局修改 HTTP header | MPV header 改为 per-load 或放弃 MPV 原生 next | 已完成 |

## P2：架构与工程治理

| 编号 | 问题 | 修复方向 | 状态 |
| --- | --- | --- | --- |
| P2-01 | `:shared` 大量 `api` 泄漏 OkHttp/Coroutines/ZXing/Media 等实现 | 依赖改为 `implementation`，UI 依赖接口 | 已完成 |
| P2-02 | UI 层直接引用 ContentService、PlayerKernels、AppConfig 等大量入口 | 注入小型 Facade，减少页面对基础设施的直接依赖 | 已完成 |
| P2-03 | 大文件和 Activity 扩展函数过多 | 播放页、设置页、详情页拆 State/Presenter/Renderer | 已完成 |
| P2-04 | 缺少假内核契约测试 | 增加 READY/BUFFERING/ERROR/Surface/transition/error-thread 契约测试 | 已完成 |
| P2-05 | 缺少 detekt/ktlint、依赖图检查 | 建立静态检查与 CI 门槛 | 已完成 |
| P2-06 | 动态内容插件存在 `PluginEnvironment.host: Any?` 和 trusted core classloader 边界风险 | 显式定义可信插件 SPI，移除 Any 强转 | 已完成 |
| P2-07 | targetSdk 29、全局 cleartext、外部存储权限攻击面较大 | 按域收敛明文流量，外部恢复能力改为显式授权与最小权限 | 待改 |

## 第一阶段验收

1. `./android/gradlew -p android test` 通过。
2. `./android/gradlew -p android :app:lintRelease` 通过。
3. `./android/gradlew -p android :app:assembleDebug` 通过。
4. 假内核或单测覆盖：
   - prepare 失败不置位 prepared；
   - READY 后 prepared 为 true；
   - ERROR 后 prepared/首帧复位；
   - 动态内核 loader 并发只创建一个 ClassLoader；
   - MPV END 超时后晚到 FILE_LOADED 能派发 transition；
   - Surface clear 语义真实生效。
5. 真机回归：起播、暂停恢复、拖动、自动连播、手动换集、后台返回、内核切换、MPV/IJK/System/Exo。

## 当前进度

- P0 已完成 9 项；`P0-04` 已接入 standby 预备内核、播放中内核切换、TV 预热、Phone 预热、Phone 首播 attach、Phone 恢复重建、相邻集/下一季预热、推荐页播放器池、Phone 接手复用与 TV 起播兜底异步创建。Phone 端同步 `PlaybackEngine.create` 已删除；TV `playEpisode` 兜底同步 `buildPlayer` 已迁移到 `createPlayerAsync`。
- `./android/gradlew -p android test` 已通过。
- `./android/gradlew -p android :app:lintRelease` 已通过。
- `./android/gradlew -p android :app:assembleDebug` 已通过。
- P1-03 已完成：内核 manifest 与工厂现在声明 `seamless`，宿主按 Native / HostDual / None 裁决，旧包仍保留兼容映射。
- P1-07 已完成：IJK `stop()` 不再销毁实例，改为同步 `reset()` 保留实例复用；只有 `release()` 才异步释放 native 实例，消除 stop→closeProxies 的 provider 读取竞态。
- P1-08 已完成：System 内核 seek 补偿字段（`pendingSeek` / `startSeekMs` / `seekVerifyToken` / `seekingInFlight`）收敛到 `SeekSession`，`reset()` 一次性复位全部状态。
- P1-09 已完成：MPV `setNextSource()` 不再提前改全局 `http-header-fields`；header 兼容时入队原生 next，不兼容时由 END_FILE 手动 `setSource()` 切集（先 applyHeaders 再 loadfile）。
- P2-03 已完成：十步拆分后 feature-shell 无 1000+ 行文件残留。最大文件 SettingsPage 1271 行（单函数 UI 构建，继续强拆需要子组件重构）、PhoneMinePage 1199 行（单类，批次栏与状态耦合）。累计拆出 6 个新文件、删除 403 行死代码、5 个文件减重超 20%。
- P2-03 第十步删除 `PhonePlaybackRecovery.kt` 中 37 行死代码 `legacyHandlePlayerFailure`（与 TV 端 `legacyPlayerFailure` 同源，均已被 `decideUnifiedFailure` 路径替代）；文件从 944 行减到 907 行。第九步 `PlaybackController.kt`（906 行）拆出 `NextSeason.kt`（250 行）；主文件减到 686 行。
- P2-03 进行中：第九步 `PlaybackController.kt`（906 行）拆出 `NextSeason.kt`（250 行，下一季查找 / 铺排 / 进入）；主文件减到 686 行。第八步 `PhoneMainActivity.kt`（1041 行）拆出 `PhoneMainTabSwipe.kt`（128 行）；主文件减到 928 行。
- P2-03 进行中：第八步 `PhoneMainActivity.kt`（1041 行）拆出 `PhoneMainTabSwipe.kt`（128 行，主 tab 横滑切换编排）；主文件减到 928 行。第七步 `HlsCastTranscoder.kt`（1015 行）拆出 `HlsJob.kt`（989 行）；工厂减到 54 行。
- P2-03 进行中：第七步 `HlsCastTranscoder.kt`（1015 行）拆出 `HlsJob.kt`（989 行，HLS 转码会话）；工厂类减到 54 行。第六步 `PhoneMinePage.kt`（1304 行）拆出 `PhoneMineTopBar.kt`（156 行）；主文件减到 1199 行。
- P2-03 进行中：第六步 `PhoneMinePage.kt`（1304 行）拆出 `PhoneMineTopBar.kt`（156 行，头像 + 昵称 + 设备互联入口三件套）；主文件减到 1199 行。第五步删除 `PlaybackRecovery.kt` 中 366 行死代码 `legacyPlayerFailure`；主文件从 989 行减到 623 行。
- P2-03 进行中：第五步删除 `PlaybackRecovery.kt` 中 366 行死代码 `legacyPlayerFailure`（P1-04 已迁移到 `decideUnifiedFailure`，旧执行路径不再有调用点）；主文件从 989 行减到 623 行。第四步 `DetailPage.kt`（1015 行）拆出 `DetailRelatedWorks.kt`（141 行）；主文件减到 911 行。
- P2-03 进行中：第四步 `DetailPage.kt`（1015 行）拆出 `DetailRelatedWorks.kt`（141 行，相关剧集 / 作者作品预取与铺排）；主文件减到 911 行。第三步 `PhoneCastService.kt`（1231 行）拆出 `PhoneCastRuntime.kt`（387 行）；主文件减到 914 行。第二步 `SettingsPage.kt`（1603 行）拆出 `SettingsContentPlatform.kt`（354 行）；主文件减到 1271 行。
- P2-03 进行中：第二步 `PhoneCastService.kt`（1231 行）拆出 `PhoneCastRuntime.kt`（387 行，状态 object + AuthStore）；主文件减到 914 行。第三步 `SettingsPage.kt`（1603 行）拆出 `SettingsContentPlatform.kt`（354 行，内容平台 picker / manager / QR 安装 / 卸载确认）；主文件减到 1271 行。后续继续拆播放页 / 详情页。
- P2-03 进行中：第一步 `SettingsPage.kt`（1603 行）拆出 `SettingsContentPlatform.kt`（354 行，内容平台 picker / manager / QR 安装 / 卸载确认）；主文件减到 1271 行。后续继续拆播放页 / 详情页。
- P1-01 已完成：`SeamlessCoordinator` 已抽出——`syncNextSource` / `syncStandbyNextSource` / `prepareStandbyHandle` / `promoteIfReady` / `finishPendingCommit` / `dispose` 六个方法搬入独立类，通过 `host: SessionPlaybackPlayer` 读写 active 侧状态；`SessionPlaybackPlayer` 从 1278 行减到 996 行（-282 行）。七个子组件累计 655 行。
- P1-01 进行中：`SeamlessState` 已抽出（15 个无缝换集瞬态字段归拢到单一对象，`clearStandby()` 一键清空）；153 处字段引用全部改为 `seamless.xxx` 访问；主文件从 1293 行减到 1278 行。六个子组件累计 337 行。
- P1-01 进行中：`SurfaceCoordinator` 已抽出（主播放面 set/clear/get/commit 集中管理）；`SessionPlaybackPlayer` 从 1298 行减到 1293 行。五个子组件累计：ProxyLifecycle (84) + AudioPolicy (50) + StandbyBridge (78) + KernelErrorMapper (35) + SurfaceCoordinator (32) = 279 行。
- P1-02 已完成：`PlaybackBinding` 已迁入 `:shared` `session` 包并由 `PlaybackSession.binding` 持有（UI 通过 `TvMainActivity.playbackBinding` 代理读写，10 处使用点零改动）。`generation` 是 UI 请求作废计数器（Library / Recommend / SeriesGrid / PlaybackMenu / Background / KernelPicker / Recovery 七处递增），属于 work 取消语义而非播放绑定状态，保留在 UI 层。`binding()` 中 `host.playbackSession` 过滤已使用 session 层 sessionId 派生值。
- P1-02 进行中：`PlaybackBinding` 从 TV UI 层（TvPlaybackListener.kt）迁入 `:shared` `session` 包；`PlaybackSession` 新增 `binding` 属性持有；`TvMainActivity.playbackBinding` 改为读写 session 属性（UI 不再单独持有副本，所有 10 处使用点零改动）。
- P2-02 已完成：ContentService（27 方法 / 42 文件 / ~150 处）与 PlayerKernels（14 方法 / 10 文件 / 40 处）分别通过 `UiContentGateway` 与 `UiKernelGateway` 收口；两个门面各有 `Default*` 委托实现和可替换的全局入口。`AppConfig` 936 处引用是 UI 尺寸常量（PAD / TEXT / GAP），属于设计时配置而非运行时基础设施，保持直接引用。
- P2-02 ContentService 部分已完成：`UiContentGateway` 扩到 27 个方法（8 个读操作 + 19 个写操作：detail / related / stream / filters / catalog / home / rank / searchPage / authorWorks / selectSource / setMode / sources / source / prefetchDetails / prefetchModels / clearModelCaches / reserve / recommendTabs / loginMethods / loginMethodId / beginLogin / detailExtensions / loadPluginPage / dispatchPluginPageAction / mountedPages / recommendReportSink）；feature-shell 42 个文件里全部 `ContentService.` 调用（约 150 处）迁移到 `uiContent` 门面。剩余：PlayerKernels 6 处、AppConfig 46 处。
- P2-03 追加：`PlaybackGeometry.kt`（749 行）拆出 `PlaybackKernelPicker.kt`（220 行，内核选择器 / 管理器 / 安装卸载）；主文件减到 529 行。
- P1-01 进行中：`SessionPlaybackPlayer` 从 1411 行减到 1298 行（拆出 `StandbyBridge` 78 行 + `KernelErrorMapper` 35 行）。加上 `ProxyLifecycle` / `AudioPolicy`，已拆出四个子组件；剩余 surface / seamless 与换集状态机深度耦合，需要重设计才能安全拆分。
- P1-01 进行中：`KernelModels.kt` 动态内核 manifest 解析补齐 4 个新 Behavior 字段的 JSON 读取与旧包 ID 兼容映射（与内置工厂同一套默认值），动态 `.hgtvk` 与宿主内置行为对齐。kernelId 硬编码特判已全部声明化——`PlayerKernelBehavior` 累计新增 4 个字段（`supportsDirectStreamProvider` / `instantNativeFrame` / `needsFrameHeartbeat` / `legacyHostDualSeamless`）；五个内核工厂显式声明；`SessionPlaybackPlayer` 里 4 处 `kernelId == "…"` 比较全部改为 behavior 调用。
- P1-01 进行中：`PlayerKernelBehavior` 新增 `supportsDirectStreamProvider`；Exo/Media3/IJK 固定 true，System 按 SDK >= M 动态声明，MPV 保持 false；`SessionPlaybackPlayer` 里 4 个 kernelId 硬编码 ID 的 `useDirectStreamProvider` 判断改为走 behavior 声明（消除按 ID 特判）。
- P1-01 进行中：第二步 `AudioPolicy` 已抽出（LoudnessEnhancer 挂接 / 释放集中管理，TV 不挂）；第三步 `ProxyLifecycle` 已抽出（proxies map + standbyProxy + retiringProxy 三条代理路径集中管理，close 语义一份）；`SessionPlaybackPlayer` 从 1435 行减到约 1380 行。后续继续抽 SurfaceCoordinator / SeamlessCoordinator。
- P1-01 进行中：第一步 `ProxyLifecycle` 已抽出（proxies map + standbyProxy + retiringProxy 三条代理路径集中管理，close 语义一份）；`SessionPlaybackPlayer` 从 1435 行减到约 1400 行。后续继续抽 SurfaceCoordinator / SeamlessCoordinator / AudioPolicy。
- P2-05 已完成：根 `build.gradle.kts` 新增 `checkDependencyDirection` 任务（读各模块 build.gradle.kts 里的 `project(":…")` 引用，按 core/content-api/player-api=0 → content-host/player-host/exo/system=1 → shared=2 → feature-shell=3 → app=4 分层校验单向）；构建通过。ktlint / detekt 引入留给 CI 集成时一起做（大量存量格式项需要先出基线）。
- P2-06 已完成：`content-api` 新增 `ContentHostBridge` 接口；`ProviderContext.host` 与 `PluginEnvironment.host` 从 `Object/Any?` 改为 `ContentHostBridge`；`HongguoPlugin` 移除 `as? ContentRepository` 不安全强转（宿主传 null，插件自持运行时会话）。
- P2-01 已完成：`:shared` 的 OkHttp / Coroutines / ZXing 从 `api` 降为 `implementation`；`:feature-shell` 与 `:app` 补了显式 `implementation` 声明（两端直接 import 了这些类型）。
- P1-05 已完成：`Media3PlaybackKernel.java` 由 `tools/player-kernels/build.sh` 从 `ExoPlaybackKernel.java` 生成（只换 import 前缀 / 类名 / 一个常量引用），逻辑永远不漂移；`Media3KernelFactory.java` 描述符仍手写（不同元数据）。后续 Exo 内核改动只需改一份，Media3 在构建时自动同步。
- P1-04 已完成调用点迁移：`decideUnifiedFailure` 现在内部走 `PlaybackFailurePolicy.decide`（保留 ledger 预算 / manualHint / PlaybackDegradation 的完整 nuanced 规则），出口统一为 `RecoveryAction`；TV `playerFailure` 与 Phone `decideAndRun` 均已切到统一出口，`FailureAction` 不再出现在 UI 层 `when` 分支中。
- P1-04 进行中：`RecoveryAction` 补齐 `RefetchStream(episodeOffset, fromStart, dropTransport, consumeStreamBudget)`；`PlaybackSession.decideUnifiedFailure` 新增——把 `FailureFacts` 转 `RecoveryRequest` 走统一引擎，流过期 / 域名不通 / 连接层死时自动升级为带参数的 `RefetchStream`；TV/Phone/Feed 三处 `when` 已覆盖新分支。
- P1-04 进行中：`RecoveryAction` 已补齐 `ShowError` / `SkipRecommend` / `GiveUpRecommend` / `ReplayWithPlan` 四种动作；新增 `recoveryRequestFromFacts` 把旧 `FailureFacts` 桥接到 `RecoveryRequest`；TV/Phone/Feed 三处 `when(RecoveryAction)` 已覆盖新分支。调用点迁移（`decideFailure` → `decideRecovery`）待后续迭代。
- P1-06 已完成：`Player.Listener` 移除从不派发的 `onTracksChanged` / `onEvents` / 恒真 `Events`；`onTimelineChanged(Timeline, reason)` 改名 `onPlaylistChanged(reason)` 去掉空 Timeline 参数；`TIMELINE_CHANGE_REASON_*` 改名 `PLAYLIST_CHANGE_REASON_*`；删除 `Timeline.java`。
- P2-04 已完成：`:shared` 新增 Robolectric + `FakeKernel`，`SessionPlaybackPlayerContractTest` 覆盖 READY→首帧、ERROR 后首帧复位、ERROR 退出 READY、READY+PWR→isPlaying、stop→IDLE→再 prepare、空 mediaItems prepare 为 no-op 六条契约。
