package com.lxnetease.music.mobile.gwm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

/**
 * 接收系统媒体按键广播（android.intent.action.MEDIA_BUTTON）。
 *
 * 车机方向盘按键在部分固件上是按系统广播下发的（酷狗车机版也是靠同样优先级的
 * 静态接收器接住按键），这里统一转给 GwmMediaService 处理。
 */
public class MediaButtonReceiver extends BroadcastReceiver {
  @Override
  public void onReceive(Context context, Intent intent) {
    if (context == null || intent == null) return;
    String action = intent.getAction();
    if (!Intent.ACTION_MEDIA_BUTTON.equals(action)) return;
    KeyEvent keyEvent = null;
    try {
      keyEvent = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
    } catch (Throwable ignored) {
    }
    if (keyEvent == null) return;
    GwmMediaService.diag(context, "静态广播媒体键: key=" + keyEvent.getKeyCode()
        + " action=" + keyEvent.getAction());
    GwmMediaService.handleMediaButtonKey(context.getApplicationContext(), keyEvent);
  }
}
