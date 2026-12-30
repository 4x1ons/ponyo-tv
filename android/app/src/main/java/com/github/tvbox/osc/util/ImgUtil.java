package com.github.tvbox.osc.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.LazyHeaders;
import com.bumptech.glide.load.resource.bitmap.CenterCrop;
import com.bumptech.glide.load.resource.bitmap.FitCenter;
import com.bumptech.glide.load.resource.bitmap.RoundedCorners;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.target.Target;
import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.base.App;
import com.google.gson.Gson;
import com.google.gson.JsonObject;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import me.jessyan.autosize.utils.AutoSizeUtils;

public class ImgUtil {
    private static final android.util.LruCache<String, Drawable> drawableCache = new android.util.LruCache<>(64);
    private static final android.util.LruCache<String, String> HD_POSTER_CACHE = new android.util.LruCache<>(512);
    private static final java.util.Map<String, java.util.List<HdPosterWaiter>> HD_POSTER_WAITERS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ExecutorService HD_POSTER_POOL =
            new java.util.concurrent.ThreadPoolExecutor(
                    0, 2, 30L, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.LinkedBlockingQueue<>(64),
                    r -> {
                        Thread t = new Thread(r, "ponyo-hd-poster");
                        t.setDaemon(true);
                        return t;
                    },
                    (r, executor) -> {
                        if (!executor.isShutdown()) {
                            Runnable dropped = executor.getQueue().poll();
                            if (dropped instanceof HdPosterTask) {
                                synchronized (HD_POSTER_WAITERS) {
                                    HD_POSTER_WAITERS.remove(((HdPosterTask) dropped).cacheKey);
                                }
                            }
                            if (!executor.getQueue().offer(r) && r instanceof HdPosterTask) {
                                synchronized (HD_POSTER_WAITERS) {
                                    HD_POSTER_WAITERS.remove(((HdPosterTask) r).cacheKey);
                                }
                            }
                        } else if (r instanceof HdPosterTask) {
                            synchronized (HD_POSTER_WAITERS) {
                                HD_POSTER_WAITERS.remove(((HdPosterTask) r).cacheKey);
                            }
                        }
                    }
            );
    private static final String HD_POSTER_API = "https://api.ponyo.fun/poster?title=";

    private static final class HdPosterWaiter {
        final java.lang.ref.WeakReference<ImageView> viewRef;
        final java.lang.ref.WeakReference<android.view.View> auraRef;
        final String originalUrl;
        final String reqKey;
        final boolean isHero;
        final int roundingRadius;
        final int newWidth;
        final int newHeight;
        final ImageView.ScaleType scaleType;
        final Drawable placeholder;
        final Drawable fallback;

        HdPosterWaiter(ImageView view, String originalUrl, String reqKey, boolean isHero,
                       int roundingRadius, int newWidth, int newHeight,
                       ImageView.ScaleType scaleType, Drawable placeholder, Drawable fallback,
                       @Nullable android.view.View auraTarget) {
            this.viewRef = new java.lang.ref.WeakReference<>(view);
            this.auraRef = auraTarget != null ? new java.lang.ref.WeakReference<>(auraTarget) : null;
            this.originalUrl = originalUrl;
            this.reqKey = reqKey;
            this.isHero = isHero;
            this.roundingRadius = roundingRadius;
            this.newWidth = newWidth;
            this.newHeight = newHeight;
            this.scaleType = scaleType;
            this.placeholder = placeholder;
            this.fallback = fallback;
        }
    }

    private static final class HdPosterTask implements Runnable {
        final String cacheKey;
        final String queryTitle;

        HdPosterTask(String cacheKey, String queryTitle) {
            this.cacheKey = cacheKey;
            this.queryTitle = queryTitle;
        }

