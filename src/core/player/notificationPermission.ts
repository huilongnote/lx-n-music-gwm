import { Alert } from 'react-native'
import { isNotificationsEnabled, requestNotificationPermission } from '@/utils/nativeModules/utils'
import { refreshNotificationNowPlaying } from '@/plugins/player/playList'
import playerState from '@/store/player/state'

let prompting = false
let shownInSession = false

/**
 * 检查系统通知是否开启；未开启时弹出引导，前往系统通知设置页开启
 * @param forceTip 为 true 时忽略“本次会话已提示过”的限制（用户主动开启歌词相关设置时使用）
 * @returns 系统通知当前是否已开启
 */
export const ensureNotificationEnabled = async (forceTip = false): Promise<boolean> => {
  try {
    if (await isNotificationsEnabled()) return true
  } catch (err) {
    console.log('isNotificationsEnabled error', err)
    return false
  }
  if (prompting || (!forceTip && shownInSession)) return false
  prompting = true
  shownInSession = true
  try {
    const enabled = await new Promise<boolean>((resolve) => {
      let settled = false
      let opening = false
      const done = (value: boolean) => {
        if (settled) return
        settled = true
        resolve(value)
      }
      Alert.alert(
        global.i18n.t('notification_permission_title'),
        global.i18n.t('notification_permission_tip'),
        [
          {
            text: global.i18n.t('disagree'),
            style: 'cancel',
            onPress: () => { done(false) },
          },
          {
            text: global.i18n.t('agree_go'),
            onPress: () => {
              opening = true
              void requestNotificationPermission().then(done)
            },
          },
        ],
        {
          cancelable: true,
          onDismiss: () => {
            // 按下按钮时系统也会回调 onDismiss，此时不能提前结束等待
            if (!opening) done(false)
          },
        },
      )
    })
    if (enabled && playerState.musicInfo.id) {
      // 开启后立即刷新当前播放信息，无需重新播放
      refreshNotificationNowPlaying()
    }
    return enabled
  } finally {
    prompting = false
  }
}
