package com.mexo.music;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/* v6 - FAST stream resolver (YouTube Music app wala tareeka).
 *
 * YouTube Music / YouTube apps gaana bajane ke liye pehle andar hi
 * andar ek hi request me player data lete hain (innertube player API,
 * ANDROID client banke). Ek hi POST me seedha audio link mil jata hai -
 * isliye tap karte hi gaana bajta hai. NewPipeExtractor wala purana
 * tareeka kai requests + JS decipher leta tha (2-6 second).
 *
 * Ye fast tareeka har video par kaam kare, iski guarantee nahi hai -
 * jahan ye fail ho, wahan MainActivity purane YtStreamResolver par
 * apne aap gir jata hai (fallback), taaki gaana bajna band na ho. */
final class InnertubeResolver {

    private static final String API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8";
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build();

    /* videoId ke liye seedha audio URL, ya null agar fast tareeka na chale.
       Background thread par hi chalana. */
    static String resolve(String videoId) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "ANDROID");
        client.put("clientVersion", "19.44.38");
        client.put("androidSdkVersion", 34);
        client.put("hl", "en");
        client.put("gl", "IN");
        JSONObject context = new JSONObject();
        context.put("client", client);
        JSONObject body = new JSONObject();
        body.put("context", context);
        body.put("videoId", videoId);
        body.put("racyCheckOk", true);
        body.put("contentCheckOk", true);

        Request req = new Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?key=" + API_KEY)
                .header("User-Agent", "com.google.android.youtube/19.44.38 (Linux; U; Android 14) gzip")
                .header("Content-Type", "application/json")
                .post(RequestBody.create(body.toString(), MediaType.parse("application/json")))
                .build();

        try (Response r = CLIENT.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) return null;
            JSONObject root = new JSONObject(r.body().string());
            JSONObject status = root.optJSONObject("playabilityStatus");
            if (status == null || !"OK".equals(status.optString("status"))) return null;
            JSONObject sd = root.optJSONObject("streamingData");
            if (sd == null) return null;

            /* Pehle adaptiveFormats me best audio/mp4 (itag 140 type) -
               Android MediaPlayer use sabse aaram se bajata hai. */
            String bestM4a = null;
            long bestM4aRate = -1;
            String bestAny = null;
            long bestAnyRate = -1;
            JSONArray adaptive = sd.optJSONArray("adaptiveFormats");
            if (adaptive != null) {
                for (int i = 0; i < adaptive.length(); i++) {
                    JSONObject f = adaptive.getJSONObject(i);
                    String url = f.optString("url", "");
                    if (url.isEmpty()) continue; /* cipher wala link skip */
                    String mime = f.optString("mimeType", "");
                    if (!mime.startsWith("audio/")) continue;
                    long rate = f.optLong("bitrate", 0);
                    if (mime.startsWith("audio/mp4") && rate > bestM4aRate) {
                        bestM4aRate = rate;
                        bestM4a = url;
                    }
                    if (rate > bestAnyRate) {
                        bestAnyRate = rate;
                        bestAny = url;
                    }
                }
            }
            if (bestM4a != null) return bestM4a;
            if (bestAny != null) return bestAny;

            /* Kuch videos me sirf combined formats (itag 18) hote hain */
            JSONArray formats = sd.optJSONArray("formats");
            if (formats != null) {
                for (int i = 0; i < formats.length(); i++) {
                    JSONObject f = formats.getJSONObject(i);
                    String url = f.optString("url", "");
                    if (!url.isEmpty()) return url;
                }
            }
            return null;
        }
    }
}
