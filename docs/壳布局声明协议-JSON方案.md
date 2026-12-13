// SPDX-License-Identifier: GPL-3.0-only

# 壳布局声明协议（Shell Layout Manifest）v1 方案

> 前置文档：`docs/壳内容内核分离架构审核.md`。
> 本方案回答一个目标：**内容插件用一个 JSON 文件描述"壳长什么样"**——有哪些导航页、顺序如何、每页几个 tab、每个 tab 几个栏目、每个栏目绑哪路数据；插件同时实现对应 SPI 与必要算法；剩下的渲染、缓存、路由、焦点、动作派发全部由壳完成。协议更新 = 换插件包，零发版。

---

## 一、设计原则

1. **JSON 只描述结构，不执行逻辑**。所有计算（协议请求、签名、解析、加密）留在插件 dex 里（已签名、可热换）；layout.json 是纯数据，坏 JSON 不能执行任何代码。
2. **类型化优先，泛化兜底**。已有类型化 SPI（home / catalog / recommend / rank / playback…）性能与可测性都好，manifest 按"具名 source"引用它们；插件特有的长尾内容走通用 `plugin` source，复用已建成的 `PageSchema`/`PageBlock`/`PageAction` 区块模型。**不发明第二套区块系统。**
3. **三层合并，用户最后说了算**。manifest 是此前预留的"插件声明层"（`ShellLayoutResolver` 第一层），用户全局覆盖层、形态覆盖层照常叠加且优先级更高。
4. **崩溃安全**。manifest 解析失败 → 上次良好缓存 → 内置出厂布局；任何一层坏数据都不白屏。
5. **渐进增强**。不带 layout.json 的旧插件按现状跑（内置页面 + Capability 门控）；带 manifest 的插件获得完整导航定义权。

## 二、参考的开源与业界方案

| 方案 | 可借鉴的点 | 本方案的取舍 |
| --- | --- | --- |
| **TVBox / FongMi（影视仓）** 的 config.json | 一个 JSON 描述全部内容源与入口，社区十年验证了"换配置不换 APK"的模式；sites 数组 + 每源独立 api | 采用"每插件一份配置"的组织方式；但 TVBox 把 API 端点甚至 JS 蜘蛛放进配置里，安全与可测性差。本方案拆开：**dex = 逻辑（签名保护），layout.json = 结构** |
| **Netflix Nebula / Airbnb Server-Driven UI** | 类型化 UI 节点树 + 语义化 action 由宿主派发；服务端只发结构 | `PageBlock`/`PageAction` 已经是这套模型；manifest 把它从"单页扩展"提升到"整壳导航树" |
| **Shopify 店面 sections 渲染** | JSON 模板 → 类型化 section → 主题渲染器；section 自带设置项 | section 的 `params` 与 `visibleWhen` 借用此思路 |
| 本仓库已有的 `ShellLayoutResolver` 三层叠加 | 插件声明层早已预留 | manifest 恰好填进这一层，`ShellEntryOverride` 语义不变 |

## 三、协议总览

### 3.1 层次模型（与用户口径一一对应）

```
layout.json
├── navigation[]                      ← 导航页（有哪些、顺序、显隐、改名、图标）
│   ├── key/title/icon/order/visible
│   ├── tabs[]                        ← 该页内的 tab（有几个、顺序、标题）
│   │   ├── key/title/order/visible
│   │   └── sections[]                ← tab 里的栏目（栏目类型 + 数据源 + 渲染参数）
│   │       ├── type (rail/grid/banner/chips/filters/paging…)
│   │       ├── source { type, params }   ← 绑数据：类型化 SPI 或通用 plugin 页
│   │       ├── paging { param, pageSize }
│   │       └── visibleWhen { … }
│   └── mount: "nav_tab" | "mine_shortcut"   ← 内建页 or 插件新挂载页
├── home{}                            ← 首页剧架的编排（本地三栏 + 插件栏的顺序）
├── detail{}                          ← 详情页模块顺序/显隐 + 插件扩展区块
├── player{}                          ← 播放页菜单附加项（PageAction）
├── profile{}                         ← 我的页快捷入口编排
├── settings{}                        ← 设置页平台分组的页签归属与排序
└── theme{}                           ← 主题 token 覆盖（v1 只收 accent，克制）
```

