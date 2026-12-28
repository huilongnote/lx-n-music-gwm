package com.kugou.framework.player;

import com.lxnetease.music.mobile.gwm.GwmMediaService;

/**
 * 车机适配用：伪装成酷狗车机版的媒体浏览器服务组件名。
 *
 * 长城 GWM 车机媒体中心按「已知媒体 App」识别第三方音乐应用，
 * 酷狗车机版（com.kugou.android.auto）的组件就是 com.kugou.framework.player.MediaService，
 * 并声明 android.media.browse.MediaBrowserService。这里继承 GwmMediaService 的全部能力，
 * 让媒体中心把它当作酷狗媒体源连接；实现逻辑仍集中在 GwmMediaService。
 */
public class MediaService extends GwmMediaService {
}
