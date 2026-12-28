import { updateSetting } from '@/core/common'
import { syncLyricLineEvents } from '@/core/player/lyricNotify'
import { ensureNotificationEnabled } from '@/core/player/notificationPermission'
import { useI18n } from '@/lang'
import { createStyle } from '@/utils/tools'
import { memo } from 'react'
import { View } from 'react-native'
import { useSettingValue } from '@/store/setting/hook'

import CheckBoxItem from '../../components/CheckBoxItem'

export default memo(() => {
  const t = useI18n()
  const isShowNotificationLyric = useSettingValue('player.isShowNotificationLyric')
  const setShowNotificationLyric = (isShow: boolean) => {
    updateSetting({ 'player.isShowNotificationLyric': isShow })
    void syncLyricLineEvents()
    if (isShow) void ensureNotificationEnabled(true)
  }

  return (
    <View style={styles.content}>
      <CheckBoxItem
        check={isShowNotificationLyric}
        onChange={setShowNotificationLyric}
        label={t('setting_play_show_notification_lyric')}
      />
    </View>
  )
})

const styles = createStyle({
  content: {
    marginTop: 5,
  },
})