### 3.2 数据源绑定（source）

| `source.type` | 走的 SPI（全部已存在） | 说明 |
| --- | --- | --- |
| `home` | `ContentProvider.home()` → `HomeSection` | `params.shelfId` 可挑一条剧架；不传则整页 |
| `recommend` | `RecommendProvider`（tab/genre/上报） | 推荐流；分页用 sessionId/offset（现状） |
| `catalog` | `ContentProvider.catalog()` + `FilterProvider` | 分类列表 + 筛选行；`params.catalogId` |
| `rank` | `RankProvider` | 榜单 |
| `plugin` | `PluginPageProvider.loadPage()` → `PageSchema` | **通用兜底**：任意自定义栏目/页面，返回区块模型；分页用 `nextCursor` |
| `local` | 壳内置（Library：history / favorites / later） | 让插件把本机三栏编进自己的首页顺序 |

关键决定：**不通过 JSON 直接发 HTTP**。所有网络行为在插件 dex 中实现（`ContentProvider` 等接口就是干这个的），manifest 只声明"这一栏目要哪类数据、带什么参数"。协议变更改 dex，界面改 json，互不牵连。

### 3.3 与现有机制的兼容关系

| 现有机制 | 在新协议中的位置 |
| --- | --- |
| `ShellLayouts` 内置出厂布局 | 无 manifest 插件的兜底；manifest 存在时被替换 |
| `ShellEntryOverride`（title/order/visible） | 继续作为第 2/3 层用户覆盖，优先级高于 manifest |
| `PageDescriptor.MOUNT_*` | 被吸收：manifest 的 navigation[].mount 等价且更强（可整树定义）；SPI 常量保留兼容 |
| `CatalogTabProvider` / `RecommendTabDescriptor` | 动态 tab 仍是运行时数据；manifest 可静态声明 tab 或用 `source.type:"catalog_tabs"` 引用动态结果 |
| `PlatformSettingsProvider` | 设置分组不变；manifest.settings 只做页签归属/排序的编排 |
| `PlatformCapabilities` | 变成 `visibleWhen.capability` 的取值来源 |
| `PageBlock` 六种区块 + `PageAction` 六种动作 | 原样复用，`plugin` source 的产出就是它 |

## 四、Schema v1 完整规范（含红果示例）

### 4.1 顶层

```jsonc
{
  "schemaVersion": 1,          // 必填；宿主支持 1，>支持值拒绝装载
  "minHost": "1.2.0",          // 可选；低于此宿主版本时忽略 manifest（回退内置）
  "platform": "hongguo",       // 必填；必须与 plugin.json.id 一致，否则拒绝
  "theme": { "accent": "#00AE83" },
  "navigation": [ … ],         // 见 4.2
  "home": { … },               // 见 4.5
  "detail": { … },             // 见 4.6
  "player": { … },             // 见 4.7
  "profile": { … },            // 见 4.8
  "settings": { … }            // 见 4.9
}
```

### 4.2 navigation（导航页）

