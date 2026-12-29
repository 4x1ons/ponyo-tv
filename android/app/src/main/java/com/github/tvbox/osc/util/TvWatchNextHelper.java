package com.github.tvbox.osc.util;

import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;

import androidx.tvprovider.media.tv.TvContractCompat;
import androidx.tvprovider.media.tv.WatchNextProgram;

import com.github.tvbox.osc.ui.activity.DetailActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android TV 桌面「接下来观看（Watch Next）」集成助手。
 * 在 Android 8.0+ 且支持 TvProvider 的设备上异步发布/更新/移除续播卡片，
 * 非 TV 设备或系统缺失 TvProvider 时安全静默降级，绝不崩溃。
 */
public final class TvWatchNextHelper {
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ponyo-watch-next");
        t.setDaemon(true);
        return t;
    });

    private TvWatchNextHelper() {
    }

    public static int computeWatchNextType(boolean isSeries) {
        return isSeries
                ? TvContractCompat.PreviewProgramColumns.TYPE_TV_EPISODE
                : TvContractCompat.PreviewProgramColumns.TYPE_MOVIE;
    }

    /**
     * 判断当前播放进度是否应发布到 Watch Next（已起播且未播放至 95% 完结阈值）。
     */
    public static boolean shouldPublishWatchNext(long positionMs, long durationMs) {
        if (durationMs <= 0L) return false;
        if (positionMs < 15_000L) return false;
        return positionMs < (long) (durationMs * 0.95d);
    }

    public static String buildDisplayTitle(String name, String episodeName) {
        String base = name == null ? "" : name.trim();
        String ep = episodeName == null ? "" : episodeName.trim();
        if (ep.isEmpty() || base.isEmpty() || ep.equalsIgnoreCase(base)) {
            return base;
        }
        return base + " · " + ep;
    }

    public static void publishOrUpdate(
            Context context,
            String sourceKey,
            String vodId,
            String title,
            String episodeName,
            String posterUrl,
            long positionMs,
            long durationMs,
            boolean isSeries
    ) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        if (TextUtils.isEmpty(sourceKey) || TextUtils.isEmpty(vodId) || TextUtils.isEmpty(title)) return;
        final Context appCtx = context.getApplicationContext();
        final String internalId = sourceKey + ":" + vodId;
        EXECUTOR.execute(() -> {
            try {
                if (!shouldPublishWatchNext(positionMs, durationMs)) {
                    if (durationMs > 0L && positionMs >= (long) (durationMs * 0.95d)) {
                        removeByInternalId(appCtx, internalId);
                    }
                    return;
                }
                Intent intent = new Intent(appCtx, com.github.tvbox.osc.ui.activity.SplashActivity.class);
                intent.putExtra("watch_next_sourceKey", sourceKey);
                intent.putExtra("watch_next_id", vodId);
                intent.putExtra("watch_next_title", title);
                intent.putExtra("watch_next_picture", posterUrl == null ? "" : posterUrl);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

                WatchNextProgram.Builder builder = new WatchNextProgram.Builder()
                        .setType(computeWatchNextType(isSeries))
                        .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                        .setLastEngagementTimeUtcMillis(System.currentTimeMillis())
                        .setTitle(buildDisplayTitle(title, episodeName))
                        .setInternalProviderId(internalId)
                        .setIntent(intent)
                        .setDurationMillis((int) Math.min(Integer.MAX_VALUE, durationMs))
                        .setLastPlaybackPositionMillis((int) Math.min(Integer.MAX_VALUE, positionMs));
                if (!TextUtils.isEmpty(posterUrl)) {
                    builder.setPosterArtUri(Uri.parse(ImgUtil.upgradeHighResImageUrl(posterUrl)));
                }
                WatchNextProgram program = builder.build();
                long existingId = findExistingProgramId(appCtx, internalId);
                if (existingId > 0L) {
                    appCtx.getContentResolver().update(
                            ContentUris.withAppendedId(TvContractCompat.WatchNextPrograms.CONTENT_URI, existingId),
                            program.toContentValues(),
                            null,
                            null
                    );
                } else {
                    appCtx.getContentResolver().insert(
                            TvContractCompat.WatchNextPrograms.CONTENT_URI,
                            program.toContentValues()
                    );
                }
            } catch (Throwable ignored) {
                // Non-Leanback / missing TvProvider devices silently skip.
            }
        });
    }

    private static long findExistingProgramId(Context ctx, String internalId) {
        Cursor cursor = null;
        try {
            cursor = ctx.getContentResolver().query(
                    TvContractCompat.WatchNextPrograms.CONTENT_URI,
                    new String[]{
                            TvContractCompat.WatchNextPrograms._ID,
                            TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID
                    },
                    null,
                    null,
                    null
            );
            if (cursor == null) return -1L;
            while (cursor.moveToNext()) {
                String id = cursor.getString(1);
                if (internalId.equals(id)) {
                    return cursor.getLong(0);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Throwable ignored) {
                }
            }
        }
        return -1L;
    }

    private static void removeByInternalId(Context ctx, String internalId) {
        long existingId = findExistingProgramId(ctx, internalId);
        if (existingId > 0L) {
            ctx.getContentResolver().delete(
                    ContentUris.withAppendedId(TvContractCompat.WatchNextPrograms.CONTENT_URI, existingId),
                    null,
                    null
            );
        }
    }
}
