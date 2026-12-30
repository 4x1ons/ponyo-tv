package com.github.tvbox.osc.util.parser;

import android.util.Base64;

import com.github.catvod.crawler.SpiderDebug;
import com.github.tvbox.osc.util.LOG;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class SuperParse {
    public static final ConcurrentHashMap<String, ArrayList<String>> flagWebJx = new ConcurrentHashMap<>();
    private static final Object CONFIG_LOCK = new Object();
    static volatile HashMap<String, ArrayList<String>> configs = null;
    static volatile LinkedHashMap<String, String> jsonJx = null;
    static volatile ArrayList<String> webJx = null;

    public static void resetConfigs() {
        synchronized (CONFIG_LOCK) {
            configs = null;
            jsonJx = null;
            webJx = null;
            flagWebJx.clear();
        }
    }

    public static String escapeJsonForScript(String raw) {
        return (raw == null ? "null" : raw).replace("</", "<\\/");
    }

    public static JSONObject parse(LinkedHashMap<String, HashMap<String, String>> jx, String flag, String url) {
        try {
            HashMap<String, ArrayList<String>> localConfigs;
            synchronized (CONFIG_LOCK) {
                if (configs == null) {
                    configs = new HashMap<>();
                    for (Map.Entry<String, HashMap<String, String>> entry : jx.entrySet()) {
                        String key = entry.getKey();
                        HashMap<String, String> parseBean = entry.getValue();
                        if (parseBean == null) {
                            continue;
                        }
                        String type = parseBean.get("type");
                        if (type == null) {
                            continue;
                        }
                        if ("1".equals(type) || "0".equals(type)) {
                            try {
                                String ext = parseBean.get("ext");
                                if (ext == null) {
                                    continue;
                                }
                                JSONArray flagsArray = new JSONObject(ext).getJSONArray("flag");
                                for (int j = 0; j < flagsArray.length(); j++) {
                                    String flagKey = flagsArray.getString(j);
                                    ArrayList<String> flagJx = configs.get(flagKey);
                                    if (flagJx == null) {
                                        flagJx = new ArrayList<>();
                                        configs.put(flagKey, flagJx);
                                    }
                                    flagJx.add(key);
                                }
                            } catch (Exception e) {
                                SpiderDebug.log(e);
                            }
                        }
                    }
                }
                localConfigs = configs;
            }

            // Build per-call local maps first to avoid races across concurrent parse calls
            LinkedHashMap<String, String> localJsonJx = new LinkedHashMap<>();
            ArrayList<String> localWebJx = new ArrayList<>();
            List<String> targetKeys = localConfigs.get(flag);
            if (targetKeys != null && !targetKeys.isEmpty()) {
                for (String key : targetKeys) {
                    HashMap<String, String> parseBean = jx.get(key);
                    if (parseBean == null) {
                        continue;
                    }
                    String type = parseBean.get("type");
                    if (type == null) {
                        continue;
                    }
                    if ("1".equals(type)) {
                        String urlValue = parseBean.get("url");
                        String ext = parseBean.get("ext");
                        if (urlValue != null && ext != null) {
                            localJsonJx.put(key, mixUrl(urlValue, ext));
                        }
                    } else if ("0".equals(type)) {
                        String urlValue = parseBean.get("url");
                        if (urlValue != null) {
                            localWebJx.add(urlValue);
                        }
                    }
                }
            } else {
                for (Map.Entry<String, HashMap<String, String>> entry : jx.entrySet()) {
                    String key = entry.getKey();
                    HashMap<String, String> parseBean = entry.getValue();
                    if (parseBean == null) {
                        continue;
                    }
                    String type = parseBean.get("type");
                    if (type == null) {
                        continue;
                    }
                    if ("1".equals(type)) {
                        String urlValue = parseBean.get("url");
                        String ext = parseBean.get("ext");
                        if (urlValue != null && ext != null) {
                            localJsonJx.put(key, mixUrl(urlValue, ext));
                        }
                    } else if ("0".equals(type)) {
                        String urlValue = parseBean.get("url");
                        if (urlValue != null) {
                            localWebJx.add(urlValue);
                        }
                    }
                }
            }
            jsonJx = localJsonJx;
            webJx = localWebJx;
            if (!localWebJx.isEmpty()) {
                flagWebJx.put(flag, new ArrayList<>(localWebJx));
            }

            if (!localWebJx.isEmpty()) {
                JSONObject webResult = new JSONObject();
                webResult.put("url", "proxy://go=SuperParse&flag=" + flag + "&url=" + Base64.encodeToString(url.getBytes(), Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP));
                webResult.put("parse", 1);
                webResult.put("ua", Utils.UaWinChrome);
                return webResult;
            }
        } catch (Exception e) {
            LOG.i("echo-result"+e.getMessage());
        }
        return new JSONObject();
    }

    public static JSONObject doJsonJx(LinkedHashMap<String, String>json_jxs,String url){
        LOG.i("echo-jsonJx1"+json_jxs.toString());
        return JsonParallel.parse(json_jxs, url);
    }

    public static JSONObject doJsonJx(String url){
        LinkedHashMap<String, String> snapshot = jsonJx;
        if (snapshot == null || snapshot.isEmpty()) {
            return new JSONObject();
        }
        LOG.i("echo-jsonJx2"+snapshot.toString());
        return JsonParallel.parse(snapshot, url);
    }

    public static void stopJsonJx(){
        JsonParallel.cancelTasks();
    }

    private static String mixUrl(String url, String ext) {
        if (ext.trim().length() > 0) {
            int idx = url.indexOf("?");
            if (idx > 0) {
                return url.substring(0, idx + 1) + "cat_ext=" + Base64.encodeToString(ext.getBytes(), Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP) + "&" + url.substring(idx + 1);
            }
        }
        return url;
    }

    public static Object[] loadHtml(String flag, String url) {
        try {
            url = new String(Base64.decode(url, Base64.DEFAULT | Base64.URL_SAFE | Base64.NO_WRAP), "UTF-8");
            JSONArray jxArray = new JSONArray();
            ArrayList<String> jxUrls = flag == null ? null : flagWebJx.get(flag);
            if (jxUrls != null) {
                for (String u : jxUrls) {
                    if (u != null) {
                        jxArray.put(u);
                    }
                }
            }
            String jxsLiteral = escapeJsonForScript(jxArray.toString());
            String urlLiteral = escapeJsonForScript(JSONObject.quote(url));
            String html = "\n" +
                    "<!doctype html>\n" +
                    "<html>\n" +
                    "<head>\n" +
                    "<title>解析</title>\n" +
                    "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\" />\n" +
                    "<meta http-equiv=\"X-UA-Compatible\" content=\"IE=EmulateIE10\" />\n" +
                    "<meta name=\"renderer\" content=\"webkit|ie-comp|ie-stand\">\n" +
                    "<meta name=\"viewport\" content=\"width=device-width\">\n" +
                    "</head>\n" +
                    "<body>\n" +
                    "<script>\n" +
                    "var apiArray=" + jxsLiteral + ";\n" +
                    "var urlPs=" + urlLiteral + ";\n" +
                    "for(var i=0;i<apiArray.length;i++){\n" +
                    "var fr=document.createElement('iframe');\n" +
                    "fr.className='jxframe';\n" +
                    "fr.setAttribute('sandbox','allow-scripts allow-same-origin allow-forms');\n" +
                    "fr.setAttribute('frameborder','0');\n" +
                    "fr.setAttribute('allowfullscreen','true');\n" +
                    "fr.setAttribute('webkitallowfullscreen','true');\n" +
                    "fr.setAttribute('mozallowfullscreen','true');\n" +
                    "fr.src=apiArray[i]+urlPs;\n" +
                    "document.body.appendChild(fr);\n" +
                    "}\n" +
                    "setTimeout(function(){var frs=document.querySelectorAll('iframe.jxframe');for(var j=0;j<frs.length;j++){frs[j].src='about:blank';}},10000);\n" +
                    "</script>\n" +
                    "</body>\n" +
                    "</html>";
            Object[] result = new Object[3];
            result[0] = 200;
            result[1] = "text/html; charset=\"UTF-8\"";
            ByteArrayInputStream baos = new ByteArrayInputStream(html.getBytes("UTF-8"));
            result[2] = baos;
            return result;
        } catch (Throwable th) {
            th.printStackTrace();
        }
        return null;
    }
}
