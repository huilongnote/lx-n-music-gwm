package com.lxnetease.music.mobile.gwm;

import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.media.MediaBrowserServiceCompat;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.lxnetease.music.mobile.MainActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 长城 GWM 车机（Coffee OS 等）媒体中心协议适配服务。
 *
 * 车机媒体中心（负责顶部胶囊 / 仪表盘 / 媒体卡片 / 歌词）不会读取普通的
 * MediaSession 元数据，而是通过带有 com.gwm.app.media.action.session +
 * com.gwm.app.media.server 的 MediaBrowserService 发现媒体源，再监听该会话
 * 发出的 com.gwm.media.service.* 会话事件：
 *   - METADATA_CHANGED（GwmMetadata JSON，extras 里可内嵌 lrcInfo 逐行歌词）
 *   - PLAYBACK_STATE / POSITION_CHANGED_EVENT
 *   - PLAYER_ACTIVE_EVENT
 * 车机的播放/暂停/上下曲等按键则以 CONTROLLER_COMMAND_MEDIA_* 命令通过
 * MediaSession 回调下发。
 */
public class GwmMediaService extends MediaBrowserServiceCompat {
  private static final String TAG = "LxnGwmMedia";
  // 与酷狗车机版保持一致，便于车机媒体中心按组件/标签对接
  private static final String ROOT_ID = "Kugou_Media";
  private static final String SESSION_TAG = "Kugou_Media";
  // 清单中实际声明的服务组件（伪装酷狗包名后的组件名）
  private static final String SERVICE_CLASS = "com.kugou.framework.player.MediaService";

  public static final String ACTION_SESSION = "com.gwm.app.media.action.session";
  public static final String CATEGORY_SERVER = "com.gwm.app.media.server";

  private static final String EVENT_METADATA = "com.gwm.media.service.METADATA_CHANGED";
  private static final String EXTRA_METADATA = "com.gwm.media.service.extra.METADATA_CHANGED";
  private static final String EVENT_PLAYBACK_STATE = "com.gwm.media.service.PLAYBACK_STATE";
  private static final String EXTRA_PLAYBACK_STATE = "com.gwm.media.service.extra.PLAYBACK_STATE";
  private static final String EVENT_POSITION = "com.gwm.media.service.POSITION_CHANGED_EVENT";
  private static final String EXTRA_POSITION = "com.gwm.media.service.extra.PLAYER_POSITION";
  private static final String EVENT_ACTIVE = "com.gwm.media.service.PLAYER_ACTIVE_EVENT";
  private static final String EXTRA_ACTIVE = "com.gwm.media.service.extra.IS_PLAYER_ACTIVATED";
  private static final String EXTRA_FOCUS_ABANDON = "com.gwm.media.service.extra.IS_FOCUS_ABANDON";

  private static final String BUNDLE_TIMESTAMP = "BUNDLE_TIMESTAMP";
  private static final String BUNDLE_DISPLAY_ID = "BUNDLE_DISPLAY_ID";
  private static final String BUNDLE_ZONE_ID = "BUNDLE_ZONE_ID";
  private static final String BUNDLE_STATUS = "BUNDLE_STATUS";
  private static final String BUNDLE_SEEK_TO = "BUNDLE_SEEK_TO";

  private static final String CMD_PLAY = "CONTROLLER_COMMAND_MEDIA_PLAY";
  private static final String CMD_PLAY_AUTO = "CONTROLLER_COMMAND_MEDIA_PLAY_AUTO";
  private static final String CMD_PLAY_PAUSE = "CONTROLLER_COMMAND_MEDIA_PLAY_PAUSE";
  private static final String CMD_PAUSE = "CONTROLLER_COMMAND_MEDIA_PAUSE";
  private static final String CMD_STOP = "CONTROLLER_COMMAND_MEDIA_STOP";
  private static final String CMD_NEXT = "CONTROLLER_COMMAND_MEDIA_SKIP_TO_NEXT";
  private static final String CMD_PREV = "CONTROLLER_COMMAND_MEDIA_SKIP_TO_PREVIOUS";
  private static final String CMD_SEEK = "CONTROLLER_COMMAND_MEDIA_SEEK_TO";
  private static final String CMD_REPLAY = "CONTROLLER_COMMAND_MEDIA_REPLAY";
  // 车机方控按键真正的下发通道：extras 里带 BUNDLE_KEY_CODE / BUNDLE_KEY_ACTION / BUNDLE_REPEAT_COUNT
  private static final String CMD_KEY_EVENT = "CONTROLLER_COMMAND_MEDIA_KEY_EVENT";
  private static final String KEY_CODE_FIELD = "BUNDLE_KEY_CODE";
  private static final String KEY_ACTION_FIELD = "BUNDLE_KEY_ACTION";
  private static final String KEY_REPEAT_FIELD = "BUNDLE_REPEAT_COUNT";
  private static final long KEY_EVENT_DOWN_FALLBACK_MS = 350L;

  private static GwmMediaService sInstance;
  private static volatile boolean sStarted = false;

  // ---------------- 方向盘 / 媒体按键 ----------------
  /** 同一按键 250ms 内只处理一次（广播接收器与会话回调可能同时收到同一次按键） */
  private static final long KEY_DEBOUNCE_MS = 250L;
  private static long sLastKeyCode = -1;
  private static long sLastKeyAt = 0L;
  /** 服务还没创建时收到的按键动作，等 onCreate 后补执行 */
  private static String sPendingKeyAction;
  private BroadcastReceiver mMediaButtonReceiver;
  private boolean mMediaButtonRegistered = false;
  private Runnable mPendingKeyDownRunnable;
  private String mPendingKeyDownAction;

  /**
   * 按键诊断日志（排查用）：build14 的临时 Toast 已移除，只写 logcat，不干扰车机界面。
   */
  public static void diag(Context context, final String msg) {
    Log.d(TAG, "DIAG " + msg);
  }