```jsonc
"navigation": [
  {
    "key": "recommend",            // 稳定键：内建页用内建键（recommend/category/rank/search/settings/profile），
                                   // 插件新页用 "plugin:<pageId>"；key 改名会丢焦点记忆，禁止乱改
    "title": "推荐",               // 覆盖内建标题；新页是标题本体
    "icon": "star",                // 内建图标名或插件提供的 glyph 名
    "order": 0,
    "visible": true,
    "visibleWhen": { "capability": "recommend" },
    "forms": ["tv", "phone_portrait", "phone_landscape"],   // 缺省全端
    "tabs": [                      // 内建页可声明 tabs（category/recommend 已有动态 tab，静态声明可覆盖顺序/增删）
      { "key": "hot", "title": "精选", "order": 0,
        "source": { "type": "recommend", "params": { "tab": "hot" } } },
      { "key": "kids", "title": "少儿", "order": 1,
        "source": { "type": "recommend", "params": { "tab": "kids" } } },
      { "key": "topics", "title": "专题", "order": 2,
        "source": { "type": "plugin", "pageId": "topic_wall" } }   // 动态/静态 tab 可混排
    ],
    "sections": [ … ]              // 无 tab 的页面直接给 sections（见 4.3）
  },
  {
    "key": "plugin:topic_page",    // 插件全新挂载页
    "title": "专题",
    "icon": "topic",
    "mount": "nav_tab",            // nav_tab：进导航栏；mine_shortcut：进"我的"快捷行（默认）
    "order": 2,
    "sections": [ { "type": "plugin", "source": { "type": "plugin", "pageId": "topic_page" } } ]
  }
]
```

规则：
- `visible:false` + 锁定项（settings/profile 入口）→ 锁定项忽略 visible（防止用户失去设置入口），title/order 仍生效。
- `tabs` 与 `sections` 二选一：有 tabs 的页面（如分类）按 tab 切换加载；无 tabs 的页面按 sections 顺序渲染。
- tab 键同样必须稳定（焦点/进度记忆）。

### 4.3 sections（栏目）

```jsonc
"sections": [
  {
    "id": "home_banner",           // 稳定 id：缓存键 + 焦点记忆前缀
    "type": "banner",              // rail | grid | banner | chips | filters | text_card | action_row | paging_list
    "title": "本周上新",
    "columns": 3,                  // grid 有效；0=按端默认
    "source": { "type": "home", "params": { "shelfId": "hot" } },
    "paging": { "param": "page", "pageSize": 20, "loadMore": "auto" },   // auto | manual | none
    "cache": { "ttlSec": 300 },    // 覆盖该栏目内容缓存时长
    "cardStyle": { "badge": true, "heat": true, "episodeCount": true }, // 卡片角标开关
    "visibleWhen": { "capability": "home" }
  },
  {
    "id": "local_history",
    "type": "rail",
    "title": "继续观看",
    "source": { "type": "local", "params": { "column": "history" } }    // 本机三栏编进插件首页
  }
]
```

### 4.4 visibleWhen（显隐条件）

```jsonc
"visibleWhen": {
  "allOf": [
    { "capability": "search" },                       // 平台声明了该能力
    { "setting": "recommend.horizontal", "equals": false },   // 平台设置项当前值
    { "mode": "single" },                             // SourceMode.SINGLE 才显示（ALL 聚合模式另有含义）
    { "form": "tv" }
  ]
}
// anyOf / not 同理；条件求值失败一律按 true（宁可多显示，不静默吞内容）
```

### 4.5 home（首页编排）

```jsonc
"home": {
  "localColumns": ["history", "favorites", "later"],   // 本机三栏的顺序/取舍（空数组=隐藏全部）
  "shelves": [                                          // 插件剧架的编排（覆盖 HomeFeed 返回顺序）
    { "ref": "home_banner", "order": 0 },               // 引用 navigation 里某页的 section id，或直接内联 sections
    { "source": { "type": "home" }, "order": 1 }        // 不带 shelfId = HomeFeed 全部剩余剧架按返回序
  ]
}
```

### 4.6 detail（详情页）

