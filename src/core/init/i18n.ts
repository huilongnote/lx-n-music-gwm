import { createI18n } from '@/lang/i18n'
import type { I18n } from '@/lang/i18n'
import { getDeviceLanguage } from '@/utils/tools'
import { setLanguage, updateSetting } from '@/core/common'

export default async (setting: LX.AppSetting) => {
  let lang = setting['common.langId']

  global.i18n = createI18n()

  if (!lang || !global.i18n.availableLocales.includes(lang)) {
    const deviceLanguage = (await getDeviceLanguage()).toLowerCase()
    // 默认统一使用简体中文：仅当设备语言本身就是中文（简体/繁体）时才跟随系统，避免车机英文系统把界面显示成英文
    if (deviceLanguage === 'zh_tw') {
      lang = 'zh_tw'
    } else {
      lang = 'zh_cn'
    }
    updateSetting({ 'common.langId': lang })
  }
  setLanguage(lang)
}
