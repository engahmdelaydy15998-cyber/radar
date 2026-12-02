package com.sekkati.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Calendar;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * v75: "الأحسن ما تنزلش". Every 30 minutes, even with the app closed, look at the weather (Open-Meteo, no key) and the
 * live traffic around home (TomTom incidents + home→work trip time, with the user's own key saved on this phone only).
 * When the roads are really stuck (heavy rain, flooded/closed roads, the usual trip taking 2x+) a notification says so,
 * and another one says when they start to open again.
 */
public class RoadWatch extends Worker {
    private static final String WORK = "roadwatch";
    private static final String CHANNEL = "roads";
    private static final int NOTE_ID = 4712;
    private static final long RENOTIFY_MS = 3 * 3600 * 1000L;

    public RoadWatch(@NonNull Context c, @NonNull WorkerParameters p) { super(c, p); }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("sekkati_roads", Context.MODE_PRIVATE); }

    static void schedule(Context c, boolean on) {
        WorkManager wm = WorkManager.getInstance(c);
        if (!on) { wm.cancelUniqueWork(WORK); return; }
        PeriodicWorkRequest r = new PeriodicWorkRequest.Builder(RoadWatch.class, 30, TimeUnit.MINUTES)
                .setConstraints(new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build();
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, r);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context c = getApplicationContext();
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("on", false)) return Result.success();
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h < 6) return Result.success();                       // ما نصحّيش حد بالليل
        try { notifyIfNeeded(c, check(c)); } catch (Exception ignored) { }
        return Result.success();
    }

    /** One look at the roads now. Returns {level 0/2/3, title, text}. */
    static JSONObject check(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        double lat = p.getFloat("lat", 0), lon = p.getFloat("lon", 0);
        JSONObject out = new JSONObject();
        out.put("level", 0);
        if (lat == 0 && lon == 0) { out.put("text", ""); return out; }

        // 1) المطر دلوقتي والساعتين الجايين
        double rainNow = 0, rainNext = 0; int code = 0;
        try {
            JSONObject w = get(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=precipitation,weather_code&hourly=precipitation&forecast_hours=3&timezone=auto", lat, lon));
            JSONObject cur = w.getJSONObject("current");
            rainNow = cur.optDouble("precipitation", 0); code = cur.optInt("weather_code", 0);
            JSONArray hp = w.getJSONObject("hourly").getJSONArray("precipitation");
            for (int i = 0; i < hp.length(); i++) rainNext = Math.max(rainNext, hp.optDouble(i, 0));
        } catch (Exception ignored) { }
        boolean storm = code == 65 || code == 82 || code >= 95;
        boolean heavyRain = storm || rainNow >= 4 || rainNext >= 6;
        boolean rain = heavyRain || rainNow >= 1 || code == 63 || code == 81;

        // 2) الزحمة والطرق المقفولة/الغرقانة حوالين البيت (حوالي ١٣ كم)
        String key = p.getString("tkey", "");
        int closed = 0, flood = 0, bigJams = 0; double ratio = 0; int liveMin = 0, freeMin = 0;
        if (!key.isEmpty()) {
            try {
                String f = URLEncoder.encode("{incidents{properties{iconCategory,magnitudeOfDelay}}}", "UTF-8");
                JSONObject j = get(String.format(Locale.US,
                        "https://api.tomtom.com/traffic/services/5/incidentDetails?key=%s&bbox=%.5f,%.5f,%.5f,%.5f&fields=%s&language=en-GB&timeValidityFilter=present",
                        URLEncoder.encode(key, "UTF-8"), lon - 0.13, lat - 0.12, lon + 0.13, lat + 0.12, f));
                JSONArray inc = j.optJSONArray("incidents");
                for (int i = 0; inc != null && i < inc.length(); i++) {
                    JSONObject pr = inc.getJSONObject(i).optJSONObject("properties");
                    if (pr == null) continue;
                    int cat = pr.optInt("iconCategory", 0), mag = pr.optInt("magnitudeOfDelay", 0);
                    if (cat == 8) closed++;
                    else if (cat == 11) flood++;
                    else if (cat == 6 && mag >= 3) bigJams++;
                }
            } catch (Exception ignored) { }
            double wlat = p.getFloat("wlat", 0), wlon = p.getFloat("wlon", 0);
            if (wlat != 0 || wlon != 0) try {               // مشوار الشغل المعتاد بياخد كام دلوقتي
                JSONObject r = get(String.format(Locale.US,
                        "https://api.tomtom.com/routing/1/calculateRoute/%.6f,%.6f:%.6f,%.6f/json?key=%s&traffic=true&computeTravelTimeFor=all&routeType=fastest",
                        lat, lon, wlat, wlon, URLEncoder.encode(key, "UTF-8")));
                JSONObject s = r.getJSONArray("routes").getJSONObject(0).getJSONObject("summary");
                int live = s.optInt("travelTimeInSeconds", 0), free = s.optInt("noTrafficTravelTimeInSeconds", 0);
                if (free > 300) { ratio = (double) live / free; liveMin = live / 60; freeMin = free / 60; }
            } catch (Exception ignored) { }
        }

        int blocked = closed + flood;
        int level = 0;
        if (ratio >= 2.2 || flood >= 2 || (blocked >= 4 && rain) || (bigJams >= 12 && rain) || (heavyRain && blocked >= 2)) level = 3;
        else if (ratio >= 1.6 || heavyRain || bigJams >= 8 || blocked >= 2) level = 2;

        StringBuilder t = new StringBuilder();
        if (heavyRain) t.append("مطر شديد"); else if (rain) t.append("مطر");
        if (flood > 0) sep(t).append(flood).append(" طريق غرقان مية");
        if (closed > 0) sep(t).append(closed).append(" طريق مقفول");
        if (bigJams > 0) sep(t).append(bigJams).append(" زحمة كبيرة حواليك");
        if (ratio >= 1.4) sep(t).append("مشوار الشغل ").append(dur(liveMin)).append(" بدل ").append(dur(freeMin));
        out.put("level", level);
        out.put("title", level == 3 ? "🌧️ الأحسن ما تنزلش دلوقتي" : level == 2 ? "⚠️ الطرق بطيئة دلوقتي" : "✅ الطرق ماشية");
        out.put("text", t.toString());
        out.put("at", System.currentTimeMillis());
        p.edit().putString("last", out.toString()).apply();
        return out;
    }

    private static StringBuilder sep(StringBuilder b) { if (b.length() > 0) b.append(" · "); return b; }

    private static String dur(int m) {
        if (m < 60) return m + " دقيقة";
        int hh = m / 60, mm = m % 60;
        return hh + " س" + (mm >= 10 ? " و" + mm + " د" : "");
    }

    private static void notifyIfNeeded(Context c, JSONObject r) throws Exception {
        SharedPreferences p = prefs(c);
        int level = r.optInt("level", 0), last = p.getInt("lastLevel", 0);
        long now = System.currentTimeMillis(), lastAt = p.getLong("lastAt", 0);
        String title = null, text = r.optString("text", "");
        if (level == 3 && (last < 3 || now - lastAt > RENOTIFY_MS)) {
            title = r.optString("title");
            text = (text.isEmpty() ? "" : text + ". ") + "لو المشوار مش ضروري أجّله، ولو لازم تنزل افتح سكّتي قبلها.";
        } else if (level == 2 && last < 2 && now - lastAt > RENOTIFY_MS) {
            title = r.optString("title");
            text = (text.isEmpty() ? "" : text + ". ") + "لو مش مستعجل استنى شوية.";
        } else if (level == 0 && last >= 2) {
            title = "✅ الطرق بدأت تفتح";
            text = "الزحمة والمطر خفّوا حواليك.";
        }
        p.edit().putInt("lastLevel", level).apply();
        if (title == null) return;
        p.edit().putLong("lastAt", now).apply();
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "الطرق واقفة؟", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("بينبّهك لو المطر أو الزحمة قفلوا الطرق حواليك");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 2, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CHANNEL) : new Notification.Builder(c);
        b.setSmallIcon(c.getApplicationInfo().icon)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(Notification.PRIORITY_HIGH);
        try { nm.notify(NOTE_ID, b.build()); } catch (SecurityException ignored) { }
    }

    private static JSONObject get(String u) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        h.setConnectTimeout(10000); h.setReadTimeout(15000);
        try {
            if (h.getResponseCode() != 200) throw new Exception("http " + h.getResponseCode());
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(h.getInputStream(), "UTF-8"))) {
                String line; while ((line = br.readLine()) != null) sb.append(line);
            }
            return new JSONObject(sb.toString());
        } finally { h.disconnect(); }
    }
}
