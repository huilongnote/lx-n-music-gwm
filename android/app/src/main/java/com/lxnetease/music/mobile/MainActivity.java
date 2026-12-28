package com.lxnetease.music.mobile;

import com.reactnativenavigation.NavigationActivity;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;

import com.lxnetease.music.mobile.carmedia.CarMediaAdapter;

public class MainActivity extends NavigationActivity {
    private static final int REQUEST_NOTIFICATION_PERMISSION = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setIntent(PlayerControlIntent.normalize(getIntent()));
        super.onCreate(savedInstanceState);
        requestNotificationPermissionIfNeeded();
        CarMediaAdapter.ensure(this);
    }

    @Override
    public void onResume() {
        super.onResume();
        // 回到应用时再确认一次车机多媒体播放器能识别本应用的播放会话
        CarMediaAdapter.ensure(this);
    }

    private void requestNotificationPermissionIfNeeded() {
        // Android 13+ 发送通知（含媒体播放通知）需要运行时授予 POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{ Manifest.permission.POST_NOTIFICATIONS }, REQUEST_NOTIFICATION_PERMISSION);
        }
    }

    @Override
    public void onNewIntent(Intent intent) {
        Intent normalized = PlayerControlIntent.normalize(intent);
        setIntent(normalized);
        super.onNewIntent(normalized);
    }
}