        @Override
        public void run() {
            String hdUrl = "";
            try {
                String apiUrl = HD_POSTER_API + java.net.URLEncoder.encode(queryTitle, "UTF-8");
                okhttp3.Request req = new okhttp3.Request.Builder().url(apiUrl).build();
                try (okhttp3.Response resp = com.github.catvod.net.OkHttp.client(3000L).newCall(req).execute()) {
                    if (resp.isSuccessful() && resp.body() != null) {
                        JSONObject obj = new JSONObject(resp.body().string());
                        String candidate = obj.optString("poster", "").trim();
                        if (candidate.startsWith("https://") && candidate.toLowerCase(java.util.Locale.US).contains("doubanio.com")) {
                            hdUrl = candidate;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
            HD_POSTER_CACHE.put(cacheKey, hdUrl);
            java.util.List<HdPosterWaiter> waiters;
            synchronized (HD_POSTER_WAITERS) {
                waiters = HD_POSTER_WAITERS.remove(cacheKey);
            }
            if (waiters == null || waiters.isEmpty()) return;
            final String resolved = hdUrl;
            for (HdPosterWaiter waiter : waiters) {
                ImageView v = waiter.viewRef.get();
                if (v == null) continue;
                v.post(() -> {
                    if (!v.isAttachedToWindow()) return;
                    if (!waiter.reqKey.equals(v.getTag(com.github.tvbox.osc.R.id.tag_hd_poster_req))) return;
                    android.view.View aura = waiter.auraRef != null ? waiter.auraRef.get() : null;
                    if (!resolved.isEmpty()) {
                        loadPosterBitmapDirect(resolved, waiter.originalUrl, v, waiter.isHero,
                                waiter.roundingRadius, waiter.newWidth, waiter.newHeight,
                                waiter.scaleType, waiter.placeholder, waiter.fallback);
                        if (aura != null) {
                            AmbientBackdropHelper.loadBackdropAndAura(v.getContext(), resolved, null, aura);
                        }
                    } else if (aura != null) {
                        AmbientBackdropHelper.loadBackdropAndAura(v.getContext(), waiter.originalUrl, null, aura);
                    }
                });
            }
        }
    }

    public static String normalizePosterTitle(@Nullable String title) {
        if (title == null) return "";
        String s = title.trim();
        if (s.isEmpty()) return "";
        s = s.replaceAll("\\[[^\\]]*\\]|【[^】]*】|\\([^)]*\\)|（[^）]*）", " ");
        s = s.replaceAll("(?i)(?<![A-Za-z0-9])(4k|8k|1080p|720p|2160p|hd|fhd|uhd|bd|tc|ts|cam|web-?dl|hdtv|remux|bluray)(?![A-Za-z0-9])", " ");
        s = s.replaceAll("(蓝光|超清|高清|标清|国语版|粤语版|国语|粤语|中字|双语|完整版|未删减|抢先版|预告片)", " ");
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() >= 2 ? s : title.trim();
    }

    public static boolean shouldLookupHdPoster(@Nullable String url, @Nullable String title) {
        String cleanTitle = normalizePosterTitle(title);
        if (cleanTitle.length() < 2) return false;
        if (url == null || url.trim().isEmpty()) return true;
        String cleanUrl = url.trim();
        String lower = cleanUrl.toLowerCase(java.util.Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false;
        return !lower.contains("doubanio.com") && !lower.contains("api.ponyo.fun");
    }

    private static void loadPosterBitmapDirect(String url, String fallbackUrl, ImageView view, boolean isHero,
                                               int roundingRadius, int newWidth, int newHeight,
                                               ImageView.ScaleType scaleType, Drawable placeholder, Drawable fallback) {
        view.setTag(com.github.tvbox.osc.R.id.tag_img_url, url);
        if (isHero) {
            RequestOptions options = new RequestOptions()
                    .format(DecodeFormat.PREFER_ARGB_8888)
                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                    .transform(new TopBiasCenterCrop());
            if (MotionHelper.isReduceMotion()) {
                options = options.dontAnimate();
            }
            if (newWidth > 0 && newHeight > 0) {
                options = options
                        .downsample(com.bumptech.glide.load.resource.bitmap.DownsampleStrategy.AT_LEAST)
                        .override(newWidth, newHeight);
            }
            com.bumptech.glide.RequestBuilder<Bitmap> builder = safeGlide(view)
                    .asBitmap()
                    .load(getUrl(url))
                    .listener(new RequestListener<Bitmap>() {
                        @Override
                        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Bitmap> target, boolean isFirstResource) {
                            if (!TextUtils.isEmpty(fallbackUrl)) {
                                view.post(() -> {
                                    if (!url.equals(view.getTag(com.github.tvbox.osc.R.id.tag_img_url))) return;
                                    safeGlide(view)
                                            .asBitmap()
                                            .load(getUrl(fallbackUrl))
                                            .apply(new RequestOptions()
                                                    .format(DecodeFormat.PREFER_ARGB_8888)
                                                    .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                                    .transform(new TopBiasCenterCrop())
                                                    .override(newWidth, newHeight))
                                            .into(view);
                                });
                                return true;
                            }
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(Bitmap resource, Object model, Target<Bitmap> target, DataSource dataSource, boolean isFirstResource) {
                            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            return false;
                        }
                    })
                    .apply(options);
            if (!MotionHelper.isReduceMotion()) {
                builder = builder.transition(com.bumptech.glide.load.resource.bitmap.BitmapTransitionOptions.withCrossFade(140));
            }
            builder.into(view);
            return;
        }
        RequestOptions options = buildBitmapOptions(scaleType, roundingRadius, newWidth, newHeight);
        com.bumptech.glide.RequestBuilder<Bitmap> builder = safeGlide(view)
                .asBitmap()
                .load(getUrl(url))
                .placeholder(placeholder)
                .error(fallback)
                .listener(getListener(view, scaleType, fallback, url, fallbackUrl, roundingRadius, newWidth, newHeight, false))
                .apply(options);
        if (!MotionHelper.isReduceMotion()) {
            builder = builder.transition(com.bumptech.glide.load.resource.bitmap.BitmapTransitionOptions.withCrossFade(120));
        }
        builder.into(view);
    }

    private static void maybeUpgradePosterFromServer(ImageView view, String originalUrl, @Nullable String title,
                                                     boolean isHero, int roundingRadius, int newWidth, int newHeight,
                                                     ImageView.ScaleType scaleType, Drawable placeholder, Drawable fallback,
                                                     @Nullable android.view.View auraTarget) {
        if (!shouldLookupHdPoster(originalUrl, title)) {
            view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, null);
            return;
        }
        final String cleanTitle = normalizePosterTitle(title);
        final String cacheKey = cleanTitle.toLowerCase(java.util.Locale.US);
        final String reqKey = (originalUrl == null ? "" : originalUrl) + "|" + cacheKey;
        view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, reqKey);
        HdPosterWaiter waiter = new HdPosterWaiter(view, originalUrl, reqKey, isHero,
                roundingRadius, newWidth, newHeight, scaleType, placeholder, fallback, auraTarget);
        boolean startFetch = false;
        synchronized (HD_POSTER_WAITERS) {
            java.util.List<HdPosterWaiter> list = HD_POSTER_WAITERS.get(cacheKey);
            if (list == null) {
                list = new java.util.ArrayList<>();
                HD_POSTER_WAITERS.put(cacheKey, list);
                startFetch = true;
            }
            list.add(waiter);
        }
        if (startFetch) {
            try {
                HD_POSTER_POOL.execute(new HdPosterTask(cacheKey, cleanTitle));
            } catch (Throwable ignored) {
                HD_POSTER_WAITERS.remove(cacheKey);
            }
        }
    }

    // ===== 域名级自动请求头规则 =====
    // key   : 域名后缀（小写，匹配 host 本身或其任意子域，如 "doubanio.com" 可命中 img2/img9.doubanio.com）
    // value : 需要自动注入的请求头集合
    // 背景：豆瓣 CDN 按 Referer 白名单反爬（实测无 Referer 返回 418，
    //       带任意 *.douban.com 的 Referer 返回 200），而 CMS 源返回的豆瓣海报 URL
    //       不带 @Referer= 内嵌指令，因此按域名自动补齐 Referer
    private static final Map<String, Map<String, String>> HOST_HEADER_RULES = new HashMap<>();

    static {
        // 豆瓣图片 CDN：自动注入豆瓣自家 Referer 即可通过反爬校验（实测 200）
        Map<String, String> doubanHeaders = new HashMap<>();
        doubanHeaders.put("Referer", "https://movie.douban.com/");
        HOST_HEADER_RULES.put("doubanio.com", doubanHeaders);
    }
    public static int defaultWidth = 244;
    public static int defaultHeight = 320;

    public static class Style {
        public float ratio;
        public String type;

        public Style(float ratio, String type) {
            this.ratio = ratio;
            this.type = type;
        }
    }

    public static boolean isBase64Image(String picUrl) {
        return picUrl != null && picUrl.startsWith("data:image");
    }

    public static Style initStyle() {
        String bStyle = ApiConfig.get().getHomeSourceBean().getStyle();
        if (!bStyle.isEmpty()) {
            try {
                JSONObject jsonObject = new JSONObject(bStyle);
                return new Style((float) jsonObject.getDouble("ratio"), jsonObject.getString("type"));
            } catch (JSONException ignored) {
            }
        }
        return null;
    }

    public static int spanCountByStyle(Style style, int defaultCount) {
        int spanCount = defaultCount;
        if ("rect".equals(style.type)) {
            if (style.ratio >= 1.7) {
                spanCount = 3;
            } else if (style.ratio >= 1.3) {
                spanCount = 4;
            }
        } else if ("list".equals(style.type)) {
            spanCount = 1;
        }
        return spanCount;
    }

    public static int getStyleDefaultWidth(Style style) {
        int styleDefaultWidth = 280;
        if (style.ratio < 1) styleDefaultWidth = 214;
        if (style.ratio > 1.7) styleDefaultWidth = 380;
        return styleDefaultWidth;
    }

    public static Bitmap decodeBase64ToBitmap(String base64Str) {
        String base64Data = base64Str.substring(base64Str.indexOf(",") + 1);
        byte[] decodedBytes = android.util.Base64.decode(base64Data, android.util.Base64.DEFAULT);
        return BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.length);
    }

    public static void load(String url, ImageView view, int roundingRadius) {
        load(url, view, roundingRadius, 0, 0, null);
    }

    public static void load(String url, ImageView view, int roundingRadius, int newWidth, int newHeight) {
        load(url, view, roundingRadius, newWidth, newHeight, null);
    }

    private static com.bumptech.glide.RequestManager safeGlide(ImageView view) {
        if (view != null && view.getContext() != null) {
            android.content.Context ctx = view.getContext();
            if (ctx instanceof android.app.Activity) {
                android.app.Activity act = (android.app.Activity) ctx;
                if (act.isFinishing() || (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR1 && act.isDestroyed())) {
                    return Glide.with(App.getInstance());
                }
            }
            try {
                return Glide.with(view);
            } catch (Throwable ignored) {
            }
        }
        return Glide.with(App.getInstance());
    }

    public static String upgradeHighResImageUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return rawUrl;
        int at = rawUrl.indexOf('@');
        String base = at >= 0 ? rawUrl.substring(0, at) : rawUrl;
        String suffix = at >= 0 ? rawUrl.substring(at) : "";
        if (!base.toLowerCase(java.util.Locale.US).contains("doubanio.com")) {
            return rawUrl;
        }
        String upgraded = base
                .replace("/view/photo/s_ratio_poster/", "/view/photo/l_ratio_poster/")
                .replace("/view/photo/m_ratio_poster/", "/view/photo/l_ratio_poster/")
                .replace("/view/photo/m/", "/view/photo/l_ratio_poster/");
        return upgraded + suffix;
    }