  /** 标准媒体控制按钮（方控 / 车机媒体面板依赖 actions 才能显示对应按键） */
  private static final long PLAYBACK_ACTIONS = PlaybackStateCompat.ACTION_PLAY
      | PlaybackStateCompat.ACTION_PAUSE
      | PlaybackStateCompat.ACTION_PLAY_PAUSE
      | PlaybackStateCompat.ACTION_STOP
      | PlaybackStateCompat.ACTION_SKIP_TO_NEXT
      | PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
      | PlaybackStateCompat.ACTION_SEEK_TO
      | PlaybackStateCompat.ACTION_FAST_FORWARD
      | PlaybackStateCompat.ACTION_REWIND
      | PlaybackStateCompat.ACTION_SET_REPEAT_MODE
      | PlaybackStateCompat.ACTION_SET_SHUFFLE_MODE;

  private MediaSessionCompat mSession;
  private final Handler mMainHandler = new Handler(Looper.getMainLooper());

  private int mLastPlaybackState = PlaybackStateCompat.STATE_NONE;
  private String mTitle = "";
  private String mArtist = "";
  private String mAlbum = "";
  private long mDurationMs = 0L;
  private String mArtUrl = "";
  private Bitmap mArtBitmap;
  private String mArtBitmapUrl;
  private String mLoadingArtUrl;

  // ---------------- 原生歌词驱动 / 命令兜底 ----------------
  private static final Object LOCK = new Object();
  /** 歌词/进度刷新周期：原生自行推进，不依赖 JS 定时器，应用退后台也不会卡歌词 */
  private static final long LYRIC_TICK_MS = 250L;
  /** 位置事件上报间隔 */
  private static final long POSITION_EVENT_INTERVAL_MS = 1000L;
  /** 发给 JS 的命令超过该时间没有状态变化，则由原生直接控制播放器 */
  private static final long COMMAND_FALLBACK_DELAY_MS = 450L;
  /** 歌词行提前量，让切换略微跟手 */
  private static final long LYRIC_ADVANCE_MS = 60L;

  private static class LrcLine {
    final long time;
    final String text;

    LrcLine(long time, String text) {
      this.time = time;
      this.text = text;
    }
  }

  private JSONObject mGwmRoot; // 最近一次 JS 下发的 GWM 元数据 JSON
  private final List<LrcLine> mLrcLines = new ArrayList<>();
  private boolean mHasNativeLyric = false;
  private String mSubtitle = "";
  private String mFallbackTitle = "";
  private String mFallbackArtist = "";
  private String mLastSentTitle;
  private String mLastSentArtist;
  private String mLastSentJson;
  private String mCurLineText = "";
  private String mJsAlbum = "";
  private long mJsDuration = 0L;
  private String mJsArtUrl = "";
  private long mAnchorPosMs = 0L;
  private long mAnchorAtMs = 0L;
  private boolean mPlaying = false;
  private boolean mTickerRunning = false;
  private long mLastPosTickAt = 0L;

  // 命令兜底：JS 被系统冻结时，直接通过 TrackPlayer 的 MusicBinder 控制 ExoPlayer
  private IBinder mMusicBinder;
  private boolean mMusicBound = false;
  private String mPendingNativeAction;
  private long mPendingNativePosition = 0L;

  private final ServiceConnection mMusicConnection = new ServiceConnection() {
    @Override
    public void onServiceConnected(ComponentName name, IBinder binder) {
      synchronized (LOCK) {
        mMusicBinder = binder;
      }
      runPendingNativeControl();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
      synchronized (LOCK) {
        mMusicBinder = null;
        mMusicBound = false;
      }
    }
  };

  private final Runnable mTicker = new Runnable() {
    @Override
    public void run() {
      boolean needMeta = false;
      boolean sendPos = false;
      long pos = 0L;
      synchronized (LOCK) {
        if (!mPlaying) {
          mTickerRunning = false;
          return;
        }
        pos = currentPosLocked();
        if (mHasNativeLyric) {
          String line = findLineLocked(pos);
          if (!TextUtils.equals(line, mCurLineText)) {
            mCurLineText = line;
            needMeta = true;
          }
        }
        long now = SystemClock.elapsedRealtime();
        if (now - mLastPosTickAt >= POSITION_EVENT_INTERVAL_MS - 50L) {
          mLastPosTickAt = now;
          sendPos = true;
        }
      }
      if (needMeta) publishCurrentMetadata(false);
      if (sendPos) emitPositionOnly(pos);
      boolean stillPlaying;
      synchronized (LOCK) {
        stillPlaying = mPlaying;
      }
      if (stillPlaying) {
        mMainHandler.postDelayed(this, LYRIC_TICK_MS);
      } else {
        mTickerRunning = false;
      }
    }
  };

  /** 在主线程上按需启动/停止歌词与进度定时器（所有调度都在主线程串行执行，避免重复计时链） */
  private final Runnable mTickerStarter = new Runnable() {
    @Override
    public void run() {
      boolean play;
      synchronized (LOCK) {
        play = mPlaying;
      }
      mMainHandler.removeCallbacks(mTicker);
      if (play) {
        mTickerRunning = true;
        mLastPosTickAt = SystemClock.elapsedRealtime();
        mMainHandler.postDelayed(mTicker, LYRIC_TICK_MS);
      } else {
        mTickerRunning = false;
      }
    }
  };