```jsonc
"detail": {
  "modules": [                          // 内建模块顺序/显隐（DetailModules 现有键）
    { "key": "episodes", "visible": true, "order": 0 },
    { "key": "related",   "visible": true, "order": 1 },
    { "key": "author",    "visible": false }
  ],
  "extensions": {                       // 插件扩展区块的编排（DetailExtensionProvider 产出之后插入）
    "position": "after_episodes",       // before_title | after_episodes | bottom
    "source": { "type": "plugin", "pageId": "detail_ext" }
  }
}
```

### 4.7 player（播放页）

```jsonc
"player": {
  "menuExtras": [                       // 播放页菜单附加项（填 5.4 缺口）
    { "title": "切换音轨", "action": { "type": "run_command", "targetId": "audio_track" } },
    { "title": "平台画质说明", "action": { "type": "open_url", "targetId": "https://…" } }
  ],
  "infoChips": [                        // 播放信息条附加 chip（可选，v2 再挂数据源）
    { "title": "会员免广告", "icon": "vip" }
  ]
}
```

### 4.8 profile / 4.9 settings

```jsonc
"profile": {
  "shortcuts": [
    { "key": "plugin:topic_page", "title": "专题", "order": 0 },     // 引用 navigation 里的插件页
    { "key": "builtin:import",    "title": "导入账号", "order": 1 }  // 内建动作入口
  ]
},
"settings": {
  "groups": [
    { "ref": "content",  "page": "content", "order": 0 },   // 引用 PlatformSettingsProvider 分组 id
    { "ref": "system",   "page": "system",  "order": 1 }
  ]
}
```

## 五、宿主侧运行时管线

```
.hgtvc（zip）: plugin.json + classes.dex + plugin.sig + layout.json（新增成员）
   │  PluginStore.install() 解包时读取 layout.json（≤256KB、UTF-8）
   ▼
content-host: PluginManifest 增加 layoutPath 字段；装载期做 schema 级校验（大小/深度/必填/类型）
   │  校验失败 → 不让 manifest 生效（插件内容功能不受影响），写日志
   ▼
shared: ShellLayoutManifestLoader
   │  parse(platformId, json) → 不可变模型 ManifestModel（nav/tab/section/source/condition）
   │  ── 失败 → 读上次良好缓存（prefs 落 lastGoodLayout:<platformId>）→ 再失败 → 内置布局
   ▼
shared: ShellLayoutComposer（新增，编排入口）
   │  1) 有 manifest：导航树 = manifest.navigation（含插件新页）
   │     无 manifest：导航树 = ShellLayouts.base(form)（现状不变）
   │  2) 叠加用户全局层、形态层（ShellEntryOverride，title/order/visible，优先级最高）
   │  3) 逐 section 求 visibleWhen（capability ← PlatformDescriptor；setting ← PluginSettingsStore SPI；mode ← SourceMode；form）
   │  4) 产出 RenderTree（页面→tab→section 列表）
   ▼
shared: ManifestSectionLoader（数据绑定）
   │  typed source → ContentGateway.home/catalog/...（现成方法，参数从 JSON 来）
   │  plugin source → PluginPageCoordinator.loadPage(pageId, formFactor, cursor, params) → PluginBlockSpec
   │  local source → Library 三栏
   │  分页：paging.param 注入 cursor/page；loadMore 决定自动/手动
   ▼
feature-shell: TV / 手机渲染器
      复用现有区块渲染（TvPluginPageRenderer / PhonePageBlockRenderer / 剧架渲染）
      动作派发走 PluginPageCoordinator.executeAction（现成）
```

**热更新路径**：layout.json 在插件包里 → 插件包更新 = 布局更新，`stagedUpdate` 下次启动生效（现成机制）。Debug 构建 Settings 增加"重载布局"动作：重读当前插件目录的 layout.json 并重建 RenderTree，真机调试不重启。

## 六、代码改动点（接口草图）

### 6.1 content-api（1 个接口 + 0 个新类型）

```java
// LayoutManifestProvider.java —— ContentPlugin 的可选扩展接口
public interface LayoutManifestProvider {
    /** 返回 layout.json 原文；壳负责解析与校验。null/异常 = 无清单。 */
    String layoutManifestJson() throws ContentException;
}
```