    private static RequestOptions buildBitmapOptions(ImageView.ScaleType scaleType, int roundingRadius, int newWidth, int newHeight) {
        RequestOptions options = new RequestOptions()
                .format(DecodeFormat.PREFER_ARGB_8888)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC);
        if (roundingRadius > 0) {
            options = options.transform(
                    scaleType == ImageView.ScaleType.FIT_CENTER ? new FitCenter() : new CenterCrop(),
                    new RoundedCorners(roundingRadius));
        } else {
            options = options.transform(
                    scaleType == ImageView.ScaleType.FIT_CENTER ? new FitCenter() : new CenterCrop());
        }
        if (MotionHelper.isReduceMotion()) {
            options = options.dontAnimate();
        }
        if (newWidth > 0 && newHeight > 0) {
            options = options
                    .downsample(com.bumptech.glide.load.resource.bitmap.DownsampleStrategy.AT_LEAST)
                    .override(newWidth, newHeight);
        }
        return options;
    }

    static String resolveProxyUrl(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return rawUrl;
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) return rawUrl;
        if (trimmed.contains("proxy://") || trimmed.startsWith("http://127.0.0.1") || trimmed.startsWith("http://localhost")) {
            try {
                String resolved = DefaultConfig.checkReplaceProxy(trimmed);
                if (resolved != null && !resolved.isEmpty()) return resolved;
            } catch (Throwable ignored) {
            }
        }
        return rawUrl;
    }

    public static void load(String url, ImageView view, int roundingRadius, int newWidth, int newHeight, String label, ImageView.ScaleType scaleType) {
        url = resolveProxyUrl(url);
        view.setScaleType(scaleType);
        Drawable placeholder = createImagePlaceholderDrawable(newWidth, newHeight, Math.max(0, roundingRadius));
        Drawable fallback = placeholder;
        String cleanLabel = normalizePosterTitle(label);
        String cacheKey = cleanLabel.toLowerCase(java.util.Locale.US);
        boolean invalidUrl = isInvalidImageUrl(url);
        if (invalidUrl && !shouldLookupHdPoster(url, label)) {
            view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, null);
            safeGlide(view).clear(view);
            view.setImageDrawable(fallback);
            return;
        }
        String effectiveUrl = invalidUrl ? "" : upgradeHighResImageUrl(url);
        String fallbackOriginalUrl = (!invalidUrl && effectiveUrl != null && !effectiveUrl.equals(url)) ? url : null;
        if (shouldLookupHdPoster(effectiveUrl, label)) {
            String cached = HD_POSTER_CACHE.get(cacheKey);
            if (cached != null && !cached.isEmpty()) {
                view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, (url == null ? "" : url) + "|" + cacheKey);
                loadPosterBitmapDirect(cached, invalidUrl ? null : url, view, false, roundingRadius, newWidth, newHeight, scaleType, placeholder, fallback);
                return;
            }
            if (invalidUrl) {
                safeGlide(view).clear(view);
                view.setImageDrawable(fallback);
            } else {
                loadPosterBitmapDirect(effectiveUrl, fallbackOriginalUrl, view, false, roundingRadius, newWidth, newHeight, scaleType, placeholder, fallback);
            }
            if (cached == null) {
                maybeUpgradePosterFromServer(view, invalidUrl ? "" : url, label, false, roundingRadius, newWidth, newHeight, scaleType, placeholder, fallback, null);
            }
            return;
        }
        view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, null);
        loadPosterBitmapDirect(effectiveUrl, fallbackOriginalUrl, view, false, roundingRadius, newWidth, newHeight, scaleType, placeholder, fallback);
    }

    /**
     * 顶部 Hero 区域竖转横黄金裁切（垂直偏移 0.18，优先保留人物面部与上半身）。
     */
    private static final class TopBiasCenterCrop extends com.bumptech.glide.load.resource.bitmap.BitmapTransformation {
        private static final String ID = "com.github.tvbox.osc.util.TopBiasCenterCrop.v1";
        private static final byte[] ID_BYTES = ID.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        private static final float VERTICAL_BIAS = 0.18f;

        @Override
        protected Bitmap transform(
                @androidx.annotation.NonNull com.bumptech.glide.load.engine.bitmap_recycle.BitmapPool pool,
                @androidx.annotation.NonNull Bitmap inBitmap,
                int outWidth,
                int outHeight) {
            if (inBitmap.getWidth() == outWidth && inBitmap.getHeight() == outHeight) {
                return inBitmap;
            }
            float scale;
            float dx = 0f;
            float dy = 0f;
            android.graphics.Matrix m = new android.graphics.Matrix();
            if (inBitmap.getWidth() * outHeight > outWidth * inBitmap.getHeight()) {
                scale = (float) outHeight / (float) inBitmap.getHeight();
                dx = (outWidth - inBitmap.getWidth() * scale) * 0.5f;
            } else {
                scale = (float) outWidth / (float) inBitmap.getWidth();
                dy = (outHeight - inBitmap.getHeight() * scale) * VERTICAL_BIAS;
            }
            m.setScale(scale, scale);
            m.postTranslate(Math.round(dx), Math.round(dy));

            Bitmap.Config config = inBitmap.getConfig() != null ? inBitmap.getConfig() : Bitmap.Config.ARGB_8888;
            Bitmap result = pool.get(outWidth, outHeight, config);
            Canvas canvas = new Canvas(result);
            Paint paint = new Paint(Paint.DITHER_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(inBitmap, m, paint);
            canvas.setBitmap(null);
            return result;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof TopBiasCenterCrop;
        }

        @Override
        public int hashCode() {
            return ID.hashCode();
        }

        @Override
        public void updateDiskCacheKey(@androidx.annotation.NonNull java.security.MessageDigest messageDigest) {
            messageDigest.update(ID_BYTES);
        }
    }

    public static void loadHeroTopCrop(String url, ImageView view, int newWidth, int newHeight) {
        loadHeroTopCrop(url, view, newWidth, newHeight, null, null);
    }

    public static void loadHeroTopCrop(String url, ImageView view, int newWidth, int newHeight,
                                       @Nullable String title, @Nullable android.view.View auraTarget) {
        if (view == null) return;
        url = resolveProxyUrl(url);
        view.setScaleType(ImageView.ScaleType.CENTER_CROP);
        boolean invalidUrl = isInvalidImageUrl(url);
        if (invalidUrl && !shouldLookupHdPoster(url, title)) {
            view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, null);
            safeGlide(view).clear(view);
            view.setImageDrawable(null);
            if (auraTarget != null) {
                AmbientBackdropHelper.loadBackdropAndAura(view.getContext(), "", null, auraTarget);
            }
            return;
        }
        String cleanTitle = normalizePosterTitle(title);
        String cacheKey = cleanTitle.toLowerCase(java.util.Locale.US);
        String effectiveUrl = invalidUrl ? "" : upgradeHighResImageUrl(url);
        String fallbackOriginalUrl = (!invalidUrl && effectiveUrl != null && !effectiveUrl.equals(url)) ? url : null;
        if (shouldLookupHdPoster(effectiveUrl, title)) {
            String cached = HD_POSTER_CACHE.get(cacheKey);
            if (cached != null && !cached.isEmpty()) {
                view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, (url == null ? "" : url) + "|" + cacheKey);
                loadPosterBitmapDirect(cached, invalidUrl ? null : url, view, true, 0, newWidth, newHeight, ImageView.ScaleType.CENTER_CROP, null, null);
                if (auraTarget != null) {
                    AmbientBackdropHelper.loadBackdropAndAura(view.getContext(), cached, null, auraTarget);
                }
                return;
            }
            if (invalidUrl) {
                safeGlide(view).clear(view);
                view.setImageDrawable(null);
            } else {
                loadPosterBitmapDirect(effectiveUrl, fallbackOriginalUrl, view, true, 0, newWidth, newHeight, ImageView.ScaleType.CENTER_CROP, null, null);
            }
            if (cached == null) {
                maybeUpgradePosterFromServer(view, invalidUrl ? "" : url, title, true, 0, newWidth, newHeight, ImageView.ScaleType.CENTER_CROP, null, null, auraTarget);
            } else if (auraTarget != null) {
                AmbientBackdropHelper.loadBackdropAndAura(view.getContext(), invalidUrl ? "" : effectiveUrl, null, auraTarget);
            }
            return;
        }
        view.setTag(com.github.tvbox.osc.R.id.tag_hd_poster_req, null);
        loadPosterBitmapDirect(effectiveUrl, fallbackOriginalUrl, view, true, 0, newWidth, newHeight, ImageView.ScaleType.CENTER_CROP, null, null);
        if (auraTarget != null) {
            AmbientBackdropHelper.loadBackdropAndAura(view.getContext(), effectiveUrl, null, auraTarget);
        }
    }

    public static void load(String url, ImageView view, int roundingRadius, int newWidth, int newHeight, String label) {
        load(url, view, roundingRadius, newWidth, newHeight, label, ImageView.ScaleType.CENTER_CROP);
    }

    public static void loadUrl(String url, ImageView view) {
        load(url, view, 10);
    }

    public static void loadVideoScreenshot(String uri, ImageView imageView, long frameTimeMicros) {
        RequestOptions requestOptions = RequestOptions.frameOf(frameTimeMicros * 1000)
                .transform(new CenterCrop(), new RoundedCorners(10));
        Glide.with(App.getInstance())
                .load(uri)
                .skipMemoryCache(true)
                .apply(requestOptions)
                .into(imageView);
    }

    public static int getRandomColor() {
        Random random = new Random();
        return Color.argb(255, random.nextInt(256), random.nextInt(256), random.nextInt(256));
    }

    public static Drawable createTextDrawable(String text) {
        return createTextDrawable(text, 0, 0, AutoSizeUtils.mm2px(App.getInstance(), 10));
    }

    private static Drawable createTextDrawable(String text, int width, int height, float cornerRadius) {
        if (TextUtils.isEmpty(text)) text = "TVBox";
        if (width <= 0) width = 180;
        if (height <= 0) height = 240;
        if (cornerRadius <= 0) cornerRadius = 1;
        String key = text + "_" + width + "x" + height + "_" + (int) cornerRadius;
        text = text.substring(0, 1);
        Drawable cached = drawableCache.get(key);
        if (cached != null) return cached;
        int randomColor = getRandomColor();
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(randomColor);
        paint.setStyle(Paint.Style.FILL);
        RectF rectF = new RectF(0, 0, width, height);
        canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, paint);
        paint.setColor(Color.WHITE);
        paint.setTextSize(60);
        paint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fontMetrics = paint.getFontMetrics();
        float x = width / 2f;
        float y = (height - fontMetrics.bottom - fontMetrics.top) / 2f;
        canvas.drawText(text, x, y, paint);
        Drawable drawable = new BitmapDrawable(App.getInstance().getResources(), bitmap);
        drawableCache.put(key, drawable);
        return drawable;
    }

    public static Drawable createImagePlaceholderDrawable(int width, int height, float cornerRadius) {
        if (width <= 0) width = 180;
        if (height <= 0) height = 240;
        if (cornerRadius <= 0) cornerRadius = 1;
        // 限制占位图 Bitmap 尺寸上限（避免 720x1080 ARGB_8888 单张占 3.1MB 内存）
        float downscale = Math.min(1f, Math.min(160f / width, 240f / height));
        int bmpW = Math.max(24, Math.round(width * downscale));
        int bmpH = Math.max(24, Math.round(height * downscale));
        String key = "placeholder_" + bmpW + "x" + bmpH + "_" + (int) cornerRadius;
        Drawable cachedPlaceholder = drawableCache.get(key);
        if (cachedPlaceholder != null) return cachedPlaceholder;

        Bitmap bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        Drawable icon = App.getInstance().getResources().getDrawable(
                com.github.tvbox.osc.R.drawable.icon_img_placeholder);
        if (icon != null) {
            icon = icon.mutate();
            icon.setAlpha(60); // subtle dim cinema placeholder instead of harsh gray block
            int iconWidth = icon.getIntrinsicWidth();
            int iconHeight = icon.getIntrinsicHeight();
            if (iconWidth <= 0) iconWidth = Math.min(bmpW, bmpH) / 6;
            if (iconHeight <= 0) iconHeight = Math.min(bmpW, bmpH) / 6;
            int maxIconSize = Math.max(1, Math.min(bmpW, bmpH) / 6);
            float scale = Math.min(1f, Math.min((float) maxIconSize / iconWidth,
                    (float) maxIconSize / iconHeight));
            iconWidth = Math.max(1, Math.round(iconWidth * scale));
            iconHeight = Math.max(1, Math.round(iconHeight * scale));
            int left = (bmpW - iconWidth) / 2;
            int top = (bmpH - iconHeight) / 2;
            icon.setBounds(left, top, left + iconWidth, top + iconHeight);
            icon.draw(canvas);
        }

        Drawable drawable = new BitmapDrawable(App.getInstance().getResources(), bitmap);
        drawableCache.put(key, drawable);
        return drawable;
    }

    public static void clearCache() {
        drawableCache.evictAll();
    }

    public static void clearMemoryCache() {
        clearCache();
        try {
            Glide.get(App.getInstance()).clearMemory();
            LOG.i("echo-img-clear-memory-cache");
        } catch (Throwable th) {
            LOG.i("echo-img-clear-memory-cache-error:" + th.getMessage());
        }
    }

    private static final String DEFAULT_IMAGE_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static Object getUrl(String url) {
        return getUrl(url, null);
    }

    public static String normalizeInlineHeaderValue(String raw) {
        if (raw == null || raw.isEmpty()) return raw;
        if (!raw.contains("%")) return raw.trim();
        try {
            return URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8").trim();
        } catch (Exception ignored) {
            return raw.trim();
        }
    }

    public static String normalizeDoubanReferer(String imageUrl, String referer) {
        if (imageUrl != null
                && hostMatches(imageUrl, "doubanio.com")
                && referer != null
                && referer.toLowerCase(java.util.Locale.US).contains("api.douban.com")) {
            return "https://movie.douban.com/";
        }
        return referer;
    }

    private static Object getUrl(String url, String fallbackReferer) {
        if (url.startsWith("data:")) return url;
        String header = null;
        String referer = null;
        String ua = null;
        String cookie = null;
        if (url.contains("@Headers=")) {
            header = url.split("@Headers=")[1].split("@")[0];
            try {
                header = URLDecoder.decode(header, "UTF-8");
            } catch (UnsupportedEncodingException ignored) {
            }
        }
        if (url.contains("@Cookie=")) cookie = normalizeInlineHeaderValue(url.split("@Cookie=")[1].split("@")[0]);
        if (url.contains("@User-Agent=")) ua = normalizeInlineHeaderValue(url.split("@User-Agent=")[1].split("@")[0]);
        if (url.contains("@Referer=")) referer = normalizeInlineHeaderValue(url.split("@Referer=")[1].split("@")[0]);
        url = url.split("@")[0];
        referer = normalizeDoubanReferer(url, referer);
        if (TextUtils.isEmpty(url)) return null;

        LazyHeaders.Builder builder = new LazyHeaders.Builder();
        Map<String, String> headers = new HashMap<>();
        if (!TextUtils.isEmpty(header)) {
            try {
                JsonObject jsonInfo = new Gson().fromJson(header, JsonObject.class);
                for (String key : jsonInfo.keySet()) {
                    putHeader(headers, key, jsonInfo.get(key).getAsString());
                }
            } catch (Throwable ignored) {
            }
        }
        putHeader(headers, "Cookie", cookie);
        if (!TextUtils.isEmpty(ua)) {
            putHeader(headers, "User-Agent", ua);
        } else {
            putHeader(headers, "User-Agent", DEFAULT_IMAGE_UA);
        }
        if (!TextUtils.isEmpty(referer)) {
            putHeader(headers, "Referer", referer);
        } else if (!TextUtils.isEmpty(fallbackReferer)) {
            putHeader(headers, "Referer", fallbackReferer);
        }
        // ===== 域名级自动请求头注入 =====
        // URL 内嵌指令（@Referer= 等）优先级更高：只有当 CMS 没有显式指定该头时，
        // 才按域名规则自动注入，避免覆盖源站特意配置的请求头
        for (Map.Entry<String, Map<String, String>> rule : HOST_HEADER_RULES.entrySet()) {
            if (hostMatches(url, rule.getKey())) {
                for (Map.Entry<String, String> h : rule.getValue().entrySet()) {
                    if (!headers.containsKey(h.getKey())) {
                        putHeader(headers, h.getKey(), h.getValue());
                    }
                }
                break;   // 命中一条规则即止，规则表按域名互斥设计
            }
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) builder.setHeader(entry.getKey(), entry.getValue());
        return new GlideUrl(url, builder.build());
    }

    public static boolean isInvalidImageUrl(String url) {
        if (url == null) return true;
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return true;
        String lower = trimmed.toLowerCase(java.util.Locale.US);
        if (!lower.startsWith("http://")
                && !lower.startsWith("https://")
                && !lower.startsWith("data:image")
                && !lower.startsWith("file://")
                && !lower.startsWith("content://")
                && !lower.startsWith("proxy://")) {
            return true;
        }
        return hasEmptyProxyParam(trimmed, "img");
    }

    private static boolean hasEmptyProxyParam(String url, String key) {
        if (!url.startsWith("proxy://") && !url.contains("/proxy?")) return false;
        int queryIndex = url.indexOf('?');
        String query = queryIndex >= 0 ? url.substring(queryIndex + 1) : url.substring("proxy://".length());
        String[] pairs = query.split("&");
        for (String pair : pairs) {
            int eqIndex = pair.indexOf('=');
            if (eqIndex < 0) continue;
            if (key.equals(pair.substring(0, eqIndex)) && pair.substring(eqIndex + 1).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    // 判断 URL 的 host 是否等于指定域名后缀，或为其子域（忽略大小写）。
    // 例：host=img2.doubanio.com、domainSuffix=doubanio.com 时返回 true。
    // 不使用 java.net.URL 解析，避免畸形 URL 抛异常中断图片加载。
    private static boolean hostMatches(String url, String domainSuffix) {
        try {
            // 去掉协议前缀（http:// 或 https://），其余协议（proxy:// 等）按原样处理
            String noScheme = (url.startsWith("http://") || url.startsWith("https://"))
                    ? url.substring(url.indexOf("://") + 3) : url;
            // 截取第一个 '/' 之前的部分作为 host（可能含端口）
            String host = noScheme.split("/")[0].toLowerCase();
            int colon = host.indexOf(':');          // 去掉端口
            if (colon >= 0) host = host.substring(0, colon);
            // 完全相等，或以 ".域名后缀" 结尾（子域）才算命中
            return host.equals(domainSuffix) || host.endsWith("." + domainSuffix);
        } catch (Throwable t) {
            return false;                           // 任何解析异常都视为不匹配，不影响加载
        }
    }

    private static void putHeader(Map<String, String> headers, String key, String value) {
        if (TextUtils.isEmpty(key) || TextUtils.isEmpty(value)) return;
        headers.put(key, value.trim());
    }

    private static String deriveOriginReferer(String url) {
        if (TextUtils.isEmpty(url)) return null;
        String clean = url.split("@")[0].trim();
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return null;
        int schemeEnd = clean.indexOf("://");
        int slash = clean.indexOf('/', schemeEnd + 3);
        String origin = slash > 0 ? clean.substring(0, slash + 1) : (clean + "/");
        return origin;
    }

    private static RequestListener<Bitmap> getListener(
            final ImageView view,
            final ImageView.ScaleType scaleType,
            final Drawable fallback,
            final String originalUrl,
            final String fallbackOriginalUrl,
            final int roundingRadius,
            final int targetW,
            final int targetH,
            final boolean retriedWithReferer) {
        return new RequestListener<Bitmap>() {
            @Override
            public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Bitmap> target, boolean isFirstResource) {
                String modelHeaders = (model instanceof GlideUrl)
                        ? String.valueOf(((GlideUrl) model).getHeaders()) : "n/a";
                LOG.i("echo-img-fail original=" + originalUrl
                        + " model=" + String.valueOf(model)
                        + " headers=" + modelHeaders
                        + " retried=" + retriedWithReferer
                        + " err=" + (e == null ? "null" : e.toString()));
                // 豆瓣高清 URL（/l_ratio_poster/）偶发 404 时自动回退一次原始 URL
                if (!TextUtils.isEmpty(fallbackOriginalUrl)) {
                    final int retryW = targetW > 0 ? targetW : view.getWidth();
                    final int retryH = targetH > 0 ? targetH : view.getHeight();
                    view.post(() -> {
                        if (!originalUrl.equals(view.getTag(com.github.tvbox.osc.R.id.tag_img_url))) return;
                        view.setTag(com.github.tvbox.osc.R.id.tag_img_url, fallbackOriginalUrl);
                        RequestOptions retryOpts = buildBitmapOptions(scaleType, roundingRadius, retryW, retryH);
                        safeGlide(view)
                                .asBitmap()
                                .load(getUrl(fallbackOriginalUrl))
                                .placeholder(fallback)
                                .error(fallback)
                                .listener(getListener(view, scaleType, fallback, fallbackOriginalUrl, null, roundingRadius, retryW, retryH, retriedWithReferer))
                                .apply(retryOpts)
                                .into(view);
                    });
                    return true;
                }
                // 对未显式指定 @Referer= 的 http(s) 海报，仅自动补同源 Referer 重试一次
                boolean hasExplicitReferer = originalUrl != null && originalUrl.contains("@Referer=");
                boolean modelHadReferer = model instanceof GlideUrl && ((GlideUrl) model).getHeaders().containsKey("Referer");
                String originRef = (!retriedWithReferer && !hasExplicitReferer && !modelHadReferer)
                        ? deriveOriginReferer(originalUrl) : null;
                if (!TextUtils.isEmpty(originRef)) {
                    final int retryW = targetW > 0 ? targetW : view.getWidth();
                    final int retryH = targetH > 0 ? targetH : view.getHeight();
                    view.post(() -> {
                        if (!originalUrl.equals(view.getTag(com.github.tvbox.osc.R.id.tag_img_url))) return;
                        RequestOptions retryOpts = buildBitmapOptions(scaleType, roundingRadius, retryW, retryH);
                        safeGlide(view)
                                .asBitmap()
                                .load(getUrl(originalUrl, originRef))
                                .placeholder(fallback)
                                .error(fallback)
                                .listener(getListener(view, scaleType, fallback, originalUrl, null, roundingRadius, retryW, retryH, true))
                                .apply(retryOpts)
                                .into(view);
                    });
                    return true;
                }
                view.setScaleType(scaleType);
                view.setImageDrawable(fallback);
                return true;
            }

            @Override
            public boolean onResourceReady(Bitmap resource, Object model, Target<Bitmap> target, DataSource dataSource, boolean isFirstResource) {
                view.setScaleType(scaleType);
                return false;
            }
        };
    }
}
