const fs = require('node:fs')
const path = require('node:path')

/**
 * 通知栏播放信息 / 通知栏歌词 / 状态栏歌词依赖补丁
 * 修改 node_modules 中 react-native-track-player 的原生实现：
 * 1. 通知渠道转为低打扰的媒体渠道，并同步展示字段
 * 2. MediaSession 保留媒体按键 / 播放控制 flags，并绑定点击回到应用的 sessionActivity
 * 3. 先激活 MediaSession 再更新元数据，避免更新过程中把前台通知移除
 * 4. Android 14+ 以 mediaPlayback 前台服务类型启动通知，异常时降级避免崩溃
 * 5. updateNowPlayingTitles 同步更新通知内容，供通知栏歌词实时刷新
 * 6. 前台占位通知显示应用名而不是空白；服务重启时不重建 MusicManager
 */

const MARKER = 'LXN notification v2'
const root = path.join(__dirname, 'node_modules/react-native-track-player/android/src/main/java/com/guichaguri/trackplayer')

const replaceOnce = (source, search, replacement, label) => {
  const index = source.indexOf(search)
  if (index < 0) throw new Error(`patchNotification: anchor not found: ${label}`)
  if (source.indexOf(search, index + 1) >= 0) throw new Error(`patchNotification: anchor not unique: ${label}`)
  return source.slice(0, index) + replacement + source.slice(index + search.length)
}

const withLineEndings = (text, original) => text.replace(/\n/g, original.includes('\r\n') ? '\r\n' : '\n')

const patchUtils = (source) => {
  if (source.includes(MARKER)) return source
  let text = source.replace(/\r\n/g, '\n')
  text = text.replace(
    'public class Utils {',
    `public class Utils {\n    // ${MARKER}`,
  )
  text = replaceOnce(
    text,
    `            NotificationChannel channel = new NotificationChannel(
                Utils.NOTIFICATION_CHANNEL,
                "MusicService",
                NotificationManager.IMPORTANCE_DEFAULT
            );
            channel.setShowBadge(false);
            channel.setSound(null, null);`,
    `            // 媒体播放通知使用低打扰渠道，渠道名显示为应用名，方便在系统设置里识别
            NotificationChannel channel = new NotificationChannel(
                Utils.NOTIFICATION_CHANNEL,
                context.getApplicationInfo().loadLabel(context.getPackageManager()),
                NotificationManager.IMPORTANCE_LOW
            );
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableVibration(false);
            channel.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);`,
    'Utils channel',
  )
  return withLineEndings(text, source)
}