说明：manifest 随 dex 走（`HongguoPlugin.layoutManifestJson()` 读 dex 内 assets 或类路径资源），同时 .hgtvc 包里的 layout.json 由宿主直接读取（两者内容一致，包内副本用于宿主预校验与 DexClassLoader 失败时的降级）。**不往 content-api 塞模型类**——纯 Java SPI 保持薄，解析在壳（org.json 已在宿主可用）。

### 6.2 content-host

```kotlin
// PluginManifest 增加字段
val layoutPath: String?,   // 包内 layout.json 相对路径；缺省探测 "layout.json"

// PluginStore.install() 解包时校验 layout.json（存在时）：
//   ≤256KB、UTF-8、JSONObject 可解析、schemaVersion 支持、platform == manifest.id
```

### 6.3 shared（新增三个类，全部有单测）

```kotlin
// ShellLayoutManifestLoader.kt —— JSON → ManifestModel（宽容解析：坏项只丢该项）
// ShellLayoutComposer.kt       —— manifest + 用户层 + 形态层 → RenderTree；visibleWhen 求值
// ManifestSectionLoader.kt     —— source → 数据（typed 直调 / plugin 走 Coordinator / local 走 Library）
```

### 6.4 feature-shell（改造点最小化）

- TV `TvNavigation`：导航列表改为 `ShellLayoutComposer` 产出（manifest 存在时），点击 plugin 页走现成 `ShellRoute.PluginPage`。
- 手机 `PhoneNavigator` 同理。
- TV/手机首页：`home` 编排替换现有"本地三栏后追加插件剧架"的固定逻辑；无 manifest 时行为与现状逐字节一致（回归测试钉住）。
- 分类/推荐页：tab 条数据源改为 manifest 声明优先、Provider 动态结果兜底合并。
- 播放页菜单：末尾追加 `player.menuExtras`（`D3` 缺口顺带补齐）。
- 设置页：`renderMountedPanels` 的分组顺序按 manifest.settings 编排（缺省现状）。

## 七、合并语义与优先级（要被单测钉死的规则）

1. **导航树来源**：manifest 存在 → manifest.navigation 定义页面集合；manifest 不存在 → 内置。不存在"混搭一半"的中间态（避免一半来自清单一半来自内置导致顺序不可预期）。
2. **用户覆盖**：title/order/visible 按现有 `ShellEntryOverride` 叠加在 manifest 之上（manifest 是第 1 层，用户全局第 2 层，形态第 3 层）。
3. **锁定项**：`settings`（TV）/`mine`（手机）入口 visible=false 无效；title/order 有效。
4. **插件新页卸载**：插件卸载 → 其 navigation 树整体消失 → 回退内置布局（无需迁移用户数据；用户对内建页的覆盖仍在）。
5. **条件求值失败按 true**：宁可多显示，不静默吞内容；日志记录求值异常。
6. **section id 冲突**：同页内重复 id → 后者忽略 + 日志（稳定 id 是焦点/缓存键，冲突即坏数据）。

## 八、校验、安全与版本

| 项 | 规则 |
| --- | --- |
| 大小 | layout.json ≤ 256KB；超出拒绝生效（内容功能不受影响） |
| 深度 | JSON 嵌套 ≤ 12 层 |
| 结构 | navigation[].key 必填且匹配 `[a-z0-9:._-]{1,64}`；`plugin:` 前缀键必须在 PluginPageProvider.pages() 里声明过 |
| 引用完整性 | settings.groups[].ref / profile.shortcuts[].key 指向不存在的对象 → 该项忽略 + 日志 |
| 执行安全 | JSON 不承载任何表达式/脚本/URL 模板拼接逻辑；`open_url` 动作宿主按白名单 scheme（http/https）处理 |
 | 版本 | `schemaVersion` 高于宿主支持 → 忽略 manifest 并提示"插件需要更新的壳"；`minHost` 不满足 → 同上 |
