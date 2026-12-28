package com.lxnetease.music.mobile.carmedia;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * 长城 GWM 车机「多媒体播放器 / 媒体联盟」（com.gwm.app.media.union）适配。
 *
 * union 的 MediaAppsManager 只在它自己的 UnionControlService 创建时扫描一次已安装应用的白名单
 * （<application> meta-data support_minibar=1 的三方 App），之后只通过包安装广播或
 * android.intent.action.PACKAGE_METADATA_CHANGED 广播增量刷新。
 * 只要 union 服务进程一直活着（或者不是随开机启动），新装的 LX-N 就不会被它纳入白名单，
 * 表现为媒体卡片/胶囊/仪表盘一直「未在播放」，点播放还会回落到它记忆里的上一个媒体应用（如 QQ 音乐）。
 *
 * 这里做两件事：
 * 1. 发送 android.intent.action.PACKAGE_METADATA_CHANGED（带 android.intent.extra.PACKAGE_NAME），
 *    触发 union 的 packageMetadataChanged() 重新读取本应用的 support_minibar 元数据并加入白名单；
 * 2. 如果 union 的 UnionControlService 还没被拉起，主动创建它（startService / bindService），
 *    让它完成白名单扫描并立即订阅活跃的 MediaSession。
 */
public final class CarMediaAdapter {
  private static final String TAG = "LxnCarMedia";

  private static final String PKG_UNION = "com.gwm.app.media.union";
  private static final String CLS_UNION_SERVICE = "com.gwm.app.media.union.server.UnionControlService";
  private static final String CLS_WIDGET_SERVICE = "com.gwm.app.media.union.controller.service.MediaWidgetService";
  private static final String ACTION_WIDGET_SERVICE = "service.MediaWidgetService";

  private static final String ACTION_METADATA_CHANGED = "android.intent.action.PACKAGE_METADATA_CHANGED";
  private static final String EXTRA_PACKAGE_NAME = "android.intent.extra.PACKAGE_NAME";

  private static final long THROTTLE_MS = 800L;
  private static long sLastEnsureTime = 0L;
  private static boolean sBound = false;
  private static boolean sUiLaunched = false;

  private static final ServiceConnection sUnionConnection = new ServiceConnection() {
    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
      Log.d(TAG, "union service connected: " + name);
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
      Log.w(TAG, "union service disconnected: " + name);
      sBound = false;
    }
  };

  private CarMediaAdapter() {}

  /** 确保车机多媒体播放器能识别本应用当前播放的 MediaSession，可在主线程安全调用。 */
  public static void ensure(Context context) {
    if (context == null) return;
    final Context app = context.getApplicationContext();
    long now = System.currentTimeMillis();
    synchronized (CarMediaAdapter.class) {
      if (now - sLastEnsureTime < THROTTLE_MS) return;
      sLastEnsureTime = now;
    }
    notifyMetadataChanged(app);
    ensureUnionService(app);
  }

  /** 通知 union 重新读取本应用的 support_minibar 元数据并刷新白名单。 */
  private static void notifyMetadataChanged(Context app) {
    try {
      Intent intent = new Intent(ACTION_METADATA_CHANGED);
      intent.putExtra(EXTRA_PACKAGE_NAME, app.getPackageName());
      // 指定包名，避免被系统当作隐式广播延迟或拦截
      intent.setPackage(PKG_UNION);
      app.sendBroadcast(intent);
      Log.d(TAG, "sent PACKAGE_METADATA_CHANGED for " + app.getPackageName());
    } catch (Throwable e) {
      Log.w(TAG, "send metadata changed broadcast failed", e);
    }
  }

  /** union 服务没在运行时把它拉起来；已运行时 startService 只是空调用，不影响系统原有绑定。 */
  private static void ensureUnionService(Context app) {
    ComponentName component = new ComponentName(PKG_UNION, CLS_UNION_SERVICE);
    boolean started = false;
    try {
      Intent intent = new Intent();
      intent.setComponent(component);
      app.startService(intent);
      started = true;
      Log.d(TAG, "startService union ok");
    } catch (Throwable e) {
      // Android 8+ 后台启动限制等情况会抛 IllegalStateException
      Log.w(TAG, "startService union failed: " + e.getMessage());
    }
    if (started) return;
    synchronized (CarMediaAdapter.class) {
      if (sBound) return;
      try {
        Intent intent = new Intent();
        intent.setComponent(component);
        sBound = app.bindService(intent, sUnionConnection, Context.BIND_AUTO_CREATE);
        Log.d(TAG, "bindService union -> " + sBound);
      } catch (Throwable e) {
        Log.w(TAG, "bindService union failed: " + e.getMessage());
      }
    }
  }

  /**
   * 静默模式：不弹出 PlayerCardActivity 界面，只在后台把 union 进程/聚合服务拉起来，
   * 等服务 onCreate 注册好广播接收器后再补发 PACKAGE_METADATA_CHANGED 刷新白名单。
   * - startService(UnionControlService)：创建 union 进程并执行白名单扫描、会话监听
   * - startService(MediaWidgetService)：唤醒卡片/胶囊侧的小组件服务（若固件需要）
   * - 延迟再发一次元数据广播：覆盖服务异步启动的时序
   * 每个应用进程只做一次，避免反复拉起。
   */
  public static void wakeSilently(Context context) {
    if (context == null) return;
    final Context app = context.getApplicationContext();
    synchronized (CarMediaAdapter.class) {
      if (sUiLaunched) return;
      sUiLaunched = true;
    }
    boolean controlStarted = startUnionComponent(app, CLS_UNION_SERVICE, null);
    boolean widgetStarted = startUnionComponent(app, CLS_WIDGET_SERVICE, ACTION_WIDGET_SERVICE);
    Log.d(TAG, "silent wake union: control=" + controlStarted + " widget=" + widgetStarted);
    if (!controlStarted) {
      // startService 被系统拒绝时退回到 bindService（BIND_AUTO_CREATE 同样会触发 onCreate）
      bindUnionService(app);
    }
    new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
      @Override
      public void run() {
        notifyMetadataChanged(app);
      }
    }, 600L);
  }

  private static boolean startUnionComponent(Context app, String className, String action) {
    try {
      Intent intent = new Intent();
      intent.setComponent(new ComponentName(PKG_UNION, className));
      if (action != null) intent.setAction(action);
      app.startService(intent);
      return true;
    } catch (Throwable e) {
      Log.w(TAG, "startService " + className + " failed: " + e.getMessage());
      return false;
    }
  }

  /** 只绑定不启动，作为 startService 被拒时的兜底。 */
  private static void bindUnionService(Context app) {
    synchronized (CarMediaAdapter.class) {
      if (sBound) return;
      try {
        Intent intent = new Intent();
        intent.setComponent(new ComponentName(PKG_UNION, CLS_UNION_SERVICE));
        sBound = app.bindService(intent, sUnionConnection, Context.BIND_AUTO_CREATE);
        Log.d(TAG, "bindService union -> " + sBound);
      } catch (Throwable e) {
        Log.w(TAG, "bindService union failed: " + e.getMessage());
      }
    }
  }
}
