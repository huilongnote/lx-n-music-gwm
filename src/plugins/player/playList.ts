import TrackPlayer, { State } from 'react-native-track-player'
import { updateWidget } from '@/utils/nativeModules/musicWidget'
import BackgroundTimer from 'react-native-background-timer'
import { defaultUrl } from '@/config'
// import { action as playerAction } from '@/store/modules/player'
import settingState from '@/store/setting/state'
import playerState from '@/store/player/state'


const list: LX.Player.Track[] = []

// 当前通知栏 / 状态栏 / 蓝牙歌词正在显示的歌词行
const notificationLyric = {
  line: '',
  musicId: null as string | null,
}

const defaultUserAgent = 'Mozilla/5.0 (Linux; Android 10; Pixel 3) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/79.0.3945.79 Mobile Safari/537.36'
const wyStreamHeaders = {
  Referer: 'https://music.163.com/',
  Origin: 'https://music.163.com',
}
const httpRxp = /^(https?:\/\/.+|\/.+)/
const wyMediaUrlRxp = /^https?:\/\/(?:[^/]+\.)?music\.126\.net\//

export const state = {
  isPlaying: false,
  prevDuration: -1,
}

const formatMusicInfo = (musicInfo: LX.Player.PlayMusic) => {
  return 'progress' in musicInfo ? {
    id: musicInfo.id,
    pic: musicInfo.metadata.musicInfo.meta.picUrl,
    name: musicInfo.metadata.musicInfo.name,
    singer: musicInfo.metadata.musicInfo.singer,
    album: musicInfo.metadata.musicInfo.meta.albumName,
  } : {
    id: musicInfo.id,
    pic: musicInfo.meta.picUrl,
    name: musicInfo.name,
    singer: musicInfo.singer,
    album: musicInfo.meta.albumName,
  }
}

const getTrackSource = (musicInfo: LX.Player.PlayMusic) => {
  return 'progress' in musicInfo ? musicInfo.metadata.musicInfo.source : musicInfo.source
}