| 降级链 | 解析失败 → lastGood 缓存 → 内置布局；三级全链路单测覆盖 |

## 九、迁移计划（M1–M6，每条一个提交）

| 阶段 | 提交 | 内容 | 验证 |
| --- | --- | --- | --- |
| M1 | `feat(spi): add LayoutManifestProvider` | content-api 接口；content-host 解包校验 + PluginManifest.layoutPath；PluginPageCoordinatorTest 扩展 | host 校验单测（大小/深度/版本/platform 一致性） |
| M2 | `feat(shared): shell layout manifest loader` | ShellLayoutManifestLoader + ManifestModel + lastGood 缓存；宽容解析单测（坏项丢弃/整段坏 JSON 回退/三级降级链） | 解析器全路径单测 |
| M3 | `feat(shared): shell layout composer` | RenderTree 编排 + 三层合并 + visibleWhen + 锁定项规则 | 合并优先级矩阵单测（manifest×用户×形态×锁定） |
| M4 | `feat(shell): manifest-driven TV navigation` | TvNavigation/PhoneNavigator 接 Composer；无 manifest 回归 = 现状逐字节一致 | 无 manifest 回归测试 + 真机导航 |
| M5 | `feat(shell): manifest-driven home & tabs` | home 编排（本地三栏 + 插件栏混合）、分类/推荐 tab 声明、ManifestSectionLoader（typed + plugin + local + 分页） | 分页/缓存/焦点记忆；真机首页与分类 |
| M6 | `feat(hongguo-plugin): ship layout.json` | hongguo 交付首份清单（复刻当前线上布局为 parity 基线，再增量加一个 plugin 专题页）；huangguo 跟进最小清单 | parity 测试（manifest 布局 == 现状布局逐项比对）+ 热修演练：改 layout.json 重打包替换，不装 APK，导航变化生效 |

## 十、测试计划（新增测试类）

| 测试类 | 覆盖 |
| --- | --- |
| `ShellLayoutManifestLoaderTest` | 正常解析、坏项丢弃、超大拒绝、超深拒绝、版本拒绝、platform 不一致拒绝 |
| `ShellLayoutComposerTest` | 三层优先级矩阵、锁定项 visible 忽略、插件页卸载回退、条件求值失败按 true、section id 冲突 |
| `ManifestSectionLoaderTest` | typed 各源参数透传、plugin 走 Coordinator、local 三栏、分页 cursor/page 注入、缓存 ttl |
| `TvNavigationManifestTest` | 无 manifest 回归基线；manifest 后插件 tab 插入 order 位置 |
| `HongguoLayoutParityTest` | M6 parity：manifest 布局与现状内置布局逐项相等（首版红线） |

## 十一、风险与对策

1. **清单表达力不足的长尾**：一切塞不进 typed source 的内容走 `plugin` source（PageSchema 区块），表达力下限是现有挂载页能力，协议不会成为天花板。
2. **manifest 过度膨胀**：254KB 上限 + "结构进 json、逻辑进 dex"的纪律；TVBox 式"配置里塞 JS/端点"明确不做。
3. **双份来源不一致**（dex assets 的 manifest vs 包内 layout.json）：宿主以包内 layout.json 为准（安装期已校验），dex 版本仅作运行时兜底；两者由构建脚本从同一源文件生成，不一致即构建失败（build.sh 自检）。
4. **多源（ALL）模式**：manifest 只定义"本平台的树"；ALL 聚合页（搜索/首页合并）编排权仍在壳，平台树作为聚合项注入——v1 不做跨平台树的合并协议，避免组合爆炸。
5. **焦点/进度记忆**：key 与 section id 稳定性写进协议约束（`[a-z0-9:._-]`），文档明确"改 key 丢记忆"。
