import BackgroundTimer from 'react-native-background-timer'
import playerState from '@/store/player/state'
import settingState from '@/store/setting/state'
import { play, pause, playNext, playPrev, togglePlay } from '@/core/player/player'
import { setProgress } from '@/core/player/progress'
import { setCurrentTime } from '@/plugins/player'
import { tranditionalize } from '@/utils/simplify-chinese-main'
import { getNowPlayingDisplay } from '@/plugins/player/playList'
import {
  onGwmMediaCommand,
  publishGwmActive,
  publishGwmMetadata,
  publishGwmPlaybackState,
  publishGwmPosition,
  startGwmMedia,
} from '@/utils/nativeModules/gwmMedia'

const PLAYER_PACKAGE = 'com.kugou.android.auto'

// 车机协议里的播放状态取值（与 PlaybackStateCompat 一致）
const GWM_STATE_STOPPED = 1
const GWM_STATE_PAUSED = 2
const GWM_STATE_PLAYING = 3
const GWM_STATE_BUFFERING = 6

interface LrcItem {
  time: number
  text: string
}

let lastMetadataJson = ''
let metaTimer: number | null = null
let positionTimer: number | null = null
let isInitialized = false

/**
 * 解析标准 LRC 文本为车机需要的 [{ time(ms), text }]
 */
const parseLrc = (lrc: string): LrcItem[] => {
  if (!lrc) return []
  const items: LrcItem[] = []
  const timeRxp = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g
  const lines = lrc.split(/\r?\n/)
  for (const line of lines) {
    const text = line.replace(/\[[^\]]*\]/g, '').trim()
    timeRxp.lastIndex = 0
    const times: number[] = []
    let match: RegExpExecArray | null
    while ((match = timeRxp.exec(line))) {
      const min = parseInt(match[1], 10)
      const sec = parseInt(match[2], 10)
      let ms = 0
      if (match[3]) {
        const frac = match[3]
        ms = frac.length === 1 ? parseInt(frac, 10) * 100
          : frac.length === 2 ? parseInt(frac, 10) * 10
            : parseInt(frac.slice(0, 3), 10)
      }
      times.push(min * 60000 + sec * 1000 + ms)
    }
    if (!times.length) continue
    for (const time of times) items.push({ time, text })
  }
  items.sort((a, b) => a.time - b.time)
  return items
}

const getDurationMs = () => {
  const duration = playerState.progress.maxPlayTime || 0
  return duration > 0 ? Math.round(duration * 1000) : 0
}

interface MetadataPayload {
  json: string
  title: string
  artist: string
  album: string
  durationMs: number
  artUrl: string
}

/**
 * 构造长城 GWM 媒体中心需要的元数据 JSON（GwmMetadata）
 * 车机胶囊 / 仪表盘 / 媒体卡片会直接解析 extras.lrcInfo 来逐行显示歌词；
 * 同时把 title / artist / album / 时长 / 封面一并回传给原生层，
 * 用于写入标准 MediaSession 元数据（车机媒体中心也会按标准会话读取展示）。
 */
const buildMetadataPayload = (): MetadataPayload | null => {
  const mInfo = playerState.musicInfo
  if (!mInfo.id) return null
  const name = mInfo.name || 'Unknow'
  const singer = mInfo.singer ?? ''
  const album = mInfo.album ?? ''
  const duration = getDurationMs()
  // 标题/副标题与通知栏、标准 MediaSession 保持一致：开启蓝牙歌词时主标题为当前歌词行，
  // 副标题为“歌名 - 歌手”，这样车机胶囊/仪表盘/媒体卡片都能看到实时歌词
  const display = getNowPlayingDisplay(mInfo, playerState.isPlay)
  const title = display.title || name
  const artist = display.artist || singer
  const displayAlbum = display.album || album

  let lrc = mInfo.lrc ?? ''
  if (settingState.setting['player.isS2t']) lrc = tranditionalize(lrc)
  const items = parseLrc(lrc)
  // 恢复向车机下发封面（GWM JSON 的 url / lrcInfo.music.imageUrl 与标准 MediaSession 的 artwork 一并使用）
  const carArtUrl = mInfo.pic ?? ''
  const lrcInfo = items.length
    ? {
        state: 'lrc_result',
        music: {
          id: String(mInfo.id),
          name,
          artist: singer,
          albumName: album,
          duration,
          imageUrl: carArtUrl,
        },
        items,
      }
    : null

  const extras = {
    isRadio: false,
    isTrial: false,
    position: playerState.playInfo.playIndex ?? 0,
    albumName: album,
    ...(lrcInfo ? { lrcInfo } : {}),
  }

  const json = JSON.stringify({
    displayId: 0,
    mediaId: String(mInfo.id),
    title,
    artist,
    album: displayAlbum,
    duration,
    collectible: false,
    collected: false,
    disableNext: false,
    disablePrevious: false,
    first: false,
    last: false,
    url: carArtUrl,
    pkg: PLAYER_PACKAGE,
    seekable: true,
    endless: false,
    mediaMark: 'audio',
    extras: JSON.stringify(extras),
  })

  return { json, title, artist, album: displayAlbum, durationMs: duration, artUrl: carArtUrl }
}