const getTrackHeaders = (musicInfo: LX.Player.PlayMusic, url?: string) => {
  if (!url || !/^https?:\/\//.test(url) || wyMediaUrlRxp.test(url)) return undefined
  const source = getTrackSource(musicInfo)
  return source === 'wy' ? wyStreamHeaders : undefined
}

const getTrackUserAgent = (musicInfo: LX.Player.PlayMusic, url?: string) => {
  if (!url || !/^https?:\/\//.test(url)) return undefined
  if (getTrackSource(musicInfo) === 'wy' && wyMediaUrlRxp.test(url)) return ''
  return defaultUserAgent
}

const buildTrackExtra = (musicInfo: LX.Player.PlayMusic, url?: string) => {
  const headers = getTrackHeaders(musicInfo, url)
  const userAgent = getTrackUserAgent(musicInfo, url)
  return {
    ...(userAgent != null ? { userAgent } : {}),
    ...(headers ? { headers } : {}),
  }
}

const buildTracks = (musicInfo: LX.Player.PlayMusic, url?: LX.Player.Track['url'], duration?: LX.Player.Track['duration']): LX.Player.Track[] => {
  const mInfo = formatMusicInfo(musicInfo)
  const track = [] as LX.Player.Track[]
  const isShowNotificationImage = settingState.setting['player.isShowNotificationImage']
  const album = mInfo.album || undefined
  const artwork = isShowNotificationImage && mInfo.pic && httpRxp.test(mInfo.pic) ? mInfo.pic : undefined
  const extra = typeof url === 'string' ? buildTrackExtra(musicInfo, url) : {}
  if (url) {
    track.push({
      id: `${mInfo.id}__//${Math.random()}__//${url}`,
      url,
      title: mInfo.name || 'Unknow',
      artist: mInfo.singer || 'Unknow',
      album,
      artwork,
      ...extra,
      musicId: mInfo.id,
      // original: { ...musicInfo },
      duration,
    })
  }
  track.push({
    id: `${mInfo.id}__//${Math.random()}__//default`,
    url: defaultUrl,
    title: mInfo.name || 'Unknow',
    artist: mInfo.singer || 'Unknow',
    album,
    artwork,
    musicId: mInfo.id,
    // original: { ...musicInfo },
    duration: 0,
  })
  return track
  // console.log('buildTrack', musicInfo.name, url)
}

// const buildTrack = (musicInfo: LX.Player.PlayMusic, url: LX.Player.Track['url'], duration?: LX.Player.Track['duration']): LX.Player.Track => {
//   const mInfo = formatMusicInfo(musicInfo)
//   const isShowNotificationImage = settingState.setting['player.isShowNotificationImage']
//   const album = mInfo.album || undefined
//   const artwork = isShowNotificationImage && mInfo.pic && httpRxp.test(mInfo.pic) ? mInfo.pic : undefined
//   return url
//     ? {
//         id: `${mInfo.id}__//${Math.random()}__//${url}`,
//         url,
//         title: mInfo.name || 'Unknow',
//         artist: mInfo.singer || 'Unknow',
//         album,
//         artwork,
//         userAgent: defaultUserAgent,
//         musicId: `${mInfo.id}`,
//         original: { ...musicInfo },
//         duration,
//       }
//     : {
//         id: `${mInfo.id}__//${Math.random()}__//default`,
//         url: defaultUrl,
//         title: mInfo.name || 'Unknow',
//         artist: mInfo.singer || 'Unknow',
//         album,
//         artwork,
//         musicId: `${mInfo.id}`,
//         original: { ...musicInfo },
//         duration: 0,
//       }
// }

export const isTempTrack = (trackId: string) => /\/\/default$/.test(trackId)


export const getCurrentTrackId = async () => {
  const currentTrackIndex = await TrackPlayer.getCurrentTrack()
  return list[currentTrackIndex]?.id
}
export const getCurrentTrack = async () => {
  const currentTrackIndex = await TrackPlayer.getCurrentTrack()
  return list[currentTrackIndex]
}

export const updateMetaData = async (musicInfo: LX.Player.MusicInfo, isPlay: boolean, _lyric?: string, force = false) => {
  if (!force && isPlay == state.isPlaying) {
    const duration = await TrackPlayer.getDuration()
    if (state.prevDuration != duration) {
      state.prevDuration = duration
      const trackInfo = await getCurrentTrack()
      if (trackInfo && musicInfo) {
        delayUpdateMusicInfo(musicInfo)
      }
    }
  } else {
    const [duration, trackInfo] = await Promise.all([TrackPlayer.getDuration(), getCurrentTrack()])
    state.prevDuration = duration
    if (trackInfo && musicInfo) {
      delayUpdateMusicInfo(musicInfo)
    }
  }
}

export const initTrackInfo = async (musicInfo: LX.Player.PlayMusic, mInfo: LX.Player.MusicInfo) => {
  const tracks = buildTracks(musicInfo)
  await TrackPlayer.add(tracks).then(() => list.push(...tracks))
  const queue = await TrackPlayer.getQueue() as LX.Player.Track[]
  await TrackPlayer.skip(queue.findIndex(t => t.id == tracks[0].id))
  delayUpdateMusicInfo(mInfo)
}


const handlePlayMusic = async (musicInfo: LX.Player.PlayMusic, url: string, time: number) => {
  // console.log(tracks, time)
  const tracks = buildTracks(musicInfo, url)
  const track = tracks[0]
  // await updateMusicInfo(track)
  const currentTrackIndex = await TrackPlayer.getCurrentTrack()
  await TrackPlayer.add(tracks).then(() => list.push(...tracks))
  const queue = await TrackPlayer.getQueue() as LX.Player.Track[]
  await TrackPlayer.skip(queue.findIndex(t => t.id == track.id))

  if (currentTrackIndex == null) {
    if (!isTempTrack(track.id as string)) {
      if (time) await TrackPlayer.seekTo(time)
      if (global.lx.restorePlayInfo) {
        await TrackPlayer.pause()
        // let startupAutoPlay = settingState.setting['player.startupAutoPlay']
        global.lx.restorePlayInfo = null

        // TODO startupAutoPlay
        // if (startupAutoPlay) store.dispatch(playerAction.playMusic())
      } else {
        await TrackPlayer.play()
      }
    }
  } else {
    await TrackPlayer.pause()
    if (!isTempTrack(track.id as string)) {
      await TrackPlayer.seekTo(time)
      await TrackPlayer.play()
    }
  }

  if (queue.length > 2) {
    void TrackPlayer.remove(Array(queue.length - 2).fill(null).map((_, i) => i)).then(() => list.splice(0, list.length - 2))
  }
}
let playPromise = Promise.resolve()
let actionId = Math.random()
export const playMusic = (musicInfo: LX.Player.PlayMusic, url: string, time: number) => {
  const id = actionId = Math.random()
  void playPromise.finally(() => {
    if (id != actionId) return
    playPromise = handlePlayMusic(musicInfo, url, time)
  })
}

// let musicId = null
// let duration = 0
let prevArtwork: string | undefined

/**
 * 计算通知栏 / 媒体卡片 / 蓝牙需要显示的信息
 * - 蓝牙歌词开启且当前有歌词行：主标题为歌词，副标题为“歌名 - 歌手”
 * - 通知栏歌词开启且正在播放且有歌词行：主标题为歌名，副标题为当前歌词
 * - 其他情况：主标题歌名，副标题歌手，专辑单独展示
 */
export const getNowPlayingDisplay = (mInfo: LX.Player.MusicInfo, isPlaying: boolean) => {
  const name = mInfo.name || 'Unknow'
  const singer = mInfo.singer ?? ''
  const album = mInfo.album ?? ''
  const line = notificationLyric.musicId == mInfo.id ? notificationLyric.line : ''
  // 副标题：歌名 - 歌手；歌名里已包含歌手名时不再重复追加
  const subtitle = singer && !name.includes(singer) ? `${name} - ${singer}` : name
  // 有当前歌词行时固定：主标题=歌词行（车机顶部胶囊只显示主标题），副标题=歌名(歌手)
  // 不再依赖“蓝牙歌词”开关（老版本持久化可能为关闭，会导致主副标题颠倒、胶囊无歌词）
  if (line) {
    return {
      title: line,
      artist: subtitle,
      album,
    }
  }
  return { title: name, artist: singer, album }
}

const updateMetaInfo = async (mInfo: LX.Player.MusicInfo) => {
  state.isPlaying = await TrackPlayer.getState() == State.Playing
  let artwork = mInfo.pic ?? prevArtwork
  if (mInfo.pic) prevArtwork = mInfo.pic
  const widgetArtwork = artwork
  if (!settingState.setting['player.isShowNotificationImage']) artwork = undefined
  const display = getNowPlayingDisplay(mInfo, state.isPlaying)
  await TrackPlayer.updateNowPlayingMetadata({
    title: display.title,
    artist: display.artist,
    album: display.album || undefined,
    artwork,
    duration: Math.max(0, state.prevDuration || 0),
  }, state.isPlaying)

  void TrackPlayer.updateNowPlayingTitles(
    Math.max(0, state.prevDuration || 0) * 1000,
    display.title,
    display.artist,
    display.album,
  )

  // Update home screen widget
  const widgetTitle = mInfo.name ?? 'LX-N Music'
  const widgetArtist = mInfo.singer ? `${mInfo.singer}${mInfo.album ? ` · ${mInfo.album}` : ''}` : '未在播放'
  void updateWidget(widgetTitle, widgetArtist, state.isPlaying, widgetArtwork).catch(() => { })
}

/**
 * 更新当前歌词行并同步到通知栏媒体卡片
 */
export const setNotificationLyricLine = (line: string) => {
  const value = line ?? ''
  const musicId = playerState.musicInfo.id
  if (notificationLyric.line === value && notificationLyric.musicId === musicId) return
  notificationLyric.line = value
  notificationLyric.musicId = musicId
  // 通知 GWM 车机桥接等监听者：当前歌词行变了，需要立即刷新媒体标题
  global.app_event.notificationLyricUpdated()
  const setting = settingState.setting
  if (!setting['player.isShowNotificationLyric'] && !setting['player.isShowBluetoothLyric']) return
  refreshNotificationNowPlaying()
}

/**
 * 按当前播放信息与歌词行刷新通知栏媒体卡片
 */
export const refreshNotificationNowPlaying = () => {
  const mInfo = playerState.musicInfo
  if (!mInfo.id) return
  const display = getNowPlayingDisplay(mInfo, playerState.isPlay)
  void TrackPlayer.updateNowPlayingTitles(
    Math.max(0, state.prevDuration || 0) * 1000,
    display.title,
    display.artist,
    display.album,
  )
}

/**
 * 移除通知栏歌词行（切换歌曲 / 停止播放 / 关闭歌词时调用）
 */
export const clearNotificationLyricLine = () => {
  notificationLyric.line = ''
  notificationLyric.musicId = null
}


// 解决快速切歌导致的通知栏歌曲信息与当前播放歌曲对不上的问题
const debounceUpdateMetaInfoTools = {
  updateMetaPromise: Promise.resolve(),
  musicInfo: null as LX.Player.MusicInfo | null,
  debounce(fn: (musicInfo: LX.Player.MusicInfo, lyric?: string) => void | Promise<void>) {
    // let delayTimer = null
    let isDelayRun = false
    let timer: number | null = null
    let _musicInfo: LX.Player.MusicInfo | null = null
    let _lyric: string | undefined
    return (musicInfo: LX.Player.MusicInfo, lyric?: string) => {
      // console.log('debounceUpdateMetaInfoTools', musicInfo)
      if (timer) {
        BackgroundTimer.clearTimeout(timer)
        timer = null
      }
      // if (delayTimer) {
      //   BackgroundTimer.clearTimeout(delayTimer)
      //   delayTimer = null
      // }
      if (isDelayRun) {
        _musicInfo = musicInfo
        _lyric = lyric
        timer = BackgroundTimer.setTimeout(() => {
          timer = null
          let musicInfo = _musicInfo
          let lyric = _lyric
          _musicInfo = null
          _lyric = undefined
          if (!musicInfo) return
          // isDelayRun = false
          void fn(musicInfo, lyric)
        }, 500)
      } else {
        isDelayRun = true
        void fn(musicInfo, lyric)
        BackgroundTimer.setTimeout(() => {
          // delayTimer = null
          isDelayRun = false
        }, 500)
      }
    }
  },
  init() {
    return this.debounce(async (musicInfo: LX.Player.MusicInfo, lyric?: string) => {
      this.musicInfo = musicInfo
      return this.updateMetaPromise.then(() => {
        // console.log('run')
        if (this.musicInfo?.id === musicInfo.id) {
          this.updateMetaPromise = updateMetaInfo(musicInfo)
        }
      })
    })
  },
}

export const delayUpdateMusicInfo = debounceUpdateMetaInfoTools.init()

// export const delayUpdateMusicInfo = ((fn, delay = 800) => {
//   let delayTimer = null
//   let isDelayRun = false
//   let timer = null
//   let _track = null
//   return track => {
//     _track = track
//     if (timer) {
//       BackgroundTimer.clearTimeout(timer)
//       timer = null
//     }
//     if (isDelayRun) {
//       if (delayTimer) {
//         BackgroundTimer.clearTimeout(delayTimer)
//         delayTimer = null
//       }
//       timer = BackgroundTimer.setTimeout(() => {
//         timer = null
//         let track = _track
//         _track = null
//         isDelayRun = false
//         fn(track)
//       }, delay)
//     } else {
//       isDelayRun = true
//       fn(track)
//       delayTimer = BackgroundTimer.setTimeout(() => {
//         delayTimer = null
//         isDelayRun = false
//       }, 500)
//     }
//   }
// })(track => {
//   console.log('+++++delayUpdateMusicPic+++++', track.artwork)
//   updateMetaInfo(track)
// })
