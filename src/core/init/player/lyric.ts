import {
  init as initLyricPlayer,
  toggleTranslation,
  toggleRoma,
  play,
  pause,
  stop,
  setLyric,
  setPlaybackRate,
} from '@/core/lyric'
import { updateSetting } from '@/core/common'
import settingState from '@/store/setting/state'
import {
  onDesktopLyricPositionChange,
  onDesktopLyricLockChange,
  showDesktopLyric,
  onLyricLinePlay,
  showRemoteLyric,
  showStatusBarLyric,
} from '@/core/desktopLyric'
import { setNotificationLyricLine } from '@/plugins/player/playList'
import { needLyricLineEvents } from '@/core/player/lyricNotify'

export default async (setting: LX.AppSetting) => {
  await initLyricPlayer()
  await Promise.all([
    setPlaybackRate(setting['player.playbackRate']),
    toggleTranslation(setting['player.isShowLyricTranslation']),
    toggleRoma(setting['player.isShowLyricRoma']),
  ])

  if (setting['desktopLyric.enable']) {
    showDesktopLyric().catch(() => {
      updateSetting({ 'desktopLyric.enable': false })
    })
  }
  if (setting['statusBarLyric.enable']) {
    showStatusBarLyric().catch(() => {
      updateSetting({ 'statusBarLyric.enable': false })
    })
  }
  if (needLyricLineEvents()) {
    showRemoteLyric(true).catch(() => {
      updateSetting({
        'player.isShowBluetoothLyric': false,
        'player.isShowNotificationLyric': false,
      })
    })
  }
  onDesktopLyricPositionChange((position) => {
    updateSetting({
      'desktopLyric.position.x': position.x,
      'desktopLyric.position.y': position.y,
    })
  })
  onDesktopLyricLockChange((isLock) => {
    if (settingState.setting['desktopLyric.isLock'] !== isLock) {
      updateSetting({ 'desktopLyric.isLock': isLock })
    }
  })
  onLyricLinePlay(({ text }) => {
    if (!needLyricLineEvents()) return
    setNotificationLyricLine(text ?? '')
  })

  global.app_event.on('play', play)
  global.app_event.on('pause', pause)
  global.app_event.on('stop', stop)
  global.app_event.on('error', pause)
  global.app_event.on('musicToggled', stop)
  global.app_event.on('lyricUpdated', setLyric)
}