  private final MediaSessionCompat.Callback mCallback = new MediaSessionCompat.Callback() {
    @Override
    public void onCommand(String command, Bundle extras, ResultReceiver cb) {
      Log.d(TAG, "onCommand: " + command);
      diag(GwmMediaService.this, "会话命令: " + command);
      boolean handled = handleCommand(command, extras);
      if (cb != null) cb.send(handled ? 0 : -1, handled ? successBundle() : errorBundle());
    }

    @Override
    public void onPlay() {
      diag(GwmMediaService.this, "会话回调: onPlay");
      emitCommand("play", -1);
    }

    @Override
    public void onPause() {
      diag(GwmMediaService.this, "会话回调: onPause");
      emitCommand("pause", -1);
    }

    @Override
    public void onStop() {
      diag(GwmMediaService.this, "会话回调: onStop");
      emitCommand("stop", -1);
    }

    @Override
    public void onSkipToNext() {
      diag(GwmMediaService.this, "会话回调: onSkipToNext");
      emitCommand("next", -1);
    }

    @Override
    public void onSkipToPrevious() {
      diag(GwmMediaService.this, "会话回调: onSkipToPrevious");
      emitCommand("prev", -1);
    }

    @Override
    public void onSeekTo(long pos) {
      diag(GwmMediaService.this, "会话回调: onSeekTo " + pos);
      emitCommand("seek", pos);
    }

    @Override
    public boolean onMediaButtonEvent(Intent mediaButtonEvent) {
      // 系统层媒体按键（dispatchMediaKeyEvent / 会话媒体按钮）走这里，直接原生处理
      if (mediaButtonEvent != null) {
        try {
          KeyEvent keyEvent = mediaButtonEvent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
          if (keyEvent != null) {
            diag(GwmMediaService.this, "会话媒体键: key=" + keyEvent.getKeyCode()
                + " action=" + keyEvent.getAction());
            if (handleMediaButtonKey(GwmMediaService.this, keyEvent)) return true;
          }
        } catch (Throwable ignored) {
        }
      }
      return super.onMediaButtonEvent(mediaButtonEvent);
    }

    @Override
    public void onCustomAction(String action, Bundle extras) {
      // 聚合器可能通过 sendCustomAction 下发 CONTROLLER_COMMAND_MEDIA_* / action.play
      if (action == null) return;
      Log.d(TAG, "onCustomAction: " + action);
      diag(GwmMediaService.this, "会话自定义: " + action);
      if (action.startsWith("CONTROLLER_COMMAND")) {
        handleCommand(action, extras);
      } else if (action.startsWith("action.play")) {
        emitCommand("play", -1);
      } else if (action.startsWith("action.open.media.page")) {
        openApp();
      }
    }
  };

  /**
   * 处理系统媒体按键（方向盘 / 车机媒体面板 / 蓝牙耳机）。
   * 播放、暂停、播放暂停、停止全部直接由原生控制，不依赖 JS 是否被冻结；
   * 上一曲/下一曲需要 JS 重新加载歌曲链接，仍然下发 JS。
   */
  public static boolean handleMediaButtonKey(Context context, KeyEvent event) {
    if (event == null) return false;
    // 只处理按下（不处理长按重复与抬起），避免同一次按键触发两次
    if (event.getAction() != KeyEvent.ACTION_DOWN || event.getRepeatCount() > 0) return false;
    final String action;
    switch (event.getKeyCode()) {
      case KeyEvent.KEYCODE_MEDIA_PLAY:
        action = "play";
        break;
      case KeyEvent.KEYCODE_MEDIA_PAUSE:
        action = "pause";
        break;
      case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
      case KeyEvent.KEYCODE_HEADSETHOOK:
        action = "toggle";
        break;
      case KeyEvent.KEYCODE_MEDIA_STOP:
        action = "pause";
        break;
      case KeyEvent.KEYCODE_MEDIA_NEXT:
        action = "next";
        break;
      case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
        action = "prev";
        break;
      default:
        return false;
    }
    final int code = event.getKeyCode();
    final long now = SystemClock.elapsedRealtime();
    synchronized (LOCK) {
      if (code == sLastKeyCode && now - sLastKeyAt < KEY_DEBOUNCE_MS) return true;
      sLastKeyCode = code;
      sLastKeyAt = now;
    }
    Log.d(TAG, "media button key " + code + " -> " + action);
    diag(context != null ? context : sInstance, "按键处理: " + action + " (key=" + code + ")");
    GwmMediaService service = sInstance;
    if (service != null) {
      service.onMediaButtonAction(action);
    } else {
      synchronized (LOCK) {
        sPendingKeyAction = action;
      }
      if (context != null) requestStartIfNeeded(context);
    }
    return true;
  }

  private void onMediaButtonAction(String action) {
    if ("next".equals(action) || "prev".equals(action)) {
      // 切歌必须由 JS 加载新链接、维护播放队列
      GwmMediaModule.dispatchCommand(action, -1);
      return;
    }
    String nativeAction;
    if ("toggle".equals(action)) {
      boolean playing;
      synchronized (LOCK) {
        playing = mLastPlaybackState == PlaybackStateCompat.STATE_PLAYING;
      }
      nativeAction = playing ? "pause" : "play";
    } else {
      nativeAction = "play".equals(action) ? "play" : "pause";
    }
    // 通知 JS 同步播放器状态（绝对动作，play/pause 重复执行无副作用）
    GwmMediaModule.dispatchCommand(nativeAction, -1);
    // 原生立即控制播放器并刷新车机显示状态
    runNativeControl(nativeAction, 0L);
  }

  public static void start(Context context) {
    if (sStarted) return;
    try {
      Intent intent = new Intent();
      intent.setClassName(context.getPackageName(), SERVICE_CLASS);
      context.startService(intent);
      sStarted = true;
    } catch (Throwable e) {
      Log.w(TAG, "start service failed", e);
    }
  }

  public static void requestStartIfNeeded(Context context) {
    if (sInstance == null) start(context);
  }

