package com.github.tvbox.osc.util.parser;
import android.util.Base64;
import com.github.catvod.crawler.SpiderDebug;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import okhttp3.Headers;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 并发解析，直到获得第一个结果（复用 OkGo 连接池、会话隔离防并发竞争、严格关闭 Response）
 */
public class JsonParallel {

    private static final Object SESSION_LOCK = new Object();
    private static final AtomicReference<Session> ACTIVE_SESSION = new AtomicReference<>();

    private static final class Session {
        final OkHttpClient client;
        final ExecutorService executor;
        final List<Future<JSONObject>> futures = new ArrayList<>();

        Session(OkHttpClient client, ExecutorService executor) {
            this.client = client;
            this.executor = executor;
        }

        void cancel() {
            try {
                for (Call c : client.dispatcher().queuedCalls()) {
                    if ("ParseTag".equals(c.request().tag())) c.cancel();
                }
                for (Call c : client.dispatcher().runningCalls()) {
                    if ("ParseTag".equals(c.request().tag())) c.cancel();
                }
            } catch (Throwable ignored) {
            }
            synchronized (futures) {
                for (Future<JSONObject> future : futures) {
                    try {
                        future.cancel(true);
                    } catch (Throwable ignored) {
                    }
                }
                futures.clear();
            }
            executor.shutdownNow();
        }
    }

    private static OkHttpClient buildParseClient() {
        OkHttpClient base = com.github.tvbox.osc.util.OkGoHelper.getDefaultClient();
        if (base == null) base = com.github.catvod.net.OkHttp.client();
        return base.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .build();
    }

    public static JSONObject parse(LinkedHashMap<String, String> jx, String url) {
        if (jx == null || jx.isEmpty()) {
            return new JSONObject();
        }
        Session session = new Session(buildParseClient(), Executors.newFixedThreadPool(5));
        Session prev = ACTIVE_SESSION.getAndSet(session);
        if (prev != null) {
            prev.cancel();
        }
        try {
            CompletionService<JSONObject> completionService = new ExecutorCompletionService<>(session.executor);
            int taskCount = 0;
            for (final String jxName : jx.keySet()) {
                final String parseUrl = jx.get(jxName);
                Future<JSONObject> f = completionService.submit(new Callable<JSONObject>() {
                    @Override
                    public JSONObject call() {
                        try {
                            HashMap<String, String> reqHeaders = JsonParallel.getReqHeader(parseUrl);
                            String realUrl = reqHeaders.remove("url");
                            Headers headers = Headers.of(reqHeaders);
                            Request request = new Request.Builder()
                                    .url(realUrl + url)
                                    .headers(headers)
                                    .tag("ParseTag")
                                    .build();
                            try (Response response = session.client.newCall(request).execute()) {
                                String json = response.body() != null ? response.body().string() : "";
                                JSONObject taskResult = Utils.jsonParse(url, json);
                                if (taskResult != null) {
                                    taskResult.put("jxFrom", jxName);
                                }
                                return taskResult;
                            }
                        } catch (Throwable th) {
                            return null;
                        }
                    }
                });
                synchronized (session.futures) {
                    session.futures.add(f);
                }
                taskCount++;
            }

            JSONObject pTaskResult = null;
            for (int i = 0; i < taskCount; ++i) {
                Future<JSONObject> completed = completionService.take();
                try {
                    pTaskResult = completed.get();
                    if (pTaskResult != null) {
                        break;
                    }
                } catch (Throwable th) {
                    SpiderDebug.log(th);
                }
            }
            return pTaskResult != null ? pTaskResult : new JSONObject();
        } catch (Throwable th) {
            SpiderDebug.log(th);
            return new JSONObject();
        } finally {
            ACTIVE_SESSION.compareAndSet(session, null);
            session.cancel();
        }
    }

    public static void cancelTasks() {
        Session session = ACTIVE_SESSION.getAndSet(null);
        if (session != null) {
            session.cancel();
        }
    }
    public static HashMap<String, String> getReqHeader(String url) {
        HashMap<String, String> reqHeaders = new HashMap<>();
        reqHeaders.put("url", url);
        if (url.contains("cat_ext")) {
            try {
                int start = url.indexOf("cat_ext=");
                int end = url.indexOf("&", start);
                String ext = url.substring(start + 8, end);
                ext = new String(Base64.decode(ext, Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP));
                String newUrl = url.substring(0, start) + url.substring(end + 1);
                JSONObject jsonObject = new JSONObject(ext);
                if (jsonObject.has("header")) {
                    JSONObject headerJson = jsonObject.optJSONObject("header");
                    Iterator<String> keys = headerJson.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        reqHeaders.put(key, headerJson.optString(key, ""));
                    }
                }
                reqHeaders.put("url", newUrl);
            } catch (Throwable th) {

            }
        }
        return reqHeaders;
    }
}
