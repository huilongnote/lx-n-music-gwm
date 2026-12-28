package com.lxnetease.music.mobile.gwm;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.WritableMap;
import com.facebook.react.modules.core.DeviceEventManagerModule;

import java.lang.ref.WeakReference;

/**
 * 把播放状态 / 歌曲信息 / 歌词推送给长城车机媒体中心，并把车机下发的控制命令回传给 JS。
 */
public class GwmMediaModule extends ReactContextBaseJavaModule {
  private static final String TAG = "GwmMediaModule";
  public static final String EVENT_COMMAND = "LxnGwmMediaCommand";

  private static WeakReference<GwmMediaModule> sInstance = new WeakReference<>(null);
  private final ReactApplicationContext mReactContext;
  private final Handler mMainHandler = new Handler(Looper.getMainLooper());

  GwmMediaModule(ReactApplicationContext reactContext) {
    super(reactContext);
    mReactContext = reactContext;
    sInstance = new WeakReference<>(this);
  }

  @Override
  public String getName() {
    return "GwmMediaModule";
  }

  @ReactMethod
  public void start() {
    GwmMediaService.start(mReactContext);
  }

  @ReactMethod
  public void publishMetadata(String json, String title, String artist, String album, double durationMs, String artUrl) {
    GwmMediaService.requestStartIfNeeded(mReactContext);
    GwmMediaService.publishMetadata(json, title, artist, album, (long) durationMs, artUrl);
  }

  @ReactMethod
  public void publishPlaybackState(int state, double positionMs) {
    GwmMediaService.requestStartIfNeeded(mReactContext);
    GwmMediaService.publishPlaybackState(state, (long) positionMs);
  }

  @ReactMethod
  public void publishPosition(double positionMs) {
    GwmMediaService.publishPosition((long) positionMs);
  }

  @ReactMethod
  public void publishActive(boolean active) {
    GwmMediaService.publishActive(active);
  }

  static void dispatchCommand(final String command, final long position) {
    final GwmMediaModule module = sInstance.get();
    if (module == null || module.mReactContext == null) return;
    module.mMainHandler.post(() -> {
      try {
        if (!module.mReactContext.hasActiveReactInstance()) return;
        WritableMap params = Arguments.createMap();
        params.putString("command", command);
        if (position >= 0) params.putDouble("position", (double) position);
        module.mReactContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter.class)
            .emit(EVENT_COMMAND, params);
      } catch (Throwable e) {
        Log.w(TAG, "dispatchCommand failed: " + command, e);
      }
    });
  }
}