const patchMetadataManager = (source) => {
  if (source.includes(MARKER)) return source
  let text = source.replace(/\r\n/g, '\n')
  text = text.replace(
    'public class MetadataManager {',
    `public class MetadataManager {\n    // ${MARKER}`,
  )
  text = replaceOnce(
    text,
    '        session.setFlags(MediaSessionCompat.FLAG_HANDLES_QUEUE_COMMANDS);',
    `        // 保留媒体按键与播放控制 flags，保证各系统媒体面板能识别当前会话
        session.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS
                | MediaSessionCompat.FLAG_HANDLES_QUEUE_COMMANDS);`,
    'session flags',
  )
  text = replaceOnce(
    text,
    '        builder.setContentIntent(PendingIntent.getActivity(context, 0, openApp, PendingIntent.FLAG_CANCEL_CURRENT));',
    `        int openAppFlags = PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) openAppFlags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentIntent = PendingIntent.getActivity(context, 0, openApp, openAppFlags);
        builder.setContentIntent(contentIntent);
        // 锁屏、控制中心等系统媒体面板点击时回到应用
        session.setSessionActivity(contentIntent);`,
    'content intent',
  )
  text = replaceOnce(
    text,
    '        builder.setCategory(NotificationCompat.CATEGORY_TRANSPORT);',
    `        builder.setCategory(NotificationCompat.CATEGORY_TRANSPORT);
        builder.setOnlyAlertOnce(true);
        builder.setOngoing(true);
        builder.setPriority(NotificationCompat.PRIORITY_LOW);`,
    'builder category',
  )
  text = replaceOnce(
    text,
    `    public void updateNowPlayingTitles(ExoPlayback playback, long duration, String title, String artist, String album) {
      MediaMetadataCompat.Builder metadata = new MediaMetadataCompat.Builder();
      metadata.putString(METADATA_KEY_TITLE, title);
      metadata.putString(METADATA_KEY_ARTIST, artist);
      metadata.putString(METADATA_KEY_ALBUM, album);
      if (prevArtwork != null) {
        metadata.putString(METADATA_KEY_ALBUM_ART_URI, prevArtwork.toString());
      }
      if (prevArtResource != null) {
        metadata.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, prevArtResource);
      }
      metadata.putLong(METADATA_KEY_DURATION, duration);
      session.setMetadata(metadata.build());
      updatePlaybackState(playback);
    }`,
    `    public void updateNowPlayingTitles(ExoPlayback playback, long duration, String title, String artist, String album) {
      MediaMetadataCompat.Builder metadata = new MediaMetadataCompat.Builder();
      metadata.putString(METADATA_KEY_TITLE, title);
      metadata.putString(METADATA_KEY_ARTIST, artist);
      metadata.putString(METADATA_KEY_ALBUM, album);
      // 同步展示字段，保证状态栏、锁屏、控制中心、车机显示完整
      metadata.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title);
      metadata.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, artist);
      metadata.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, album);
      if (prevArtwork != null) {
        metadata.putString(METADATA_KEY_ALBUM_ART_URI, prevArtwork.toString());
      }
      if (prevArtResource != null) {
        metadata.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, prevArtResource);
      }
      if (duration > 0) {
        metadata.putLong(METADATA_KEY_DURATION, duration);
      }
      session.setMetadata(metadata.build());
      // 歌词行实时变化时同步刷新通知栏内容（Android 12 及以下、展开通知卡片依赖这里）
      builder.setContentTitle(title);
      builder.setContentText(artist);
      builder.setSubText(album);
      updatePlaybackState(playback);
      updateNotification();
    }`,
    'updateNowPlayingTitles',
  )
  text = replaceOnce(
    text,
    `        if(session.isActive()) {
            service.startForeground(1, builder.build());
        } else {
            service.stopForeground(true);
        }`,
    `        if(session.isActive()) {
            android.app.Notification notification = builder.build();
            // Android 10+ 以媒体播放类型启动前台服务，兼容 Android 14+ 的前台服务类型要求；
            // 个别系统或权限异常时降级为普通前台通知并记录日志，不能让异常中断通知刷新
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    service.startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    service.startForeground(1, notification);
                }
            } catch (Throwable e) {
                android.util.Log.e(Utils.LOG, "startForeground(mediaPlayback) failed, fallback to default", e);
                try {
                    service.startForeground(1, notification);
                } catch (Throwable e2) {
                    android.util.Log.e(Utils.LOG, "startForeground failed", e2);
                }
            }
        } else {
            service.stopForeground(true);
        }`,
    'updateNotification',
  )
  return withLineEndings(text, source)
}

