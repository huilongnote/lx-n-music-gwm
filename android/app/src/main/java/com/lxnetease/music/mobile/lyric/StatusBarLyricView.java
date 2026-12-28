package com.lxnetease.music.mobile.lyric;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * 状态栏歌词：在状态栏区域居中显示一行同步歌词。
 * 使用与其他应用悬浮窗相同的 TYPE_APPLICATION_OVERLAY 窗口，不拦截触摸事件。
 */
public class StatusBarLyricView {
  private static final String TAG = "StatusBarLyric";

  private final Context context;
  private final Handler mainHandler = new Handler(Looper.getMainLooper());
  private WindowManager windowManager;
  private WindowManager.LayoutParams layoutParams;
  private TextView textView;
  private boolean attached = false;

  private float textSize = 13f;
  private int textColor = Color.WHITE;
  private int bgColor = 0x88000000;
  private String currentText = "";

  public StatusBarLyricView(Context context) {
    this.context = context;
  }

  public void setOptions(Bundle options) {
    if (options == null) return;
    textSize = (float) options.getDouble("textSize", textSize);
    String color = options.getString("textColor");
    if (color != null) {
      try {
        textColor = LyricView.parseColor(color);
      } catch (Exception ignore) {
      }
    }
    String bg = options.getString("bgColor");
    if (bg != null) {
      try {
        bgColor = LyricView.parseColor(bg);
      } catch (Exception ignore) {
      }
    }
  }

  private int dp(float value) {
    return (int) (context.getResources().getDisplayMetrics().density * value + 0.5f);
  }

  private int getStatusBarHeight() {
    int resId = context.getResources().getIdentifier("status_bar_height", "dimen", "android");
    int height = resId > 0 ? context.getResources().getDimensionPixelSize(resId) : 0;
    if (height <= 0) height = dp(26);
    return height;
  }

  private int getScreenWidth() {
    DisplayMetrics dm = context.getResources().getDisplayMetrics();
    int width = dm.widthPixels;
    if (width <= 0) width = context.getResources().getDisplayMetrics().widthPixels;
    return width;
  }

  private void createTextView() {
    if (textView != null) return;
    TextView view = new TextView(context);
    view.setSingleLine(true);
    view.setEllipsize(TextUtils.TruncateAt.END);
    view.setGravity(Gravity.CENTER);
    view.setIncludeFontPadding(false);
    view.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize);
    view.setTextColor(textColor);
    view.setShadowLayer(2f, 0f, 1f, 0x99000000);
    view.setPadding(dp(10), 0, dp(10), 0);

    GradientDrawable bg = new GradientDrawable();
    bg.setShape(GradientDrawable.RECTANGLE);
    bg.setCornerRadius(dp(11));
    bg.setColor(bgColor);
    view.setBackground(bg);

    view.setVisibility(View.INVISIBLE);
    textView = view;
  }

  private void applySize() {
    if (textView == null) return;
    int screenWidth = getScreenWidth();
    int maxWidth = (int) (screenWidth * 0.72f);
    textView.setMaxWidth(maxWidth);
    if (layoutParams != null) {
      layoutParams.height = getStatusBarHeight();
      layoutParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
    }
  }

  public void show() {
    mainHandler.post(() -> {
      try {
        if (attached) return;
        if (windowManager == null) {
          windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        }
        createTextView();
        applySize();

        layoutParams = new WindowManager.LayoutParams();
        layoutParams.type = Build.VERSION.SDK_INT < Build.VERSION_CODES.O
          ? WindowManager.LayoutParams.TYPE_SYSTEM_ALERT
          : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
          | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
          | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
          | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
          | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        layoutParams.format = PixelFormat.TRANSPARENT;
        layoutParams.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        layoutParams.width = WindowManager.LayoutParams.WRAP_CONTENT;
        layoutParams.height = getStatusBarHeight();
        layoutParams.x = 0;
        layoutParams.y = 0;

        textView.setText(currentText);
        textView.setVisibility(currentText.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        windowManager.addView(textView, layoutParams);
        attached = true;
      } catch (Exception e) {
        Log.e(TAG, "show status bar lyric failed: " + e.getMessage());
        attached = false;
      }
    });
  }

  public void setLyric(final String text) {
    final String value = text == null ? "" : text.trim();
    mainHandler.post(() -> {
      if (value.equals(currentText)) return;
      currentText = value;
      if (textView == null) return;
      if (value.isEmpty()) {
        textView.setVisibility(View.INVISIBLE);
      } else {
        textView.setText(value);
        textView.setVisibility(View.VISIBLE);
      }
      if (attached && windowManager != null && layoutParams != null) {
        try {
          windowManager.updateViewLayout(textView, layoutParams);
        } catch (Exception ignore) {
        }
      }
    });
  }

  public void destroy() {
    mainHandler.post(() -> {
      if (!attached || windowManager == null || textView == null) {
        attached = false;
        return;
      }
      try {
        windowManager.removeViewImmediate(textView);
      } catch (Exception e) {
        Log.e(TAG, "remove status bar lyric failed: " + e.getMessage());
      }
      attached = false;
      textView = null;
      windowManager = null;
      layoutParams = null;
    });
  }
}
