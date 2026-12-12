# GSYVideoPlayer 成熟方案调研

> 调研对象：CarGuo/GSYVideoPlayer master（Apache-2.0，21.5k stars，2026-11 仍在维护）。
> 方法：拉取源码逐类精读，与本仓库近期真机故障逐条对照。重点类：
> `SmartPickVideo`（671 行，无缝切换状态机）、`GSYVideoBaseManager`（1143 行，池管理）、
> `IPlayerManager`/`BasePlayerManager`（内核抽象）、`IjkPlayerManager`（IJK 包装）、
> `GSYIjkMediaCodecSelector`（解码器选择器）、`ExoSourceManager`（源/缓存）。

## 一、GSY 的架构骨架

```
IPlayerManager（内核差异抽象）
  ├─ SystemPlayerManager   ─ MediaPlayer
  ├─ IjkPlayerManager      ─ IjkMediaPlayer（option + 解码器选择器）
  └─ Exo2PlayerManager     ─ ExoPlayer/Media3（MediaSource 管道）
BasePlayerManager：内核公共底座（initSuccess 回调）
GSYVideoBaseManager：单例池管理（单线程 MediaHandler + 代际守卫 + 智能回退）
GSYVideoView(View 树)  ：输出面属于 View，不属于播放器实例
```

与本仓库的对应关系：`IPlayerManager ≈ PlayerKernel`、`GSYVideoBaseManager ≈ SessionPlaybackPlayer + Runtime`、
`GSYVideoView ≈ PlaybackView`。`PlaybackView.kt` 已借鉴其「输出面属于 View」原则。

## 二、九个机制逐条对照（GSY 做法 → 我们的故障 → 结论）

### 1. 解码器选择器：ijk 默认选择器漏掉 Codec2 ✅ 直接采纳

GSY `GSYIjkMediaCodecSelector`：ijk 内建 `DefaultMediaCodecSelector` 早于 Codec2 时代，
**API 29+ 上会漏掉 `c2.*` 硬解**。GSY 补了一个选择器：ijk 传统选择 → 不中则在
`MediaCodecList(REGULAR_CODECS)` 里挑「c2.* + 非编码器 + hardwareAccelerated + 非安全/隧道」的解码器。

→ **这正是真机「软解 c2.android.hevc / 硬解 c2.qti.hevc 都 NoSupport L6.2、IJK 静默黑屏」的官方解法之一**：
我们的 IJK 0.0.16 AAR 已含 `setOnMediaCodecSelectListener`（已验证），直接抄这个选择器
（保留 Apache-2.0 出处注释），并按需放宽 profileLevel（声明 L6.2、实际 1080P 的流）。

### 2. `mediacodec-auto-fallback`：ijk 内建硬解失败回软解 ✅ 一行采纳

`IjkPlayerManager` 在 mediacodec 开启时同时设置
`setOption(OPT_CATEGORY_PLAYER, "mediacodec-auto-fallback", 1)`——硬解失败时 ijk 内部自动回软解。
我们从未设置。选项在旧 .so 上是无效无害的；需真机验证 0.0.16 .so 是否生效。

### 3. 应用级智能回退：MEDIA_ERROR_UNSUPPORTED → 关硬解重建续播 ✅ 采纳进策略层

`GSYVideoBaseManager.shouldSmartMediaCodecFallback`：
`isSmartMediaCodec() && isMediaCodec() && IjkPlayerManager && MEDIA_ERROR_UNSUPPORTED && 未回退过`
→ 记录断点 → `activePlayer = null`（失败者立即失去事件权）→ 发 HANDLER_SMART_MEDIA_CODEC_FALLBACK
消息 → 单线程里以 mediacodec 关闭重建 → PREPARED 后 seek 断点续播。每源一次（`smartMediaCodecFallbacked`）。

→ 接进我们 `handleUnifiedPlaybackFailure`：`DECODING_FAILED/UNSUPPORTED + 当前软件模式`
时优先回硬件（本会话一次），`+ 当前硬件模式` 时走 ijk 软解重建一次。替换我们现在的
「同内核盲目重建」。

### 4. 单线程 MediaHandler：所有内核生命周期操作串行化 ✅ 采纳为内核纪律

`prepare / release / setDisplay / releaseSurface` 全部投递到**同一个 MediaHandler 线程**串行执行。
这从结构上消灭了「异步释放与新候选并发开解码器」——真机 350ms 6 次 release + 新候选抢同一路硬解
导致 vout `render:false`、画面冻结的那类竞态。

→ 我们的防抖（500ms 单飞）是时间维度缓解；**串行化是结构维度**。短期用防抖即可，
长期把 `PlayerKernel` 的生命周期调用收敛到单一内核工作线程（写入 `PlayerKernelBehavior` 约定）。

