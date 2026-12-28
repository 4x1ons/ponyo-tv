package com.github.tvbox.osc.util;

import android.os.Build;

/**
 * Android 13 (API 33+) 分区媒体读取权限与旧版存储权限兼容助手。
 * 使用字面量字符串避免纯 JVM 单元测试依赖 Android/XXPermissions 运行时常量。
 */
public final class StoragePermissionHelper {
    public static final String PERM_READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE";
    public static final String PERM_WRITE_EXTERNAL_STORAGE = "android.permission.WRITE_EXTERNAL_STORAGE";
    public static final String PERM_READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO";
    public static final String PERM_READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO";

    private static final int API_TIRAMISU = 33;

    private StoragePermissionHelper() {
    }

    public static String[] getMediaReadPermissions() {
        return getMediaReadPermissions(Build.VERSION.SDK_INT);
    }

    public static String[] getMediaReadPermissions(int sdkInt) {
        if (sdkInt >= API_TIRAMISU) {
            return new String[]{PERM_READ_MEDIA_VIDEO, PERM_READ_MEDIA_AUDIO};
        }
        return new String[]{PERM_READ_EXTERNAL_STORAGE, PERM_WRITE_EXTERNAL_STORAGE};
    }
}
