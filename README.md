<p align="center"><a href="https://github.com/lyswhut/lx-music-mobile"><img width="200" src="https://github.com/lyswhut/lx-music-mobile/blob/master/doc/images/icon.png" alt="lx-music logo"></a></p>

<h1 align="center">LX-N Music 车机适配版（GWM 车机）</h1>

<p align="center">基于 <a href="https://github.com/souvenp/lx-netease-music-mobile">souvenp/lx-netease-music-mobile</a> v1.8.88（<code>2048457</code>）的第三方网易云音乐播放器，针对长城 GWM 车机做了媒体中心适配。</p>

## 简介

原版 LX-N Music 在长城 GWM 车机上会出现「媒体卡片 / 仪表 / 胶囊显示未在播放、无歌词、方向盘按键无效」等问题。本仓库在原版基础上做了一层车机适配，最终效果（build15 实车确认）：

- 仪表盘 / 顶部胶囊 / 首页媒体卡片显示封面、**实时歌词行（主标题）**、`歌名 - 歌手`（副标题）与播放进度；
- 后台播放或切到导航等其它应用后，歌词仍由原生定时器持续推进，不会卡在某一行；
- 方向盘按键可用：播放/暂停、上一曲、下一曲、快退/快进（±10s）；
- 车机媒体中心 / union 的播放暂停、切歌、拖动进度、点开应用均可用；
- 通用改进：通知栏播放卡片歌词（含 Android 13+ 通知权限引导）、状态栏悬浮歌词（设置中可开关）、默认简体中文、仅打包 `arm64-v8a`。

## 实现要点

1. **伪装成酷狗车机版**：`applicationId = com.kugou.android.auto`，媒体服务组件 `com.kugou.framework.player.MediaService`，`MediaSession` tag/rootId `Kugou_Media`，应用级 `media.*` 元数据，让 GWM 媒体中心把本应用当作已知媒体源接入。
2. **GWM 私有媒体协议桥 `GwmMediaService`**：向车机发 `METADATA_CHANGED`（含内嵌歌词）、`PLAYBACK_STATE`、`POSITION_CHANGED_EVENT`、`PLAYER_ACTIVE_EVENT`，同时维护标准 `MediaMetadataCompat / PlaybackStateCompat`；接收车机下发的 `CONTROLLER_COMMAND_MEDIA_*` 命令（含方向盘 `CONTROLLER_COMMAND_MEDIA_KEY_EVENT`）。
3. **原生歌词引擎**：JS 只在歌曲/歌词变化时下一次整首歌词，之后由服务内 250ms 原生定时器按播放进度推算当前歌词行并刷新标题与 GWM JSON，JS 线程被后台冻结时歌词也会继续走；车机控制命令若 JS 未响应，450ms 后原生通过 `MusicBinder → ExoPlayback` 反射兜底播放/暂停/拖动。
4. **主动唤醒 union 聚合器**：发 `PACKAGE_METADATA_CHANGED` 广播 + `startService(UnionControlService / MediaWidgetService)`，让不常驻的「多媒体播放器」重新扫描并订阅本应用的会话。

完整的改动清单、协议字段与原理串讲见 **[docs/lx-n-music-project-summary.md](docs/lx-n-music-project-summary.md)**。

## 安装