  @Override
  public void onCreate() {
    super.onCreate();
    sInstance = this;
    try {
      mSession = new MediaSessionCompat(this, SESSION_TAG);
      mSession.setCallback(mCallback, mMainHandler);
      mSession.setFlags(MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS
          | MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS);
      mSession.setPlaybackState(new PlaybackStateCompat.Builder()
          .setActions(PLAYBACK_ACTIONS)
          .setState(PlaybackStateCompat.STATE_NONE, 0L, 0f).build());
      setSessionToken(mSession.getSessionToken());
      // 启动时不要激活会话：此时还没有任何歌曲信息，激活后车机会立刻显示“未知音频”。
      // 等真正开始播放、推上完整歌曲信息后再由 publishActive(true) 激活。
      mSession.setActive(false);
      Log.d(TAG, "session created");
      // 会话收不到媒体按键时，系统会转投这个显式 PendingIntent（对应清单里的 MediaButtonReceiver）
      try {
        Intent mbIntent = new Intent(Intent.ACTION_MEDIA_BUTTON);
        mbIntent.setClass(this, MediaButtonReceiver.class);
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, mbIntent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        mSession.setMediaButtonReceiver(pi);
      } catch (Throwable e) {
        Log.w(TAG, "setMediaButtonReceiver failed", e);
      }
    } catch (Throwable e) {
      Log.e(TAG, "create session failed", e);
    }
    registerMediaButtonReceiver();
    // 服务创建前收到的按键动作补执行
    String pendingAction;
    synchronized (LOCK) {
      pendingAction = sPendingKeyAction;
      sPendingKeyAction = null;
    }
    if (pendingAction != null) onMediaButtonAction(pendingAction);
  }