const publishMetadataNow = () => {
  const payload = buildMetadataPayload()
  if (!payload || payload.json === lastMetadataJson) return
  lastMetadataJson = payload.json
  publishGwmMetadata(
    payload.json,
    payload.title,
    payload.artist,
    payload.album,
    payload.durationMs,
    payload.artUrl,
  )
}

const schedulePublishMetadata = (delay = 200) => {
  if (metaTimer) {
    BackgroundTimer.clearTimeout(metaTimer)
    metaTimer = null
  }
  if (delay <= 0) {
    publishMetadataNow()
    return
  }
  metaTimer = BackgroundTimer.setTimeout(() => {
    metaTimer = null
    publishMetadataNow()
  }, delay)
}

const getPositionMs = () => Math.max(0, Math.round((playerState.progress.nowPlayTime || 0) * 1000))

const publishState = (state: number) => {
  publishGwmPlaybackState(state, getPositionMs())
}

const stopPositionTimer = () => {
  if (!positionTimer) return
  BackgroundTimer.clearInterval(positionTimer)
  positionTimer = null
}

const startPositionTimer = () => {
  stopPositionTimer()
  positionTimer = BackgroundTimer.setInterval(() => {
    if (!playerState.isPlay) return
    publishGwmPosition(getPositionMs())
  }, 1000)
}

const handleCommand = (data: { command: string, position?: number }) => {
  if (!data || !data.command) return
  switch (data.command) {
    case 'play':
      play()
      break
    case 'pause':
      void pause()
      break
    case 'toggle':
      togglePlay()
      break
    case 'next':
      void playNext()
      break
    case 'prev':
      void playPrev()
      break
    case 'stop':
      void pause()
      break
    case 'seek': {
      const time = Math.max(0, (data.position ?? 0) / 1000)
      setProgress(time, playerState.progress.maxPlayTime)
      void setCurrentTime(time)
      publishGwmPosition(time * 1000)
      publishState(playerState.isPlay ? GWM_STATE_PLAYING : GWM_STATE_PAUSED)
      break
    }
    default:
      break
  }
}

export const initGwmMedia = () => {
  if (isInitialized) return
  isInitialized = true
  startGwmMedia()

  onGwmMediaCommand(handleCommand)

  global.app_event.on('play', () => {
    publishMetadataNow()
    publishGwmActive(true)
    publishState(GWM_STATE_PLAYING)
    startPositionTimer()
  })
  global.app_event.on('pause', () => {
    publishState(GWM_STATE_PAUSED)
    stopPositionTimer()
  })
  global.app_event.on('stop', () => {
    publishState(GWM_STATE_STOPPED)
    publishGwmActive(false)
    stopPositionTimer()
  })
  global.app_event.on('error', () => {
    publishState(GWM_STATE_PAUSED)
    stopPositionTimer()
  })
  global.app_event.on('playerWaiting', () => {
    publishState(GWM_STATE_BUFFERING)
  })
  global.app_event.on('musicToggled', () => {
    lastMetadataJson = ''
    publishGwmPosition(0)
    // 切歌时歌曲信息与歌词会分两步到达，稍等片刻再上报
    schedulePublishMetadata(300)
  })
  global.app_event.on('lyricUpdated', () => {
    schedulePublishMetadata(50)
  })
  global.app_event.on('notificationLyricUpdated', () => {
    // 当前歌词行变化：刷新 GWM 元数据标题（胶囊/仪表盘/媒体卡片上的歌词行）
    schedulePublishMetadata(50)
  })
  global.app_event.on('picUpdated', () => {
    schedulePublishMetadata(50)
  })
  global.app_event.on('setProgress', (time: number) => {
    publishGwmPosition(Math.max(0, time * 1000))
    publishState(playerState.isPlay ? GWM_STATE_PLAYING : GWM_STATE_PAUSED)
  })

  // 初始化时如果已经有恢复的歌曲，先上报一次
  if (playerState.musicInfo.id) {
    schedulePublishMetadata(500)
    if (playerState.isPlay) {
      publishGwmActive(true)
      publishState(GWM_STATE_PLAYING)
      startPositionTimer()
    }
  }
}
