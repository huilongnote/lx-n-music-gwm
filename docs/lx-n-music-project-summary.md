# LX-N Music 车机适配版（GWM 车机）改动全量总结

> 整理时间：2026-12-28　｜　基线：`souvenp/lx-netease-music-mobile` v1.8.88（commit `2048457`）
> 当前最终产物：`lx-netease-music-mobile-v1.8.88-arm64-v8a.apk`（build15，实车已确认可用，见 GitHub Releases）
> 适用范围：长城 GWM 车机（Android 11 / arm64-v8a / 1920×1080），以及普通安卓手机上的通用改进（通知栏歌词、状态栏歌词）
> 源码位置：本仓库根目录（Android 原生在 `android/app`，JS/TS 在 `src`）

## 目录

- [0. 一页概览](#0-一页概览)
- [1. 需求演进与版本时间线（build1 → build15）](#1-需求演进与版本时间线build1--build15)
- [2. 改动总览（相对上游 2048457）](#2-改动总览相对上游-2048457)
- [3. 对原本代码改了什么（逐块）](#3-对原本代码改了什么逐块)
- [4. 用到了哪些车机接口（协议清单）](#4-用到了哪些车机接口协议清单)
- [5. 源码位置与文件清单](#5-源码位置与文件清单)
- [6. 原理串讲（一条播放从开始到显示）](#6-原理串讲一条播放从开始到显示)
- [7. 效果（build15 实车确认）](#7-效果build15-实车确认)
- [8. 已知事项/注意点](#8-已知事项注意点)

---

## 0. 一页概览

- 这是一款用 React Native 写的第三方网易云音乐播放器（LX-N Music）。原版在 GWM 车机上「媒体卡片/仪表/胶囊显示未在播放、无歌词、方向盘按键无效」，因此在原仓库上做了一层**车机适配**。
- 最终方案由四块组成：
  1. **伪装成酷狗车机版**（`applicationId = com.kugou.android.auto`、服务组件 `com.kugou.framework.player.MediaService`、`MediaSession` tag/rootId `Kugou_Media`、应用级 `media.*` 元数据），让 GWM 媒体中心把本应用当作已知媒体源接入；
  2. **GWM 私有媒体协议桥 `GwmMediaService`**：既向车机发 GWM 私有 session 事件（`METADATA_CHANGED` 含内嵌歌词、`PLAYBACK_STATE`、`POSITION_CHANGED_EVENT`、`PLAYER_ACTIVE_EVENT`），也写标准 `MediaMetadataCompat / PlaybackStateCompat`（供 `com.gwm.app.media.union` 聚合器读取），并接收车机下发的 `CONTROLLER_COMMAND_MEDIA_*` 命令（含方向盘 `CONTROLLER_COMMAND_MEDIA_KEY_EVENT`）；
  3. **原生歌词引擎**：JS 只在歌曲/歌词变化时下一次整首歌词，之后由服务里 250ms 的原生定时器按播放进度推算当前歌词行并刷新标题与 GWM JSON，**即使 RN 的 JS 线程被车机后台冻结，仪表盘/胶囊/卡片的歌词也会继续走**；车机控制命令若 JS 未响应，450ms 后原生通过 `MusicBinder → ExoPlayback` 反射兜底播放/暂停/拖动；
  4. **主动唤醒 union 聚合器**：发 `PACKAGE_METADATA_CHANGED` 广播 + `startService(UnionControlService / MediaWidgetService)`，让不常驻的「多媒体播放器」重新扫描并订阅本应用的会话。
- 另外顺带做了两项通用功能：**通知栏播放卡片歌词**（含通知权限引导）、**状态栏悬浮歌词**（`WindowManager` 叠加层），以及默认简体中文、只打包 arm64-v8a。
- 最终效果（build15 实车确认）：仪表盘/胶囊/首页媒体卡片显示封面、歌词行（主标题）、`歌名 - 歌手`（副标题）、播放进度；方控（方向盘）播放/暂停/上一曲/下一曲/快退快进可用；后台运行一段时间歌词仍持续滚动。

---

## 1. 需求演进与版本时间线（build1 → build15）

> 早期所有包共用 `versionName 1.8.88`；最终产物 versionCode 因 ABI 拆分为 `70*1000+3 = 70003`（arm64-v8a）。

| 阶段 | 内容 | 结果 |
|---|---|---|
| build1~3 | 通用改进：状态栏悬浮歌词、通知栏播放卡片歌词、通知权限引导弹窗、三语文案、通知补丁 | 手机端可编译出包；中途发现目标其实是车机 |
| build4 | 新增 `GwmMediaService` + `gwmMedia` JS 桥，发 GWM 私有事件 | 实车仍显示「未在播放」 |
| build5 | 补标准 `MediaMetadataCompat` + `PlaybackState` + `setActive`，同时保留 GWM 私有事件 | 实车仍不识别 |
| build6 | 猜测车机按包名识别媒体源 → **伪装酷狗车机版**（包名、组件、tag、meta 全改） | 实车能显示并可控制 |
| build7 | 反编译 union 后发现 `support_minibar=1` 白名单机制，误以为无需伪装 → **全部回退伪装**，保留 `support_minibar=1` | 实车不识别（union 只在启动时扫描白名单） |
| build8 | 加 `CarMediaAdapter`：广播 `PACKAGE_METADATA_CHANGED` + 拉起 `UnionControlService`；原包名 + `support_minibar=1` | 实车仍不识别（非伪装路径走不通） |
| build9/10 | **恢复酷狗伪装** + 默认中文 + 加入静默拉起 union 逻辑；build9 只编译，build10 发布 | 实车识别且可控；发现背景歌词/方控问题 |
| build11 | 主副标题互换（有歌词行时固定 `title=歌词行`、`artist=歌名 - 歌手`，不再依赖“蓝牙歌词”开关持久化值）；`launchUi` 改为**静默拉起**（不弹 `PlayerCardActivity`） | 实车胶囊/仪表显示正确 |
| build12 | 原生歌词引擎（后台 JS 冻结仍滚动）+ 方控原生兜底 + 尝试去掉车机封面（网易云角标） | 歌词后台不断、方控部分生效 |
| build13 | **恢复车机封面** + 新增 `MediaButtonReceiver`（`MEDIA_BUTTON` 广播，priority 2147483647）与 `setMediaButtonReceiver`、`onMediaButtonEvent` | 方控仍无效，但研究清楚广播通道未被使用 |
| build14 | 临时诊断 Toast（`diag()`）+ Log，确认按键到底走到哪一步 | 实车弹窗显示 `会话命令: CONTROLLER_COMMAND_MEDIA_KEY_EVENT` |
| **build15** | 按网易云车机版 `MediaKeyEventConverter` 实现 `CONTROLLER_COMMAND_MEDIA_KEY_EVENT`（`BUNDLE_KEY_CODE/ACTION/REPEAT_COUNT`），`diag` 去掉 Toast 只留 log | **实车确认「功能正常了」** |

> 反编译参考位置（未纳入仓库）：`ref/netease`（车机网易云，KEY_EVENT 命令与 GWM 协议来源）、`ref/kugou`（酷狗车机版组件名与 meta）、`ref/multimedia`（`mp.apk` 多媒体聚合器 union）、`ref/btmusic`（原厂蓝牙音乐）。构建日志（未纳入仓库）：`gradle-build*.log`。

---

## 2. 改动总览（相对上游 `2048457`）

- Git 统计（相对上游 `2048457`）：**26 个已跟踪文件被修改**（+407 / -116 行，不含新文件）；**新增原生文件 9 个、新增 JS/TS 文件 8 个、新增补丁脚本 1 个**。
- 说明：原开发工作区里的 `android/carhome/`、`android/cartest/`（five 桌面 / 车控测试）与 `gradle-build*.log` 属于同工作区其它产物，不计入 LX-N，本仓库未包含；`android/settings.gradle` 中对应的 `include ':carhome'`、`include ':cartest'` 也已还原为上游原样。
- 第三方库补丁：新增 `patchNotification.cjs`，并把 `node patchNotification.cjs` 加到 `package.json` 的 `postinstall`（原有的 `patchMediaLayout.js`、`patchRnFetchBlob.cjs`、`patchPlaybackWakeLock.cjs` 是上游自带，未改）。
- 完整文件清单见 §5。

---

## 3. 对原本代码改了什么（逐块）

### 3.1 构建与打包
- `android/app/build.gradle`
  - `applicationId`：`com.lxnetease.music.mobile` → **`com.kugou.android.auto`**（伪装酷狗车机版）。
  - `splits.abi.universalApk`：`true` → **`false`**（只出 `arm64-v8a` 单包）。
  - 新增依赖：`androidx.media:media:1.7.0`（MediaBrowserServiceCompat / MediaSessionCompat）、`com.github.bumptech.glide:glide:4.15.1`（车机会话封面解码，复用 track-player 已有版本，避免新增下载）。
- `android/gradle.properties`：`reactNativeArchitectures=arm64-v8a`（原为四 ABI 全编）。
- `android/settings.gradle`：原工作区曾追加 `include ':carhome'`、`include ':cartest'`（同工作区的 five 桌面与车控测试模块，**不属于 LX-N**）；本仓库已剔除这两个模块，该文件保持上游原样。
- `android/app/proguard-rules.pro`：新增 keep 规则，保留 `MusicBinder / MusicService / ExoPlayback` 及其子类（原生反射控制用）。
- `package.json`：`postinstall` 追加 `node patchNotification.cjs`。

### 3.2 `AndroidManifest.xml`
- 新增 `<queries><package android:name="com.gwm.app.media.union" /></queries>`（Android 11 包可见性）。
- 新增权限：`POST_NOTIFICATIONS`（Android 13+ 通知）、`FOREGROUND_SERVICE_MEDIA_PLAYBACK`（Android 14+ 媒体前台服务）。
- `<application>` 元数据：
  - `support_minibar=1`（union 第三方白名单入口；实测单独用它不生效，最终靠酷狗伪装，保留作备用）；
  - 酷狗车机版同款 `MediaSessionServiceName=com.kugou.framework.player.MediaService`、`MediaControllerTag=Kugou_Media`、`media.type=music:酷狗音乐,KUGOU_MUSIC,酷狗`、`media.command=…`、`media.package=com.kugou.android.auto`、`media.service=com.kugou.framework.player.MediaService`、`media.music/audio/radio=@mipmap/ic_launcher`。
- `MainActivity` 增加车机/小窗元数据：`windowingMode=split|freeform|fullscreen`、`decorTransition=true`、`distractionOptimized=true`。
- 合并 TrackPlayer 的 `MusicService` 并标记 `foregroundServiceType="mediaPlayback"`。
- 新增**伪装媒体服务**：`com.kugou.framework.player.MediaService`（`exported=true`），双重 intent-filter：
  - `android.media.browse.MediaBrowserService`
  - `com.gwm.app.media.action.session` + category `com.gwm.app.media.server`
  - 元数据：`mediaType=16`、`mediaMark=audio`、`mediaAttr=all`、`defaultSourceGroup=1`、`channelType=2`。
  - `mediaType` 是 union 媒体源槽位编号（`MediaTypes`：16=KUGOU、19=NETEASE_MUSIC、17=QQ_MUSIC…），早期照搬网易云车机版写成 19，会占掉网易云的槽位，车机仪表盘/胶囊因此把它显示成网易云音乐；改为 16（酷狗）后即显示为酷狗源。
- 新增静态广播接收器 `com.lxnetease.music.mobile.gwm.MediaButtonReceiver`：`MEDIA_BUTTON`，`priority=2147483647`，`exported=true`。

### 3.3 原生入口
- `MainActivity.java`
  - `onCreate`：请求 `POST_NOTIFICATIONS`（Android 13+），并调用 `CarMediaAdapter.ensure(this)`。
  - `onResume`：再次 `CarMediaAdapter.ensure(this)`（回到应用时确认 union 能识别会话）。
- `MainApplication.java`
  - 注册两个新 ReactPackage：`CarMediaPackage`、`GwmMediaPackage`。
  - 应用启动时 `GwmMediaService.start(this)`（提前创建媒体会话服务，不等 JS）。

### 3.4 状态栏悬浮歌词（通用改进）
- 新增 `lyric/StatusBarLyricView.java`（188 行）：用 `WindowManager` 叠加层在状态栏区域绘制一个 `TextView` 歌词条（默认 13sp 白字、半透明黑底圆角），支持显示/更新/销毁。
- `Lyric.java`（改）：持有 `StatusBarLyricView statusBarLyricView` 与 `isShowStatusBarLyric`；`showStatusBarLyric(Bundle, Promise)` / `hideStatusBarLyric()`；歌词行更新时同步刷新状态栏歌词；显示状态栏歌词时**不因不可见而暂停歌词播放**（`isDisableAutoPause`、`pausePlayer` 均加判断）。
- `LyricModule.java`（改）：暴露 React 方法 `showStatusBarLyric(ReadableMap, Promise)`、`hideStatusBarLyric(Promise)`。
- JS：`utils/nativeModules/lyricDesktop.ts` 新增 `showStatusBarLyricView/hideStatusBarLyricView`；`core/desktopLyric.ts` 新增 `showStatusBarLyric/hideStatusBarLyric` 并把「把当前歌词+进度推给原生」抽成 `pushLyricToNative()`（桌面歌词/远程歌词/状态栏歌词共用）；新增设置组件 `components/StatusBarLyricEnable.tsx`（申请悬浮窗权限 + 弹窗引导）与 `settings/Player/IsShowStatusBarLyric.tsx`；`defaultSetting` 增加 `statusBarLyric.enable=false`；`types/app_setting.d.ts` 增加类型；`core/init/player/lyric.ts` 启动时按设置恢复状态栏歌词。

### 3.5 通知栏播放卡片歌词 + 通知权限引导
- `src/plugins/player/playList.ts`（改，核心）：
  - 新增 `notificationLyric = { line, musicId }` 状态；
  - 新增 `getNowPlayingDisplay(mInfo, isPlaying)`：统一计算各处的显示文案——**有当前歌词行时 `title=歌词行`、`artist=歌名 - 歌手`（歌名已含歌手则不重复）**，否则 `title=歌名、artist=歌手`；
  - `updateMetaInfo` 不再接收 `lyric` 参数，改用 `getNowPlayingDisplay` 同时刷新 `TrackPlayer.updateNowPlayingMetadata`、`updateNowPlayingTitles` 与桌面小组件；
  - 新增 `setNotificationLyricLine(line)`（歌词行变化→发 `notificationLyricUpdated` 事件并按需刷新通知）、`refreshNotificationNowPlaying()`、`clearNotificationLyricLine()`；`updateMetaData` 去掉 `lyric` 参数。
- `src/core/init/player/lyric.ts`（改）：删除原来的 `updateRemoteLyric` 与 `updateNowPlayingTitles` 直接调用，改为监听原生歌词行 → `setNotificationLyricLine(text)`；按 `needLyricLineEvents()` 决定是否 `showRemoteLyric(true)`（蓝牙歌词/通知栏歌词任一开启就需要歌词行事件）。
- 新增 `src/core/player/lyricNotify.ts`：`needLyricLineEvents()`、`syncLyricLineEvents()`（开关切换时同步原生并立即刷新通知）。
- `src/event/appEvent.ts`（改）：新增 `notificationLyricUpdated()` 事件（`app_event` emit `notificationLyricUpdated`）。
- `src/core/player/player.ts`（改）：播放初始化前由旧的 `checkNotificationPermission()` 改为 `ensureNotificationEnabled()`。
- 新增 `src/core/player/notificationPermission.ts`（67 行）：`ensureNotificationEnabled(forceTip)` 检查系统通知是否开启，未开启时弹三语引导弹窗并跳系统通知设置；开启后立即 `refreshNotificationNowPlaying()`；同会话只提示一次。
- 设置 UI：新增 `IsShowNotificationLyric.tsx`、`IsShowStatusBarLyric.tsx`，并在 `settings/Player/index.tsx` 中挂载；`IsShowBluetoothLyric.tsx` 简化为切开关 + `syncLyricLineEvents()`。
- `src/config/defaultSetting.ts`：`player.isShowBluetoothLyric` 默认 `false→true`；新增 `player.isShowNotificationLyric=true`、`statusBarLyric.enable=false`；`common.langId` 默认 `null→'zh_cn'`。
- `src/core/init/i18n.ts`：默认语言强制简体中文，仅设备语言为 `zh_tw` 时跟随繁体（原逻辑是跟随系统语言、不支持则英文）。
- `src/lang/{zh-cn,zh-tw,en-us}.json`：新增通知权限弹窗、通知栏歌词、状态栏歌词等 6 条文案。
- `node_modules` 补丁 `patchNotification.cjs`（安装依赖后 `postinstall` 自动执行，带标记 `LXN notification v2`，可重复执行）修改 track-player 的 5 个文件：
  - `service/Utils.java`：通知渠道改 `IMPORTANCE_LOW`、无声音无振动、渠道名用应用名、锁屏可见；
  - `service/metadata/MetadataManager.java`：保留媒体按键/控制 flags、设置 `sessionActivity`（点击通知回应用）、同步展示字段、`updateNowPlayingTitles` 同步刷新通知内容；
  - `service/MusicBinder.java`：先 `setActive` 再更新元数据，避免通知被移除；
  - `service/MusicService.java`：Android 14+ 以 `mediaPlayback` 类型启动前台服务、异常降级、占位通知显示应用名、服务重启不重建 `MusicManager`；
  - track-player 自身 `AndroidManifest.xml`。

### 3.6 车机适配 JS 侧（`gwmMedia.ts` / `carMedia.ts`）
- 新增 `src/core/player/gwmMedia.ts`（296 行）：
  - `parseLrc` 把 LRC 解析为 `[{time(ms), text}]`；
  - `buildMetadataPayload()` 生成 GWM `GwmMetadata` JSON（详见 §4.2），其中 `extras.lrcInfo` 携带整首歌 `items` 与 `music` 信息；标题/副标题复用 `getNowPlayingDisplay`；
  - 订阅 `app_event`：`play/pause/stop/error/playerWaiting/musicToggled/lyricUpdated/notificationLyricUpdated/picUpdated/setProgress` → 调 `publishGwmMetadata / publishGwmPlaybackState / publishGwmPosition / publishGwmActive`；播放中每 1s 上报位置；元数据用 200ms/50ms 防抖；
  - 监听原生命令 `onGwmMediaCommand`：`play/pause/toggle/next/prev/stop/seek` → 调播放器对应函数；
  - 初始化（`initGwmMedia`）在 `core/init/player/index.ts` 末尾调用；同时调用 `ensureCarMediaCenter()`。
- 新增 `src/utils/nativeModules/gwmMedia.ts`：`startGwmMedia / publishGwmMetadata / publishGwmPlaybackState / publishGwmPosition / publishGwmActive / onGwmMediaCommand`（`DeviceEventEmitter` 监听 `LxnGwmMediaCommand`）。
- 新增 `src/utils/nativeModules/carMedia.ts`：`ensureCarMediaCenter()`（→ native `ensureMediaCenter`）、`ensureCarMediaCenterAggressive()`（→ 实际是 `launchMediaCenter`，即静默唤醒 `wakeSilently`）、`ensureCarMediaCenterWithRetry()`（立即 + 1s + 3s 再 ensure，1.5s 时 `wakeSilently`）。
- `src/core/init/player/player.ts`：`setPlayStatus()` 里每次开始播放调用 `ensureCarMediaCenterWithRetry()`。
- `src/config/constant.ts`：`APP_PROVIDER_NAME` 改为 `com.kugou.android.auto.provider`（与伪装包名一致）。

### 3.7 原生车机适配（新增类）
| 文件（均在 `android/app/src/main/java/`） | 行数 | 作用 |
|---|---|---|
| `com/kugou/framework/player/MediaService.java` | 14 | 空子类 `extends GwmMediaService`，占住酷狗车机版的组件名，便于媒体中心按组件名连接 |
| `com/lxnetease/music/mobile/gwm/GwmMediaService.java` | 1256 | **核心**：`MediaBrowserServiceCompat`；创建并维护 `MediaSessionCompat`；发/收 GWM 私有事件与命令；标准 MediaSession 元数据/状态/封面上传；原生歌词引擎与位置定时器；方控命令/媒体键处理；原生兜底控制 `ExoPlayback` |
| `.../gwm/GwmMediaModule.java` | 82 | RN 原生模块 `GwmMediaModule`：`start / publishMetadata / publishPlaybackState / publishPosition / publishActive`；向 JS 派发 `LxnGwmMediaCommand`（`dispatchCommand` 静态方法） |
| `.../gwm/GwmMediaPackage.java` | 25 | RN 包注册 |
| `.../gwm/MediaButtonReceiver.java` | 30 | 静态 `MEDIA_BUTTON` 广播接收器，转给 `GwmMediaService.handleMediaButtonKey()` |
| `.../carmedia/CarMediaAdapter.java` | 170 | union 唤醒/白名单刷新：`ensure()`、`wakeSilently()`、`notifyMetadataChanged()`、`ensureUnionService()`、`bindUnionService()` |
| `.../carmedia/CarMediaModule.java` | 42 | RN 原生模块 `CarMediaModule`：`ensureMediaCenter()`、`launchMediaCenter()`（静默） |
| `.../carmedia/CarMediaPackage.java` | 22 | RN 包注册 |

---

## 4. 用到了哪些车机接口（协议清单）

### 4.1 伪装与识别层
| 接口/标识 | 值 | 用途 |
|---|---|---|
| 应用包名 | `com.kugou.android.auto` | 伪装成酷狗车机版（需先卸载真实酷狗） |
| 媒体服务组件 | `com.kugou.framework.player.MediaService` | 伪装组件名；继承自 `GwmMediaService` |
| 服务 action | `android.media.browse.MediaBrowserService`；`com.gwm.app.media.action.session` + category `com.gwm.app.media.server` | 同时满足标准 MediaBrowser 与 GWM 私有协议 |
| 服务 meta-data | `mediaType=16`（KUGOU；勿用 19，那是 NETEASE_MUSIC 的槽位）、`mediaMark=audio`、`mediaAttr=all`、`defaultSourceGroup=1`、`channelType=2` | 参照网易云车机版的服务元数据；`mediaType` 决定在 union 中占用哪个媒体源槽位（`MediaServiceKit` 以 `mediaType` 为 key） |
| 应用 meta-data | `MediaSessionServiceName`、`MediaControllerTag=Kugou_Media`、`media.type/command/package/service/music/audio/radio`、`support_minibar=1` | 参照酷狗车机版；`support_minibar=1` 为 union 白名单备用字段 |
| 会话标识 | `MediaSessionCompat` tag=`Kugou_Media`，`onGetRoot` rootId=`Kugou_Media` | 酷狗同款会话标识 |
| 媒体包名声明 | `GwmMetadata.pkg="com.kugou.android.auto"` | 车机按 `pkg` 识别来源 |

### 4.2 向车机上报（GWM 私有事件 + 标准会话）
- 会话事件（`MediaSessionCompat.sendSessionEvent` + extras）：
  - `com.gwm.media.service.METADATA_CHANGED`，extra `com.gwm.media.service.extra.METADATA_CHANGED` = GWM 元数据 JSON 字符串；
  - `com.gwm.media.service.PLAYBACK_STATE`，extra `…extra.PLAYBACK_STATE`；
  - `com.gwm.media.service.POSITION_CHANGED_EVENT`，extra `…extra.PLAYER_POSITION`；
  - `com.gwm.media.service.PLAYER_ACTIVE_EVENT`，extra `…extra.IS_PLAYER_ACTIVATED`（另有 `…IS_FOCUS_ABANDON`）。
- GWM 元数据 JSON 字段（`gwmMedia.ts` 构造）：
  ```json
  {
    "displayId": 0, "mediaId": "<歌曲id>", "title": "歌词行或歌名", "artist": "歌名 - 歌手",
    "album": "专辑", "duration": 毫秒, "collectible": false, "collected": false,
    "disableNext": false, "disablePrevious": false, "first": false, "last": false,
    "url": "封面地址", "pkg": "com.kugou.android.auto", "seekable": true,
    "endless": false, "mediaMark": "audio",
    "extras": "{\"isRadio\":false,\"isTrial\":false,\"position\":队列序号,\"albumName\":\"…\",\"lrcInfo\":{\"state\":\"lrc_result\",\"music\":{\"id\":\"…\",\"name\":\"歌名\",\"artist\":\"歌手\",\"albumName\":\"…\",\"duration\":毫秒,\"imageUrl\":\"封面地址\"},\"items\":[{\"time\":毫秒,\"text\":\"歌词\"}]}}"
  }
  ```
  （`lrcInfo` 无歌词时缺省。）
- 标准 `MediaSessionCompat`（供 `mediasession` 客户端如 union 读取）：
  - `setMetadata`：`TITLE / ARTIST / ALBUM / DISPLAY_TITLE / DISPLAY_SUBTITLE / DISPLAY_DESCRIPTION / DURATION / ART_URI / ALBUM_ART_URI / DISPLAY_ICON_URI / ART / ALBUM_ART / DISPLAY_ICON`（封面由 Glide 解码 512×512 centerCrop 写入 Bitmap，网络失败时保留 URI）；
  - `setPlaybackState`：`STATE_PLAYING(3) / PAUSED(2) / STOPPED(1) / BUFFERING(6)` + 位置 + 速度 + `setActions(PLAY/PAUSE/PLAY_PAUSE/STOP/SKIP_TO_NEXT/SKIP_TO_PREVIOUS/SEEK_TO)`；
  - `setActive(true/false)`；`setMediaButtonReceiver(PendingIntent)`。

### 4.3 接收车机命令
- `MediaSessionCompat.Callback.onCommand(command, extras, cb)` 及 `onCustomAction`（`onCustomAction` 也转 `handleCommand`）处理以下命令（常量在 `GwmMediaService`）：
  - `CONTROLLER_COMMAND_MEDIA_PLAY`、`_PLAY_AUTO`、`_REPLAY` → `play`；
  - `CONTROLLER_COMMAND_MEDIA_PAUSE` → `pause`；`_PLAY_PAUSE` → `toggle`；`_STOP` → `stop`；
  - `_SKIP_TO_NEXT` → `next`；`_SKIP_TO_PREVIOUS` → `prev`；
  - `_SEEK_TO` → 取 `BUNDLE_SEEK_TO`（兼容 `SEEK_TO`）→ `seek`；
  - **`CONTROLLER_COMMAND_MEDIA_KEY_EVENT`**（方向盘键，来自网易云车机版 `MediaKeyEventConverter`）：
    - extras：`BUNDLE_KEY_CODE`（85 播放/暂停、87 下一曲、88 上一曲、89 快退、90 快进）、`BUNDLE_KEY_ACTION`（1=有效按下；0=按下沿）、`BUNDLE_REPEAT_COUNT`（>0 忽略）；
    - `action==1`：立即执行并取消同键 pending；`action==0`：延迟 350ms 兜底执行，若期间收到同键 `action==1` 则取消；其它 action 直接执行；
    - 执行：`play/pause/toggle` 与 `rewind/forward(±10s)` **原生直接控制**（并向 JS 发绝对动作/seek 同步），`next/prev` 仅发 JS（需 JS 联网取播放链接）。
  - 回调返回 `Bundle`（`BUNDLE_STATUS=0` 成功 / 非 0 失败；`Bundle` 中 `BUNDLE_TIMESTAMP / BUNDLE_DISPLAY_ID / BUNDLE_ZONE_ID` 等为公共字段）。
- 标准媒体按键路径（兜底/兼容其它固件）：
  - 静态接收器 `MediaButtonReceiver`（`MEDIA_BUTTON` 最高优先级）→ `handleMediaButtonKey`：只处理 `ACTION_DOWN` 且 `repeatCount==0`，同键 250ms 去重；服务未创建时挂起补执行；
  - 动态注册的 `MEDIA_BUTTON` 接收器 + `onMediaButtonEvent`（`setMediaButtonReceiver`）；
  - `Callback.onPlay/onPause/onStop/onSkipToNext/onSkipToPrevious/onSeekTo` 也全部接入。
- 命令到 JS：`GwmMediaModule.dispatchCommand(action, position)` → `DeviceEventEmitter.emit("LxnGwmMediaCommand", {command, position})`；
- **原生兜底**：`emitCommand` 发 JS 后启动 `scheduleCommandFallback`（450ms）：若 `mLastPlaybackState` 未达预期（或 seek 后位置未变），则绑定 TrackPlayer 的 `MusicService`（`Intent("com.guichaguri.trackplayer.connect").setClassName(pkg, "com.guichaguri.trackplayer.service.MusicService")`）→ `MusicBinder.getPlayback()` 反射拿 `ExoPlayback` → 调 `play()/pause()/seekTo(ms)`，并同步刷新 GWM 状态。用于 JS 被后台冻结时保证播放/暂停/拖动仍可用。

### 4.4 唤醒/接入「多媒体播放器」union（`com.gwm.app.media.union`）
- 反编译结论：union 的 `MediaAppsManager` 只在 `UnionControlService.onCreate` 时扫描白名单（内置 `CAR_MEDIA_APPS` + 声明 `support_minibar=1` 的三方应用），之后只靠包安装广播或 `PACKAGE_METADATA_CHANGED` 增量刷新；服务不常驻；`executeMediaControlAction` 无 worker 时会打开上一个媒体应用。
- 本项目动作：
  - 广播 `android.intent.action.PACKAGE_METADATA_CHANGED`，extra `android.intent.extra.PACKAGE_NAME=包名`，`setPackage("com.gwm.app.media.union")`；
  - `startService` `com.gwm.app.media.union/.server.UnionControlService` 与 `com.gwm.app.media.union/.controller.service.MediaWidgetService`（action `service.MediaWidgetService`），失败回退 `bindService(BIND_AUTO_CREATE)`；延迟 600ms 再补发一次元数据广播；每进程只做一次（`wakeSilently`）；
  - `ensure()`（节流 800ms，可重复调用）：发元数据广播 + 确保 union 服务拉起；调用点：`MainActivity.onCreate/onResume`、播放初始化、每次开始播放（+1s/+3s 重试）与 1.5s 后 `wakeSilently`。
- 说明：这是 build8 尝试的“原包名 + support_minibar”路线；**实车最终生效的仍是酷狗伪装**（媒体中心按已知包名/组件直接接入）。两套机制并存，互不冲突。

### 4.5 反射/系统层
- `Transact` 无关；反射调用：`MusicBinder.getPlayback()` → `ExoPlayback.play()/pause()/seekTo(long)`（`proguard-rules.pro` 已 keep）。`Lyric/StatusBarLyricView` 使用 `WindowManager` 叠加层（依赖 `SYSTEM_ALERT_WINDOW`，原清单已有）。`MainActivity` 请求 `POST_NOTIFICATIONS`。

---

## 5. 源码位置与文件清单

### 5.1 位置
- **本仓库**：基于上游 `https://github.com/souvenp/lx-netease-music-mobile` v1.8.88（`2048457`），全部 LX-N 改动已提交在本仓库（见 `git log`）。
- **最终 APK**：`lx-netease-music-mobile-v1.8.88-arm64-v8a.apk`（build15，见 GitHub Releases）
  - 16,326,182 字节；sha256 `856a8313961fc676ad88df608de55ec3fbd197d3bc22be314b80d20fee56401d`；
  - 包名 `com.kugou.android.auto`，versionName `1.8.88`，versionCode `70003`，targetSdk 29，minSdk 21，只含 `lib/arm64-v8a/*.so`；
  - 签名 CN=LX-N Music（SHA-256 `9f88b314…617c5f`，与 five 桌面/旧 LX-N 同一个 keystore）。
- 备份产物（未纳入仓库）：`lx-netease-music-mobile-v1.8.88-arm64-v8a-build6-kugou.apk`（首次伪装酷狗版，16,318,278 字节）、`...-build8-normal.apk`（原包名失败版，16,304,377 字节）。
- 构建日志（未纳入仓库）：`gradle-build.log`、`gradle-build2.log` … `gradle-build15.log`。
- 反编译参考（未纳入仓库）：`ref/netease`（车机网易云，GWM 协议 + `MediaKeyEventConverter`）、`ref/kugou`（酷狗车机版）、`ref/multimedia`（union `mp.apk`）、`ref/btmusic`（蓝牙音乐）。
- 同工作区另一条线：`android/carhome/`、`android/cartest/` 是「five 桌面 / 车控测试」模块，**与 LX-N 独立**，未纳入本仓库。

### 5.2 修改的已跟踪文件（26）
| 文件 | 改动要点 |
|---|---|
| `android/app/build.gradle` | applicationId→酷狗；universalApk=false；+media 1.7.0、glide 4.15.1 |
| `android/gradle.properties` | 只编 arm64-v8a |
| `android/app/proguard-rules.pro` | keep trackplayer MusicBinder/MusicService/ExoPlayback |
| `package.json` | postinstall + `patchNotification.cjs` |
| `android/app/src/main/AndroidManifest.xml` | queries/权限/meta/伪装服务/媒体键接收器/小窗元数据 |
| `MainActivity.java` | 通知权限请求；`CarMediaAdapter.ensure` |
| `MainApplication.java` | 注册 CarMedia/GwmMedia 包；`GwmMediaService.start` |
| `lyric/Lyric.java` | 状态栏歌词视图接入、避免暂停 |
| `lyric/LyricModule.java` | `showStatusBarLyric/hideStatusBarLyric` |
| `src/config/constant.ts` | provider 名随包名改 |
| `src/config/defaultSetting.ts` | 默认中文、蓝牙/通知歌词默认开、状态栏歌词开关 |
| `src/core/desktopLyric.ts` | `pushLyricToNative`、状态栏歌词 show/hide |
| `src/core/init/i18n.ts` | 默认简体中文（仅 zh_tw 跟随系统） |
| `src/core/init/player/index.ts` | 初始化末尾 `ensureCarMediaCenter()`、`initGwmMedia()` |
| `src/core/init/player/lyric.ts` | 改用 `setNotificationLyricLine`、`needLyricLineEvents`、状态栏歌词恢复 |
| `src/core/init/player/player.ts` | 开始播放时 `ensureCarMediaCenterWithRetry()` |
| `src/core/player/player.ts` | `ensureNotificationEnabled()` 替换旧检查 |
| `src/event/appEvent.ts` | +`notificationLyricUpdated` |
| `src/lang/{zh-cn,zh-tw,en-us}.json` | +6 条文案 |
| `src/plugins/player/playList.ts` | 显示文案统一、通知栏歌词行状态/刷新/清理、元数据更新改造 |
| `src/screens/.../Player/index.tsx` | 挂载两个新开关 |
| `src/screens/.../Player/IsShowBluetoothLyric.tsx` | 简化，改调 `syncLyricLineEvents` |
| `src/types/app_setting.d.ts` | 新增 `player.isShowNotificationLyric`、`statusBarLyric.enable` |
| `src/utils/nativeModules/lyricDesktop.ts` | +状态栏歌词原生方法封装 |

> 原工作区还修改了 `android/settings.gradle`（追加 `include ':carhome'`、`include ':cartest'`），属于 five 桌面/车控测试模块，本仓库未包含，该文件保持上游原样。

### 5.3 新增文件
原生（`android/app/src/main/java/`）：
- `com/kugou/framework/player/MediaService.java`
- `com/lxnetease/music/mobile/gwm/{GwmMediaService,GwmMediaModule,GwmMediaPackage,MediaButtonReceiver}.java`
- `com/lxnetease/music/mobile/carmedia/{CarMediaAdapter,CarMediaModule,CarMediaPackage}.java`
- `com/lxnetease/music/mobile/lyric/StatusBarLyricView.java`

JS/TS（`src/`）：
- `core/player/gwmMedia.ts`（296）、`core/player/lyricNotify.ts`（19）、`core/player/notificationPermission.ts`（67）
- `utils/nativeModules/gwmMedia.ts`（67）、`utils/nativeModules/carMedia.ts`（43）
- `components/StatusBarLyricEnable.tsx`（76）
- `screens/Home/Views/Setting/settings/Player/IsShowNotificationLyric.tsx`（36）、`IsShowStatusBarLyric.tsx`（37）

脚本：
- `patchNotification.cjs`（改 `node_modules/react-native-track-player/android/src/main/java/com/guichaguri/trackplayer` 下 4 个 .java 与 track-player 的 `AndroidManifest.xml`；`npm install` 后自动执行）

---

## 6. 原理串讲（一条播放从开始到显示）

1. **应用启动**：`MainApplication.onCreate` 起 `GwmMediaService` → `onCreate` 创建 `MediaSessionCompat(tag=Kugou_Media)`、`setActive(true)`、`setMediaButtonReceiver`、注册媒体键广播；`MainActivity` 请求通知权限并 `CarMediaAdapter.ensure()` 唤醒 union。
2. **播放时**：RN 的 `gwmMedia.ts` 监听 `app_event`，先由原生歌词模块（`Lyric`）回调整首歌词；`playList.ts` 的 `setNotificationLyricLine` 驱动 `notificationLyricUpdated`，`gwmMedia` 组装 GWM JSON（含 `lrcInfo.items`）调用 `GwmMediaModule.publishMetadata(...)`。
3. **原生服务 `onPublishMetadata`**：解析 JSON 中的 `lrcInfo.items` 存入 `mLrcLines`（整首歌词），立即 `publishCurrentMetadata(true)`：发 `METADATA_CHANGED`（车机胶囊/仪表按它们解析）+ 写标准 `MediaMetadataCompat` + 加载封面 Bitmap（Glide）+ 置 `PlaybackState`；同时启动 250ms 的 `mTicker`。
4. **原生歌词推进**：`mTicker` 每 250ms 用 `mAnchorPosMs + (elapsedRealtime - mAnchorAtMs)` 计算当前播放位置，`findLineLocked`（含 60ms 提前量）得到当前歌词行；行变化时重发 `METADATA_CHANGED` 与标准元数据（`title=歌词行`、`artist=歌名 - 歌手`，GWM JSON 内 `music.name/artist` 不变，副标题由原生按“歌名 - 歌手（去重）”算）；每 ~1s 发 `POSITION_CHANGED_EVENT` 并更新 `PlaybackState` 位置。**不依赖 JS 定时器**，所以后台冻结照常滚动。
5. **车机控制**：车机按钮/语音/方控 → union 或系统 → 我们的 `MediaSession.Callback`（`onCommand`/`onCustomAction`/`onPlay`…）→ `handleCommand`：
   - 发 JS `LxnGwmMediaCommand`；JS 收后调用播放器函数（`play/pause/toggle/next/prev/seek`）；
   - 同时启动 450ms 兜底：JS 没响应则原生绑 `MusicService` → `ExoPlayback` 直接播放/暂停/seek；
   - 方控键走 `CONTROLLER_COMMAND_MEDIA_KEY_EVENT`：解析键值，立即或 350ms 兜底执行；`play/pause/快退快进` 原生直接做，`下一曲/上一曲` 交 JS。
6. **通知栏/锁屏/状态栏**：JS 的 `TrackPlayer.updateNowPlayingMetadata/Titles` 配合 `patchNotification.cjs` 改过的 track-player，使通知显示歌词行与完整字段、点击回应用；状态栏悬浮歌词由原生 `StatusBarLyricView`（WindowManager）显示，`Lyric` 行更新即刷新。
7. **媒体中心聚合**：`CarMediaAdapter` 发 `PACKAGE_METADATA_CHANGED` 并拉起 union，`UnionControlService` 扫描白名单后订阅活跃 session（或按酷狗包名直接接入）→ 把 `GwmMetadata` 分发给仪表盘、左上胶囊、首页卡片和媒体卡。

---

## 7. 效果（build15 实车确认）

- 仪表盘／顶部胶囊／首页媒体卡片：显示正在播放的歌曲封面、**实时歌词行（主标题）**、`歌名 - 歌手`（副标题）、进度时间。
- 后台播放或切到导航等其它应用后，歌词仍因原生 `mTicker` 继续滚动（不会卡在某一行）。
- 方向盘：播放/暂停（键 85）、下一曲（87）、上一曲（88）、快退（89）、快进（90，±10s）。
- 车机/union 的播放暂停、切歌、拖动进度、点开应用均可用。
- 状态栏悬浮歌词、通知栏歌词、通知权限引导在支持的设备上可用（设置中可开关）。
- 安装注意：包名已是 `com.kugou.android.auto`，**需先卸载真实酷狗**（同包名冲突）及旧不同包名的 LX-N；车机「多媒体播放器」需存在。重新安装会清数据。

---

## 8. 已知事项/注意点

- 车机没有可用 adb，所有验证靠车机日志/现象；构建产物版本号仍固定 `1.8.88`，历次迭代靠 `dist/` 备份文件名与 `gradle-build*.log` 区分。
- `patchNotification.cjs` 改的是 `node_modules`，**重装依赖/清缓存后需重跑 `npm install`（postinstall）或手动 `node patchNotification.cjs`**，否则通知栏歌词/点击回应用/前台服务修复会丢失。
- 伪装依赖同包名；真实酷狗不能同时安装。后续如再改 applicationId 需同步改 `AndroidManifest` 的 `media.package`、`gwmMedia.ts` 的 `PLAYER_PACKAGE`、`constant.ts` 的 `APP_PROVIDER_NAME`。
- 方向盘 `下一曲/上一曲` 只能发 JS（需要联网取播放链接），JS 被系统冻结时可能无响应；`播放/暂停/快退快进/seek` 有原生兜底。
- 车机封面含网易云角标，build12 曾去掉封面，build13 按要求恢复；现版本仍显示带角标封面。
- `support_minibar=1` 与 union 唤醒逻辑在实车最终方案里不是关键路径（酷狗伪装已命中），保留作为兼容/回退；`diag()` 的 Toast 已在 build15 去掉，只留 `Log.d`（tag `LxnGwmMedia`、`LxnCarMedia`）。
- 仪表盘/胶囊把本应用显示成「网易云音乐」的原因：服务 meta-data `mediaType` 曾照搬网易云车机版写成 `19`（union `MediaTypes.NETEASE_MUSIC`），而 union 的 `MediaServiceKit` 以 `mediaType` 为 key 注册媒体源（`mServices.put(mediaType, info)`），所以占用了网易云的槽位；改为 `16`（`MediaTypes.KUGOU`）即可显示为酷狗源。
- 构建环境：JDK 17；在 `android/` 执行 `./gradlew :app:assembleRelease`（Maven Central 慢时可加阿里云镜像 init script 与 `--offline`）；产物 `android/app/build/outputs/apk/release/lx-netease-music-mobile-v1.8.88-arm64-v8a.apk`。
- 任务边界：`android/carhome`（five 桌面）、`android/cartest`（车控测试）与本应用互不依赖，未纳入本仓库；发布 LX-N 只构建 `:app` 模块。