  /** 动态注册媒体按键接收器（与清单里的静态接收器互为兜底，去重逻辑保证不会执行两次） */
  private void registerMediaButtonReceiver() {
    if (mMediaButtonRegistered) return;
    try {
      mMediaButtonReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
          if (intent == null || !Intent.ACTION_MEDIA_BUTTON.equals(intent.getAction())) return;
          KeyEvent keyEvent = null;
          try {
            keyEvent = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
          } catch (Throwable ignored) {
          }
          if (keyEvent != null) {
            diag(GwmMediaService.this, "动态广播媒体键: key=" + keyEvent.getKeyCode()
                + " action=" + keyEvent.getAction());
            handleMediaButtonKey(GwmMediaService.this, keyEvent);
          }
        }
      };
      IntentFilter filter = new IntentFilter(Intent.ACTION_MEDIA_BUTTON);
      if (Build.VERSION.SDK_INT >= 33) {
        registerReceiver(mMediaButtonReceiver, filter, Context.RECEIVER_EXPORTED);
      } else {
        registerReceiver(mMediaButtonReceiver, filter);
      }
      mMediaButtonRegistered = true;
    } catch (Throwable e) {
      Log.w(TAG, "register media button receiver failed", e);
    }
  }

  @Override
  public void onDestroy() {
    mMainHandler.removeCallbacks(mTickerStarter);
    mMainHandler.removeCallbacks(mTicker);
    if (mPendingKeyDownRunnable != null) {
      mMainHandler.removeCallbacks(mPendingKeyDownRunnable);
      mPendingKeyDownRunnable = null;
      mPendingKeyDownAction = null;
    }
    if (mMediaButtonRegistered) {
      try {
        unregisterReceiver(mMediaButtonReceiver);
      } catch (Throwable ignored) {
      }
      mMediaButtonRegistered = false;
      mMediaButtonReceiver = null;
    }
    synchronized (LOCK) {
      mTickerRunning = false;
      mPlaying = false;
      mMusicBinder = null;
    }
    if (mMusicBound) {
      try {
        unbindService(mMusicConnection);
      } catch (Throwable ignored) {
      }
      mMusicBound = false;
    }
    if (mSession != null) {
      try {
        mSession.setActive(false);
        mSession.release();
      } catch (Throwable ignored) {
      }
      mSession = null;
    }
    if (sInstance == this) sInstance = null;
    sStarted = false;
    super.onDestroy();
  }

  @Nullable
  @Override
  public BrowserRoot onGetRoot(@NonNull String clientPackageName, int clientUid, @Nullable Bundle rootHints) {
    Log.d(TAG, "onGetRoot: " + clientPackageName + " uid=" + clientUid);
    return new BrowserRoot(ROOT_ID, null);
  }

  @Override
  public void onLoadChildren(@NonNull String parentId, @NonNull Result<List<MediaBrowserCompat.MediaItem>> result) {
    result.sendResult(Collections.<MediaBrowserCompat.MediaItem>emptyList());
  }

  @Override
  public void onCustomAction(String action, Bundle extras, Result<Bundle> result) {
    Log.d(TAG, "onCustomAction: " + action);
    boolean handled = false;
    if (action != null) {
      if (action.startsWith("action.open.media.page")) {
        openApp();
        handled = true;
      } else if (action.startsWith("CONTROLLER_COMMAND")) {
        handled = handleCommand(action, extras);
      } else if (action.startsWith("action.play")) {
        emitCommand("play", -1);
        handled = true;
      }
    }
    if (result != null) {
      try {
        result.sendResult(handled ? successBundle() : null);
      } catch (Throwable ignored) {
      }
    }
  }

  private boolean handleCommand(String command, Bundle extras) {
    if (command == null) return false;
    switch (command) {
      case CMD_PLAY:
      case CMD_PLAY_AUTO:
      case CMD_REPLAY:
        emitCommand("play", -1);
        return true;
      case CMD_PAUSE:
        emitCommand("pause", -1);
        return true;
      case CMD_PLAY_PAUSE:
        emitCommand("toggle", -1);
        return true;
      case CMD_NEXT:
        emitCommand("next", -1);
        return true;
      case CMD_PREV:
        emitCommand("prev", -1);
        return true;
      case CMD_STOP:
        emitCommand("stop", -1);
        return true;
      case CMD_SEEK: {
        long pos = 0;
        if (extras != null) {
          pos = extras.getLong(BUNDLE_SEEK_TO, extras.getLong("SEEK_TO", 0L));
        }
        emitCommand("seek", pos);
        return true;
      }
      case CMD_KEY_EVENT:
        return handleKeyEventCommand(extras);
      default:
        return false;
    }
  }

  /**
   * 处理车机方向盘按键命令 CONTROLLER_COMMAND_MEDIA_KEY_EVENT。
   * 车机把方控按键作为这条自定义命令发到我们的 MediaSession，extras 里是：
   * BUNDLE_KEY_CODE（85 播放暂停 / 87 下一曲 / 88 上一曲 / 89 快退 / 90 快进）、
   * BUNDLE_KEY_ACTION（1 为有效按下，0 为按下沿）、BUNDLE_REPEAT_COUNT（长按重复计数）。
   * 参考网易云车机版 MediaKeyEventConverter 的映射；为兼容 action 语义差异，
   * 收到 action=0 时延迟 350ms 兜底执行，若期间收到同键 action=1 则取消延迟那次，保证一次按键只触发一次。
   */
  private boolean handleKeyEventCommand(Bundle extras) {
    if (extras == null) return false;
    final int code = extras.getInt(KEY_CODE_FIELD, -1);
    final int action = extras.getInt(KEY_ACTION_FIELD, -1);
    final int repeat = extras.getInt(KEY_REPEAT_FIELD, 0);
    final String keyAction;
    switch (code) {
      case 85:
        keyAction = "toggle";
        break;
      case 87:
        keyAction = "next";
        break;
      case 88:
        keyAction = "prev";
        break;
      case 89:
        keyAction = "rewind";
        break;
      case 90:
        keyAction = "forward";
        break;
      default:
        Log.d(TAG, "key event ignored: code=" + code + " action=" + action);
        return false;
    }
    Log.d(TAG, "key event command: code=" + code + " action=" + action + " repeat=" + repeat
        + " -> " + keyAction);
    if (action == 1) {
      // 有效按下：取消可能已排队的按下沿兜底，立即执行一次
      if (mPendingKeyDownRunnable != null) {
        mMainHandler.removeCallbacks(mPendingKeyDownRunnable);
        mPendingKeyDownRunnable = null;
        mPendingKeyDownAction = null;
      }
      if (repeat > 0) return true;
      executeKeyAction(keyAction);
      return true;
    }
    if (action == 0) {
      if (repeat > 0) return true;
      // 按下沿：先挂起，等 350ms 看是否会来 action=1 的抬起/有效事件
      if (mPendingKeyDownRunnable != null) {
        mMainHandler.removeCallbacks(mPendingKeyDownRunnable);
        mPendingKeyDownRunnable = null;
      }
      final String pendingAction = keyAction;
      mPendingKeyDownAction = pendingAction;
      mPendingKeyDownRunnable = new Runnable() {
        @Override
        public void run() {
          synchronized (LOCK) {
            if (!pendingAction.equals(mPendingKeyDownAction)) return;
            mPendingKeyDownRunnable = null;
            mPendingKeyDownAction = null;
          }
          executeKeyAction(pendingAction);
        }
      };
      mMainHandler.postDelayed(mPendingKeyDownRunnable, KEY_EVENT_DOWN_FALLBACK_MS);
      return true;
    }
    // 其它 action 值：直接当一次有效按下处理
    executeKeyAction(keyAction);
    return true;
  }

  /** 执行一次方控动作：播放/暂停/快进退走原生，上一曲/下一曲走 JS */
  private void executeKeyAction(String action) {
    if (action == null) return;
    if ("next".equals(action) || "prev".equals(action)) {
      GwmMediaModule.dispatchCommand(action, -1);
      return;
    }
    if ("rewind".equals(action) || "forward".equals(action)) {
      long cur = currentPosMs();
      long target = "forward".equals(action) ? cur + 10000L : Math.max(0L, cur - 10000L);
      // 进度拖动：通知 JS 同步进度，原生立即 seek
      GwmMediaModule.dispatchCommand("seek", target);
      runNativeControl("seek", target);
      return;
    }
    String nativeAction;
    if ("toggle".equals(action)) {
      boolean playing;
      synchronized (LOCK) {
        playing = mLastPlaybackState == PlaybackStateCompat.STATE_PLAYING;
      }
      nativeAction = playing ? "pause" : "play";
    } else {
      nativeAction = "play".equals(action) ? "play" : "pause";
    }
    // 通知 JS 同步播放器状态（绝对动作，play/pause 重复执行无副作用）
    GwmMediaModule.dispatchCommand(nativeAction, -1);
    // 原生立即控制播放器并刷新车机显示状态，不依赖 JS 是否被冻结
    runNativeControl(nativeAction, 0L);
  }

  private Bundle successBundle() {
    Bundle bundle = new Bundle();
    bundle.putInt(BUNDLE_STATUS, 0);
    return bundle;
  }

  private Bundle errorBundle() {
    Bundle bundle = new Bundle();
    bundle.putInt(BUNDLE_STATUS, -1);
    return bundle;
  }

  private void emitCommand(final String command, final long position) {
    GwmMediaModule.dispatchCommand(command, position);
    // 后台时 JS 线程可能被车机冻结，命令没响应就由原生直接控制播放器兜底
    scheduleCommandFallback(command, position);
  }

  private void scheduleCommandFallback(final String command, final long position) {
    final int desiredState;
    if ("play".equals(command)) {
      desiredState = PlaybackStateCompat.STATE_PLAYING;
    } else if ("pause".equals(command) || "stop".equals(command)) {
      desiredState = PlaybackStateCompat.STATE_PAUSED;
    } else if ("toggle".equals(command)) {
      synchronized (LOCK) {
        desiredState = mLastPlaybackState == PlaybackStateCompat.STATE_PLAYING
            ? PlaybackStateCompat.STATE_PAUSED : PlaybackStateCompat.STATE_PLAYING;
      }
    } else if ("seek".equals(command)) {
      desiredState = -2;
    } else {
      // 上一曲/下一曲需要 JS 加载链接与维护播放队列，不在这里兜底
      return;
    }
    mMainHandler.postDelayed(new Runnable() {
      @Override
      public void run() {
        if (desiredState == -2) {
          long cur;
          synchronized (LOCK) {
            cur = mAnchorPosMs;
          }
          if (Math.abs(cur - position) <= 1500L) return;
          runNativeControl("seek", position);
          return;
        }
        boolean satisfied;
        synchronized (LOCK) {
          satisfied = mLastPlaybackState == desiredState;
        }
        if (satisfied) return;
        Log.d(TAG, "command " + command + " not handled by JS, native fallback");
        runNativeControl(desiredState == PlaybackStateCompat.STATE_PLAYING ? "play" : "pause", 0L);
      }
    }, COMMAND_FALLBACK_DELAY_MS);
  }

  private void runNativeControl(final String action, final long position) {
    IBinder binder;
    synchronized (LOCK) {
      binder = mMusicBinder;
      if (binder == null) {
        mPendingNativeAction = action;
        mPendingNativePosition = position;
        if (!mMusicBound) {
          try {
            Intent intent = new Intent("com.guichaguri.trackplayer.connect");
            intent.setClassName(getPackageName(), "com.guichaguri.trackplayer.service.MusicService");
            mMusicBound = bindService(intent, mMusicConnection, Context.BIND_AUTO_CREATE);
          } catch (Throwable e) {
            Log.w(TAG, "bind MusicService failed", e);
          }
        }
        return;
      }
    }
    executeNativeControl(binder, action, position);
  }

  private void runPendingNativeControl() {
    String action;
    long pos;
    IBinder binder;
    synchronized (LOCK) {
      if (mPendingNativeAction == null) return;
      action = mPendingNativeAction;
      pos = mPendingNativePosition;
      binder = mMusicBinder;
      mPendingNativeAction = null;
    }
    if (binder != null) executeNativeControl(binder, action, pos);
  }

  private void executeNativeControl(IBinder binder, String action, long position) {
    diag(this, "原生控制: " + action);
    // 用反射访问 TrackPlayer 的 ExoPlayback，避免把 media3 依赖带进本模块的编译类路径
    Object playback;
    try {
      playback = binder.getClass().getMethod("getPlayback").invoke(binder);
    } catch (Throwable e) {
      playback = null;
    }
    if (playback == null) {
      Log.w(TAG, "native control unavailable: playback is null");
      diag(this, "原生控制失败: playback 为空");
      return;
    }
    try {
      if ("play".equals(action)) {
        playback.getClass().getMethod("play").invoke(playback);
        publishPlaybackStateInternal(PlaybackStateCompat.STATE_PLAYING, currentPosMs());
        Log.d(TAG, "native fallback play");
      } else if ("pause".equals(action)) {
        playback.getClass().getMethod("pause").invoke(playback);
        publishPlaybackStateInternal(PlaybackStateCompat.STATE_PAUSED, currentPosMs());
        Log.d(TAG, "native fallback pause");
      } else if ("seek".equals(action)) {
        playback.getClass().getMethod("seekTo", long.class).invoke(playback, Math.max(0L, position));
        publishPositionInternal(position);
        Log.d(TAG, "native fallback seek " + position);
      }
    } catch (Throwable e) {
      Log.w(TAG, "native control failed: " + action, e);
      diag(this, "原生控制异常: " + action + " " + e.getClass().getSimpleName());
    }
  }

  private long currentPosMs() {
    synchronized (LOCK) {
      return currentPosLocked();
    }
  }

  private void openApp() {
    try {
      Intent intent = new Intent(this, MainActivity.class);
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      startActivity(intent);
    } catch (Throwable e) {
      Log.w(TAG, "openApp failed", e);
    }
  }

  // ---------------- 发布到车机媒体中心 ----------------

  private Bundle baseBundle() {
    Bundle bundle = new Bundle();
    bundle.putLong(BUNDLE_TIMESTAMP, System.currentTimeMillis());
    bundle.putInt(BUNDLE_DISPLAY_ID, 0);
    bundle.putInt(BUNDLE_ZONE_ID, 0);
    return bundle;
  }

  private void sendEvent(String event, Bundle bundle) {
    final MediaSessionCompat session = mSession;
    if (session == null) return;
    try {
      session.sendSessionEvent(event, bundle);
    } catch (Throwable e) {
      Log.w(TAG, "sendSessionEvent failed: " + event, e);
    }
  }

  public static void publishMetadata(String json, String title, String artist, String album,
      long durationMs, String artUrl) {
    final GwmMediaService service = sInstance;
    if (service == null) return;
    service.onPublishMetadata(json, title, artist, album, durationMs, artUrl);
  }

  /**
   * JS 只负责把“整首歌的歌词列表 + 歌曲信息”下发一次；
   * 之后当前歌词行的推进完全由原生线程按播放进度计算，即使 JS 被车机后台冻结，
   * 车机胶囊 / 仪表盘 / 媒体卡片上的歌词也会继续滚动。
   */
  private void onPublishMetadata(String json, String title, String artist, String album,
      long durationMs, String artUrl) {
    synchronized (LOCK) {
      mFallbackTitle = title != null ? title : "";
      mFallbackArtist = artist != null ? artist : "";
      mJsAlbum = album != null ? album : "";
      mJsDuration = Math.max(0L, durationMs);
      mJsArtUrl = artUrl != null ? artUrl : "";
      mGwmRoot = null;
      mLrcLines.clear();
      mHasNativeLyric = false;
      mSubtitle = "";
      mCurLineText = "";
      mLastSentTitle = null;
      mLastSentArtist = null;
      mLastSentJson = null;

      if (!TextUtils.isEmpty(json)) {
        try {
          JSONObject root = new JSONObject(json);
          mGwmRoot = root;
          JSONObject extras = null;
          Object extrasRaw = root.opt("extras");
          if (extrasRaw instanceof JSONObject) {
            extras = (JSONObject) extrasRaw;
          } else if (extrasRaw instanceof String && !TextUtils.isEmpty((String) extrasRaw)) {
            extras = new JSONObject((String) extrasRaw);
          }
          JSONObject lrcInfo = extras != null ? extras.optJSONObject("lrcInfo") : null;
          if (lrcInfo != null) {
            JSONObject music = lrcInfo.optJSONObject("music");
            String songName = music != null ? music.optString("name", "") : "";
            String singer = music != null ? music.optString("artist", "") : "";
            if (TextUtils.isEmpty(songName)) songName = mFallbackTitle;
            // 副标题：歌名 - 歌手；歌名里已包含歌手名时不重复追加
            String sub = songName;
            if (!TextUtils.isEmpty(singer) && !songName.contains(singer)) {
              sub = songName + " - " + singer;
            }
            if (!TextUtils.isEmpty(sub)) mSubtitle = sub;
            JSONArray items = lrcInfo.optJSONArray("items");
            if (items != null) {
              for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                if (item == null) continue;
                long t = item.optLong("time", -1L);
                if (t < 0) continue;
                mLrcLines.add(new LrcLine(t, item.optString("text", "")));
              }
            }
          }
        } catch (Throwable e) {
          Log.w(TAG, "parse metadata failed", e);
        }
      }
      mHasNativeLyric = !mLrcLines.isEmpty();
      if (mHasNativeLyric) {
        mCurLineText = findLineLocked(currentPosLocked());
      }
    }
    publishCurrentMetadata(true);
    updateTicker();
  }

  /** 按当前歌词行刷新 GWM 事件与标准 MediaSession 元数据。 */
  private void publishCurrentMetadata(boolean force) {
    String jsonOut = null;
    String titleOut = mFallbackTitle;
    String artistOut = mFallbackArtist;
    synchronized (LOCK) {
      if (mGwmRoot == null) {
        jsonOut = null;
        titleOut = mFallbackTitle;
        artistOut = mFallbackArtist;
      } else {
        String line = mHasNativeLyric ? mCurLineText : "";
        if (!TextUtils.isEmpty(line)) {
          titleOut = line;
          artistOut = !TextUtils.isEmpty(mSubtitle) ? mSubtitle : mFallbackArtist;
        } else {
          titleOut = mFallbackTitle;
          artistOut = mFallbackArtist;
        }
        if (!force
            && TextUtils.equals(titleOut, mLastSentTitle)
            && TextUtils.equals(artistOut, mLastSentArtist)
            && mLastSentJson != null) {
          return;
        }
        try {
          mGwmRoot.put("title", titleOut);
          mGwmRoot.put("artist", artistOut);
          jsonOut = mGwmRoot.toString();
        } catch (Throwable e) {
          Log.w(TAG, "build metadata json failed", e);
        }
        mLastSentTitle = titleOut;
        mLastSentArtist = artistOut;
        mLastSentJson = jsonOut;
      }
    }
    if (jsonOut != null) {
      Bundle bundle = baseBundle();
      bundle.putString(EXTRA_METADATA, jsonOut);
      sendEvent(EVENT_METADATA, bundle);
    }
    applyStandardMetadata(titleOut, artistOut, mJsAlbum, mJsDuration, mJsArtUrl);
  }

  private long currentPosLocked() {
    long pos = mAnchorPosMs;
    if (mPlaying && mAnchorAtMs > 0L) {
      long delta = SystemClock.elapsedRealtime() - mAnchorAtMs;
      if (delta > 0L) pos += delta;
    }
    return Math.max(0L, pos);
  }

  private String findLineLocked(long positionMs) {
    String text = "";
    long limit = positionMs + LYRIC_ADVANCE_MS;
    for (int i = 0; i < mLrcLines.size(); i++) {
      LrcLine line = mLrcLines.get(i);
      if (line.time > limit) break;
      if (line.text != null) {
        String t = line.text.trim();
        if (t.length() > 0) text = t;
      }
    }
    return text;
  }

  private void updateTicker() {
    mMainHandler.removeCallbacks(mTickerStarter);
    mMainHandler.post(mTickerStarter);
  }

  /** 仅上报位置与标准播放进度，不改变锚点（供原生定时器调用）。 */
  private void emitPositionOnly(long positionMs) {
    MediaSessionCompat session = mSession;
    if (session != null) {
      try {
        int speed = mLastPlaybackState == PlaybackStateCompat.STATE_PLAYING ? 1 : 0;
        session.setPlaybackState(new PlaybackStateCompat.Builder()
            .setActions(PLAYBACK_ACTIONS)
            .setState(mLastPlaybackState, Math.max(0L, positionMs), speed,
                SystemClock.elapsedRealtime())
            .build());
      } catch (Throwable ignored) {
      }
    }
    if (sInstance != null) {
      Bundle bundle = sInstance.baseBundle();
      bundle.putLong(EXTRA_POSITION, Math.max(0L, positionMs));
      sInstance.sendEvent(EVENT_POSITION, bundle);
    }
  }

  private void applyStandardMetadata(String title, String artist, String album,
      long durationMs, String artUrl) {
    mTitle = title != null ? title : "";
    mArtist = artist != null ? artist : "";
    mAlbum = album != null ? album : "";
    mDurationMs = Math.max(0L, durationMs);
    String nextArtUrl = artUrl != null ? artUrl : "";
    if (!nextArtUrl.equals(mArtUrl)) {
      mArtUrl = nextArtUrl;
      if (mArtBitmap != null && !mArtUrl.equals(mArtBitmapUrl)) {
        mArtBitmap = null;
        mArtBitmapUrl = null;
      }
      mLoadingArtUrl = null;
    }
    MediaSessionCompat session = mSession;
    if (session != null) {
      try {
        session.setMetadata(buildStandardMetadata());
      } catch (Throwable e) {
        Log.w(TAG, "setMetadata failed", e);
      }
    }
    if (!TextUtils.isEmpty(mArtUrl) && !mArtUrl.equals(mArtBitmapUrl)) {
      loadArtwork(mArtUrl);
    }
  }

  private MediaMetadataCompat buildStandardMetadata() {
    MediaMetadataCompat.Builder builder = new MediaMetadataCompat.Builder();
    builder.putString(MediaMetadataCompat.METADATA_KEY_TITLE, mTitle);
    builder.putString(MediaMetadataCompat.METADATA_KEY_ARTIST, mArtist);
    builder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM, mAlbum);
    builder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, mTitle);
    builder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, mArtist);
    builder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_DESCRIPTION, mAlbum);
    if (mDurationMs > 0) {
      builder.putLong(MediaMetadataCompat.METADATA_KEY_DURATION, mDurationMs);
    }
    if (!TextUtils.isEmpty(mArtUrl)) {
      builder.putString(MediaMetadataCompat.METADATA_KEY_ART_URI, mArtUrl);
      builder.putString(MediaMetadataCompat.METADATA_KEY_ALBUM_ART_URI, mArtUrl);
      builder.putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON_URI, mArtUrl);
    }
    if (mArtBitmap != null) {
      builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ART, mArtBitmap);
      builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, mArtBitmap);
      builder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, mArtBitmap);
    }
    return builder.build();
  }

  private void loadArtwork(final String url) {
    if (TextUtils.isEmpty(url) || url.equals(mLoadingArtUrl)) return;
    mLoadingArtUrl = url;
    try {
      Glide.with(getApplicationContext())
          .asBitmap()
          .load(url)
          .override(512, 512)
          .centerCrop()
          .into(new CustomTarget<Bitmap>() {
            @Override
            public void onResourceReady(@NonNull Bitmap resource, @Nullable Transition<? super Bitmap> transition) {
              mLoadingArtUrl = null;
              if (!url.equals(mArtUrl)) return;
              mArtBitmap = resource;
              mArtBitmapUrl = url;
              MediaSessionCompat session = mSession;
              if (session != null) {
                try {
                  session.setMetadata(buildStandardMetadata());
                } catch (Throwable ignored) {
                }
              }
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
              mLoadingArtUrl = null;
            }

            @Override
            public void onLoadCleared(@Nullable Drawable placeholder) {
            }
          });
    } catch (Throwable e) {
      mLoadingArtUrl = null;
      Log.w(TAG, "loadArtwork failed", e);
    }
  }

  public static void publishPlaybackState(int state, long positionMs) {
    final GwmMediaService service = sInstance;
    if (service == null) return;
    service.publishPlaybackStateInternal(state, positionMs);
  }

  private void publishPlaybackStateInternal(int state, long positionMs) {
    boolean needMeta = false;
    synchronized (LOCK) {
      mLastPlaybackState = state;
      mPlaying = state == PlaybackStateCompat.STATE_PLAYING;
      mAnchorPosMs = Math.max(0L, positionMs);
      mAnchorAtMs = SystemClock.elapsedRealtime();
      if (mHasNativeLyric) {
        String line = findLineLocked(mAnchorPosMs);
        if (!TextUtils.equals(line, mCurLineText)) {
          mCurLineText = line;
          needMeta = true;
        }
      }
    }
    MediaSessionCompat session = mSession;
    if (session != null) {
      try {
        int speed = state == PlaybackStateCompat.STATE_PLAYING ? 1 : 0;
        session.setPlaybackState(new PlaybackStateCompat.Builder()
            .setActions(PLAYBACK_ACTIONS)
            .setState(state, Math.max(0L, positionMs), speed, SystemClock.elapsedRealtime())
            .build());
      } catch (Throwable ignored) {
      }
    }
    // 车机协议里的 state 取值与 PlaybackStateCompat 一致：2 暂停 / 3 播放 / 6 缓冲 / 7 错误 / 1 停止
    String json = "{\"state\":" + state + "}";
    Bundle bundle = baseBundle();
    bundle.putString(EXTRA_PLAYBACK_STATE, json);
    bundle.putLong(EXTRA_POSITION, Math.max(0L, positionMs));
    sendEvent(EVENT_PLAYBACK_STATE, bundle);
    Bundle posBundle = baseBundle();
    posBundle.putLong(EXTRA_POSITION, Math.max(0L, positionMs));
    sendEvent(EVENT_POSITION, posBundle);
    if (needMeta) publishCurrentMetadata(false);
    updateTicker();
  }

  public static void publishPosition(long positionMs) {
    final GwmMediaService service = sInstance;
    if (service == null) return;
    service.publishPositionInternal(positionMs);
  }

  private void publishPositionInternal(long positionMs) {
    boolean needMeta = false;
    long pos = Math.max(0L, positionMs);
    synchronized (LOCK) {
      mAnchorPosMs = pos;
      mAnchorAtMs = SystemClock.elapsedRealtime();
      if (mHasNativeLyric) {
        String line = findLineLocked(pos);
        if (!TextUtils.equals(line, mCurLineText)) {
          mCurLineText = line;
          needMeta = true;
        }
      }
    }
    MediaSessionCompat session = mSession;
    if (session != null && mLastPlaybackState != PlaybackStateCompat.STATE_NONE) {
      try {
        int speed = mLastPlaybackState == PlaybackStateCompat.STATE_PLAYING ? 1 : 0;
        session.setPlaybackState(new PlaybackStateCompat.Builder()
            .setActions(PLAYBACK_ACTIONS)
            .setState(mLastPlaybackState, pos, speed, SystemClock.elapsedRealtime())
            .build());
      } catch (Throwable ignored) {
      }
    }
    Bundle bundle = baseBundle();
    bundle.putLong(EXTRA_POSITION, pos);
    sendEvent(EVENT_POSITION, bundle);
    if (needMeta) publishCurrentMetadata(false);
  }

  public static void publishActive(boolean active) {
    final GwmMediaService service = sInstance;
    if (service == null) return;
    MediaSessionCompat session = service.mSession;
    if (session != null) {
      try {
        session.setActive(active);
      } catch (Throwable ignored) {
      }
    }
    Bundle bundle = service.baseBundle();
    bundle.putBoolean(EXTRA_ACTIVE, active);
    bundle.putBoolean(EXTRA_FOCUS_ABANDON, false);
    service.sendEvent(EVENT_ACTIVE, bundle);
  }
}
