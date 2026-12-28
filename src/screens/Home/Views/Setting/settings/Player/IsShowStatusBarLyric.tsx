import { memo, useRef } from 'react'
import { View } from 'react-native'

import CheckBoxItem from '../../components/CheckBoxItem'

import { createStyle } from '@/utils/tools'

import { useI18n } from '@/lang'
import { useSettingValue } from '@/store/setting/hook'
import StatusBarLyricEnable, { type StatusBarLyricEnableType } from '@/components/StatusBarLyricEnable'

export default memo(() => {
  const t = useI18n()
  const isEnable = useSettingValue('statusBarLyric.enable')
  const statusBarLyricEnableRef = useRef<StatusBarLyricEnableType>(null)

  const handleChangeEnable = (isEnable: boolean) => {
    statusBarLyricEnableRef.current?.setEnabled(isEnable)
  }

  return (
    <View style={styles.content}>
      <CheckBoxItem
        check={isEnable}
        onChange={handleChangeEnable}
        label={t('setting_play_show_status_bar_lyric')}
      />
      <StatusBarLyricEnable ref={statusBarLyricEnableRef} />
    </View>
  )
})

const styles = createStyle({
  content: {
    marginTop: 5,
  },
})