- 适用：长城 GWM 车机（Android 11 / arm64-v8a / 1920×1080）；普通 Android 手机也可安装（通知栏歌词、状态栏歌词为通用改进）。
- 包名已改为 `com.kugou.android.auto`，**安装前需先卸载车机上的真实酷狗音乐**，以及与旧包名不同的 LX-N。
- 车机需存在「多媒体播放器」（`com.gwm.app.media.union`）。
- 重新安装会清空应用数据。
- APK 见 [Releases](https://github.com/huilongnote/lx-n-music-gwm/releases)。

## 构建

环境：Node.js ≥ 18、JDK 17、Android SDK。

```bash
npm install                 # postinstall 会自动执行 patchNotification.cjs 等补丁脚本
cd android
./gradlew :app:assembleRelease
```

产物：`android/app/build/outputs/apk/release/lx-netease-music-mobile-v1.8.88-arm64-v8a.apk`。

> `patchNotification.cjs` 修改的是 `node_modules` 里的 react-native-track-player，重装依赖或清缓存后需重新 `npm install`（或手动 `node patchNotification.cjs`），否则通知栏歌词、点击通知回应用、前台服务修复会丢失。

## 上游与致谢

- 上游：[souvenp/lx-netease-music-mobile](https://github.com/souvenp/lx-netease-music-mobile)（基线 v1.8.88 / `2048457`）
- 更上游：[lyswhut/lx-music-mobile](https://github.com/lyswhut/lx-music-mobile)、[ikunshare/ikun-music-mobile](https://github.com/ikunshare/ikun-music-mobile)
- 许可证：[Apache-2.0](LICENSE)

---

## 上游说明与更新记录

（以下为上游 README 原文）

<p align="center">一个基于 React Native 开发的音乐软件</p>

这个库在lx-music-mobile和ikun-music基础上继续改造，以满足个人需求
- https://github.com/lyswhut/lx-music-mobile
- https://github.com/ikunshare/ikun-music-mobile

涉及同步、备份未充分测试，自行备份重要文件
### 1.8.87
#### 修复、优化
- 同步上游代码
- 下载管理优化
- 搜索建议非搜索页也会显示了
#### 新增
- 本地音乐
- webdav远程下载
- intent支持 Intent → Activity：
  Action	com.lxnetease.music.mobile.action.PLAYER_CONTROL
  包名	com.lxnetease.music.mobile
  键：command，值见下表
  参数值	功能
  play	继续播放
  pause	暂停
  stop	停止
  next	下一首
  previous	上一首
  toggle	播放／暂停切换
---
### 1.8.85
#### 修复、优化
- 同步上游代码
- 歌手、专辑详情预览显示图片
- webdav会同步播放、下载历史了，移除cookie、密码敏感信息
- wy版权歌曲播放的官方替代
#### 新增
- 播放历史（播放2分钟/50%计入历史）
- 相似歌手、歌曲
- 全量导出备份
- OneDrive远程播放
- wy搜索增强（需要申请apikey，免费250次/月，通过谷歌搜索来补充搜索接口搜不到的歌曲）
---
### 1.8.83
#### 修复、优化
- wy登录页采用手机端
- 通知栏优化
- 修复播放、下载速度异常
- 其他一些小问题
---
### 1.8.81
#### 修复、优化
- 音质标签颜色固定
- 桌面歌词解锁状态点击会显示锁定图标
- 通知栏的专辑名称显示、标题显示修正
- 歌词详情可手势改变字体大小，迷你歌词固定大小
- 歌曲打点实时判断
- 菜单图标修正、删除了几个无用设置
- 修复日推歌曲数量异常
- 取消过滤推荐歌单里的私人雷达
#### 新增
- 通知栏桌面歌词显隐按钮
- 桌面组件
- 风格化推荐
- 心动模式（两个入口，模式切换或我喜欢的歌曲右边按钮）
- 发送评论
---
### 1.8.78
#### 修复、优化
- wy部分歌曲搜索不到的问题（拉取原仓库）
- 图片组件优化、启动app初始化最后播放的歌曲到通知栏（拉取原仓库）
- webdav同步增加两个手动同步歌单按钮，增加判断（未充分测试）
- wy的vip信息未持久保存的问题（会导致重启app后无法播放vip歌曲、下载高音质歌曲）
#### 新增
- 长按封面可下载封面
- gitcode、几个车机设置项恢复
- 通知栏、播放详情显示专辑名称
---
### 1.8.77
#### 修复
- 几个小问题
---
### 1.8.76
#### 新增
- 多选模式的在线歌单操作
- 长按底部播放栏的跳转，现在可以跳转到对应页面了
#### 修复、优化
- 下载地址获取成功的提示增加
- 移除下载任务会终止下载并移除下载中的文件
---
### 1.8.75
#### 修复、优化
- 解决歌单详情的背景问题
- 日推缓存增加
---
### 1.8.74
#### 修复、优化
- 修复横屏下菜单、详情的展示
- 修复一个多页面嵌套问题
- 播放url增加wy vip判断
---
### 1.8.73
#### 修复、优化
- cookie获取vip歌曲url直接返回而不是重试
- 略微增加详情的封面大小
---
### 1.8.72
#### 新增
- 我的wy歌单操作增加（新建、编辑可能有问题）
- wy MV播放
- 更多菜单的显隐
- 下载元信息别名设置
#### 修复、优化
- 打点触发，修改为播放2分钟或50%以上
---
### 1.8.70

#### 新增
- 搜索类型：歌手、专辑，仅支持wy源
- wy歌曲听歌打点：以助于个性化推荐
- 日推：歌单增加，相似歌曲增加，入口在日推底部
- 批量下载：仅支持wy cookie
- wy源翻唱cover标识增加

#### 优化
- 底部播放器，上滑可以打开当前播放列表，左右滑可以打开菜单，顶部增加一个进度条
- 现在我的歌单里面封面序号显示可切换
- 播放详情顶部歌手可点击跳到歌手详情、底部更多按钮添加
- 统一我关注的歌手、收藏的专辑、歌单的展示效果
- 歌手详情内部专辑列表可以切换网格、列表显示
---
### 1.8.60
- webdav支持（歌单支持自动同步，设置和音源手动同步）
- 下载管理器
- 顶部滑动可以弹出菜单抽屉
---
### 1.8.60以下版本
  #### 新增（仅支持wy）
  - 菜单增加：每日推荐
  - 菜单增加：我的歌单
  - 菜单增加：我关注的歌手
  - 菜单增加：我收藏的专辑
  - 歌曲下拉菜单增加：歌手详情
  - 歌曲下拉菜单增加：专辑详情
  - 收藏歌曲/歌手/专辑
  - 歌曲列表显示歌曲封面
  - 歌曲列表显示歌曲别名
  - 歌曲列表显示VIP标签
  - 自动保存日推歌单(最多15个，多的会自动删除)
  #### 其他
  - 全局顶部搜索栏增加
  - 播放详情内迷你歌词显示
  - 播放详情内可设置圆形旋转封面
  - 播放详情内歌词点击即可跳转，替换原有的跳转方式
  - 播放详情顶部的名称过长滚动显示
  - 底部播放器删除时间条及点击跳转
  - 底部播放器增加按钮，点击显示当前播放列表
  - 背景模糊度、背景图片设置
  - 左侧菜单可设置显示/隐藏
  - 退出程序的二次确认
  - 默认设置值修改
