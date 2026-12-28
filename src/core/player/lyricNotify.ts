import { showRemoteLyric } from '@/core/desktopLyric'
import { refreshNotificationNowPlaying } from '@/plugins/player/playList'
import settingState from '@/store/setting/state'

/**
 * 蓝牙歌词 / 通知栏歌词任一开启时，需要原生歌曲歌词模块持续回调当前歌词行
 */
export const needLyricLineEvents = () => {
  const setting = settingState.setting
  return !!(setting['player.isShowBluetoothLyric'] || setting['player.isShowNotificationLyric'])
}

/**
 * 同步歌词行事件的开启状态，并立即刷新通知栏显示
 */
export const syncLyricLineEvents = async () => {
  await showRemoteLyric(needLyricLineEvents())
  refreshNotificationNowPlaying()
}
