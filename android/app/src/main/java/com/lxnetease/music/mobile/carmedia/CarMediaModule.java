package com.lxnetease.music.mobile.carmedia;

import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;

public class CarMediaModule extends ReactContextBaseJavaModule {
  private final ReactApplicationContext reactContext;

  CarMediaModule(ReactApplicationContext reactContext) {
    super(reactContext);
    this.reactContext = reactContext;
  }

  @Override
  public String getName() {
    return "CarMediaModule";
  }

  /**
   * 播放开始/应用启动时调用：刷新车机多媒体播放器（com.gwm.app.media.union）的第三方白名单，
   * 并在它未运行时启动其媒体聚合服务，让仪表盘/胶囊/媒体卡片能识别到本应用的播放会话。
   */
  @ReactMethod
  public void ensureMediaCenter() {
    try {
      CarMediaAdapter.ensure(reactContext);
    } catch (Throwable ignored) {
    }
  }

  /**
   * 静默模式：不弹出多媒体播放器界面，后台拉起车机媒体聚合服务并刷新白名单（每进程一次）。
   */
  @ReactMethod
  public void launchMediaCenter() {
    try {
      CarMediaAdapter.wakeSilently(reactContext);
    } catch (Throwable ignored) {
    }
  }
}
