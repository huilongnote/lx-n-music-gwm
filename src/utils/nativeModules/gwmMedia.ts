import { DeviceEventEmitter, NativeModules, Platform } from 'react-native'

const GwmMedia = Platform.OS === 'android' ? NativeModules.GwmMediaModule : null

export interface GwmMediaCommand {
  command: 'play' | 'pause' | 'toggle' | 'next' | 'prev' | 'stop' | 'seek' | 'open'
  /** seek 命令对应的目标位置（毫秒） */
  position?: number
}

/** 启动车机媒体中心协议服务（仅 Android 有实现，其他平台为空操作） */
export const startGwmMedia = () => {
  try {
    GwmMedia?.start()
  } catch (err) {
    console.log('startGwmMedia error', err)
  }
}

/** 推送当前歌曲信息与内嵌歌词（GwmMetadata JSON 字符串），同时同步标准 MediaSession 元数据 */
export const publishGwmMetadata = (
  metadataJson: string,
  title: string,
  artist: string,
  album: string,
  durationMs: number,
  artUrl: string,
) => {
  try {
    GwmMedia?.publishMetadata(metadataJson, title, artist, album, durationMs, artUrl)
  } catch (err) {
    console.log('publishGwmMetadata error', err)
  }
}

/** 推送播放状态与位置：2 暂停 / 3 播放 / 6 缓冲 / 7 错误 / 1 停止 */
export const publishGwmPlaybackState = (state: number, positionMs: number) => {
  try {
    GwmMedia?.publishPlaybackState(state, positionMs)
  } catch (err) {
    console.log('publishGwmPlaybackState error', err)
  }
}

/** 推送播放进度（毫秒） */
export const publishGwmPosition = (positionMs: number) => {
  try {
    GwmMedia?.publishPosition(positionMs)
  } catch (err) {
    console.log('publishGwmPosition error', err)
  }
}

/** 通知车机当前播放器是否处于激活状态 */
export const publishGwmActive = (active: boolean) => {
  try {
    GwmMedia?.publishActive(active)
  } catch (err) {
    console.log('publishGwmActive error', err)
  }
}

/** 监听车机媒体中心下发的控制命令（方控 / 语音 / 胶囊按钮） */
export const onGwmMediaCommand = (callback: (data: GwmMediaCommand) => void) => {
  if (Platform.OS !== 'android') return { remove: () => {} }
  return DeviceEventEmitter.addListener('LxnGwmMediaCommand', callback)
}