const patchMusicBinder = (source) => {
  if (source.includes(MARKER)) return source
  let text = source.replace(/\r\n/g, '\n')
  text = text.replace(
    'public class MusicBinder extends Binder {',
    `public class MusicBinder extends Binder {\n    // ${MARKER}`,
  )
  text = replaceOnce(
    text,
    `    public void updateNowPlayingMetadata(NowPlayingMetadata nowPlaying, boolean isPlaying) {
        MetadataManager metadata = manager.getMetadata();

        // TODO elapsedTime
        metadata.updateMetadata(getPlayback(), nowPlaying, isPlaying);
        metadata.setActive(true);
    }`,
    `    public void updateNowPlayingMetadata(NowPlayingMetadata nowPlaying, boolean isPlaying) {
        MetadataManager metadata = manager.getMetadata();

        // 先激活会话（进入前台）再填充元数据，避免 updateMetadata 内因会话未激活而 stopForeground 把通知移除
        metadata.setActive(true);
        // TODO elapsedTime
        metadata.updateMetadata(getPlayback(), nowPlaying, isPlaying);
    }`,
    'binder updateNowPlayingMetadata',
  )
  text = replaceOnce(
    text,
    `    public void updateNowPlayingTitles(long duration, String title, String artist, String album) {
      MetadataManager metadata = manager.getMetadata();
      metadata.updateNowPlayingTitles(getPlayback(), duration, title, artist, album);
      MediaSessionCompat session = metadata.getSession();
      if (session.isActive()) return;
      session.setActive(true);
    }`,
    `    public void updateNowPlayingTitles(long duration, String title, String artist, String album) {
      MetadataManager metadata = manager.getMetadata();
      // 先确保会话已激活并进入前台，再刷新标题/歌词内容
      metadata.setActive(true);
      metadata.updateNowPlayingTitles(getPlayback(), duration, title, artist, album);
      MediaSessionCompat session = metadata.getSession();
      if (session.isActive()) return;
      session.setActive(true);
    }`,
    'binder updateNowPlayingTitles',
  )
  return withLineEndings(text, source)
}

const patchMusicService = (source) => {
  if (source.includes(MARKER)) return source
  let text = source.replace(/\r\n/g, '\n')
  text = text.replace(
    'public class MusicService extends HeadlessJsTaskService {',
    `public class MusicService extends HeadlessJsTaskService {\n    // ${MARKER}`,
  )
  const placeholder = 'new NotificationCompat.Builder(this, channel).build()'
  // 占位通知显示应用名，避免在歌曲信息到达前出现一条完全没有文字的常驻通知
  const validPlaceholder = 'new NotificationCompat.Builder(this, channel).setSmallIcon(com.guichaguri.trackplayer.R.drawable.play).setContentTitle(getApplicationInfo().loadLabel(getPackageManager())).setContentText("").setOngoing(true).build()'
  if (!text.includes(placeholder)) throw new Error('patchNotification: MusicService placeholder not found')
  text = text.split(placeholder).join(validPlaceholder)
  text = replaceOnce(
    text,
    `        manager = new MusicManager(this);
        handler = new Handler();

        super.onStartCommand(intent, flags, startId);`,
    `        // 服务已被系统重复拉起时不重建 MusicManager，否则会丢掉当前的通知与会话状态
        if (manager == null) manager = new MusicManager(this);
        if (handler == null) handler = new Handler();

        super.onStartCommand(intent, flags, startId);`,
    'MusicService onStartCommand',
  )
  return withLineEndings(text, source)
}

const patchRntpManifest = (source) => {
  if (source.includes(MARKER)) return source
  let text = source.replace(/\r\n/g, '\n')
  text = replaceOnce(
    text,
    '    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />',
    `    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n    <!-- ${MARKER} -->\n    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />`,
    'rntp manifest permission',
  )
  text = replaceOnce(
    text,
    '<service android:name=".service.MusicService" android:enabled="true" android:exported="true">',
    '<service android:name=".service.MusicService" android:enabled="true" android:exported="true" android:foregroundServiceType="mediaPlayback">',
    'rntp manifest service',
  )
  return withLineEndings(text, source)
}

const patchFile = (relativePath, patcher) => {
  const target = path.join(root, relativePath)
  const original = fs.readFileSync(target, 'utf8')
  const patched = patcher(original)
  if (patched !== original) fs.writeFileSync(target, patched)
}

const apply = () => {
  patchFile('service/Utils.java', patchUtils)
  patchFile('service/metadata/MetadataManager.java', patchMetadataManager)
  patchFile('service/MusicBinder.java', patchMusicBinder)
  patchFile('service/MusicService.java', patchMusicService)
  patchFile('../../../../AndroidManifest.xml', patchRntpManifest)
  console.log('Notification patch applied')
}

if (require.main === module) apply()
module.exports = { apply, patchUtils, patchMetadataManager, patchMusicBinder, patchMusicService, patchRntpManifest }
