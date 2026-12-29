package com.github.tvbox.osc.util;

import android.content.res.AssetManager;

import com.github.tvbox.osc.base.App;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.util.concurrent.ConcurrentHashMap;

public class EpgUtil {

    private static volatile JsonObject epgDoc = null;
    private static final ConcurrentHashMap<String, JsonObject> epgHashMap = new ConcurrentHashMap<>();

    public static synchronized void init() {
        if (epgDoc != null)
            return;
        try {
            AssetManager assetManager = App.getInstance().getAssets();
            InputStreamReader inputStreamReader = new InputStreamReader(assetManager.open("epg_data.json"), "UTF-8");
            BufferedReader br = new BufferedReader(inputStreamReader);
            String line;
            StringBuilder builder = new StringBuilder();
            while ((line = br.readLine()) != null) {
                builder.append(line);
            }
            br.close();
            inputStreamReader.close();
            if (!builder.toString().isEmpty()) {
                JsonObject doc = new Gson().fromJson(builder.toString(), (Type) JsonObject.class);
                for (JsonElement opt : doc.get("epgs").getAsJsonArray()) {
                    JsonObject obj = (JsonObject) opt;
                    String name = obj.get("name").getAsString().trim();
                    String[] names = name.split(",");
                    for (String string : names) {
                        epgHashMap.put(string, obj);
                    }
                }
                epgDoc = doc;
                return;
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public static String[] getEpgInfo(String channelName) {
        try {
            if(epgHashMap.containsKey(channelName)){
                JsonObject obj = epgHashMap.get(channelName);
                return new String[] {
                        obj.get("logo").getAsString(),
                        obj.get("epgid").getAsString()
                };
            }
        }catch (Exception ex) {
            ex.printStackTrace();
        }
        return null;
    }
}
