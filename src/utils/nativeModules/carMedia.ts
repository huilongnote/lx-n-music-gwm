import { NativeModules, Platform } from 'react-native'

const { CarMediaModule } = NativeModules

/**
 * 让车机「多媒体播放器 / 媒体联盟」识别本应用的播放会话。
 *
 * 车机（长城 GWM / Android 11）依赖 com.gwm.app.media.union 聚合第三方媒体会话，
 * 但它只在服务启动时扫描一次应用白名单，且服务不一定常驻。
 * 这里会主动通知它刷新白名单并拉起其聚合服务；非车机环境会安全地忽略。
 */
export const ensureCarMediaCenter = () => {
  if (Platform.OS !== 'android') return
  try {
    CarMediaModule?.ensureMediaCenter?.()
  } catch (err) {
    console.log('ensureCarMediaCenter error', err)
  }
}

/** 激进模式：直接拉起车机「多媒体播放器」界面（每应用进程只触发一次） */
export const ensureCarMediaCenterAggressive = () => {
  if (Platform.OS !== 'android') return
  try {
    CarMediaModule?.launchMediaCenter?.()
  } catch (err) {
    console.log('ensureCarMediaCenterAggressive error', err)
  }
}

/** 播放开始后做几次带延迟的补发，覆盖车机媒体服务刚启动/刚切换的时序 */
export const ensureCarMediaCenterWithRetry = () => {
  ensureCarMediaCenter()
  const timers = [
    setTimeout(ensureCarMediaCenter, 1000),
    setTimeout(ensureCarMediaCenter, 3000),
    // 稍等服务先起来，再拉起多媒体播放器界面兜底
    setTimeout(ensureCarMediaCenterAggressive, 1500),
  ]
  return () => {
    timers.forEach(timer => clearTimeout(timer))
  }
}