### 5. 代际守卫：activePlayerGeneration + isCurrentPlayer(mp, generation) ✅ 已达标

GSY 用代际数过滤过期回调；我们已有 sessionId / token / player 身份比对，等价。不另改。

### 6. SmartPickVideo 无缝切换状态机 ✅ 部分采纳（补 resync 与 listener 转移）

状态机：`resolveStartChange`（快照位置/播放态/静音态，校验 surface 与目标位置可靠）
→ **临时管理器静音 prepare**（10s 超时）→ onPrepared → seek 断点 → onSeekComplete →
`resyncChangePositionIfNeeded`（原播放器又前进 >800ms 则重对齐，最多 1 次）→
位置容差 1200ms 内 commit，否则重试 seek（300ms × 最多 2 次），仍失败取消并提示 →
commit：**listener 转移（setLastListener）→ surface 转移 → changeManager → 释放原管理器**；
失败路径 cancelChange 恢复原管理器继续播。所有回调带 sessionId 守卫。

→ 与我们已删除的 `KernelSwitchCoordinator`（同源常量）对照，我们缺两块：
**resync**（换核耗时期间原集继续播，位置漂移重对齐）与 **commit 失败时恢复原管理器**。
采纳进 TransitionProtocol（评审 3.3）设计输入。

### 7. 缓存代理：ProxyCacheManager（同款开源代理） ➖ 不动

我们已有 `ProxyLifecycle` + 解密流提供者，能力等价且带解密。不采纳 GSY 的通用代理，
避免与解密层打架。

### 8. 列表多实例：ListGSYVideoPlayer（每页独立播放器，页面持有输出面） ✅ 思路一致

与我们相邻池一致；GSY 的列表组件把「页面创建 → 绑定槽位播放器」做成了显式映射。
我们 `reconcilePlayerPagerWindow` 等价，差异在于 GSY 的槽位失败即弃、
页面重建时重新 ensure——我们已在相邻槽错误处理中释放，方向一致。

### 9. 播放前校验：位置可靠性与 surface 可用性先行 ✅ 采纳

`isSurfaceAvailableForChange` / `isChangeTargetPositionReliable` 不满足时**拒绝切换并明说原因**
（Toast），而不是带着坏状态硬切。我们的切换/激活路径补同一前置校验。

## 三、结论：不整体替换，分层采纳

**不整体替换的理由**：GSY 解决的是「通用场景统一 API」；本仓库的差异化
（解密流提供者、`.hgtvk` 动态内核体系、失败策略层、TV/手机双形态、相邻池无缝换集）
GSY 均不覆盖，整体替换等于把差异层重写一遍，还丢掉自研的状态机与策略层。

**采纳清单（按优先级）**：

| 优先级 | 项 | 位置 | 预期解决 |
| --- | --- | --- | --- |
| P0 | IjkMediaCodecSelector（补 c2 + 可选放宽 level） | `IjkPlaybackKernel.applyOptions` | 本机 IJK 解码器挑错/挑不到 |
| P0 | `mediacodec-auto-fallback=1` | 同上（一行） | IJK 硬解失败静默黑屏 |
| P1 | 应用级智能回退（UNSUPPORTED → 关硬解重建续播，会话一次） | `handleUnifiedPlaybackFailure` + 策略层 | 软硬解切换黑屏类故障的自愈 |
| P1 | 切换前置校验（surface 可用 / 位置可靠，不满足拒绝并提示） | 播放页切换/激活入口 | 带坏状态硬切导致的冻结 |
| P2 | TransitionProtocol 吸收 SmartPickVideo 状态机（resync + commit 失败恢复 + listener 转移） | 评审 3.3 | 换核/换集无缝化的成熟参照 |
| P2 | 内核生命周期单线程串行化 | `PlayerKernelBehavior` 约定 | 结构性消灭释放/创建竞态 |
| ➖ | 缓存代理 / 代际守卫 / 列表组件 | 已等价 | 不动 |

## 四、许可与验证

- GSY 为 Apache-2.0：整段移植的选择器/状态机代码需在文件头保留来源声明（保留版权与许可声明即可，无需开源本仓库）。
- 需真机验证：ijk 0.0.16 `.so` 对 `mediacodec-auto-fallback` 选项的支持度（不支持时无害忽略，P0-2 依然可设）；
  `setOnMediaCodecSelectListener` 已确认存在于 0.0.16 AAR。
- 验证路径：切换软/硬解（快速连切）→ `land attach` / `Kernel created` / `RENDERING_START` 组合正常；
  L6.2 流在软解模式不再静默黑屏（回退或明确报错）。
