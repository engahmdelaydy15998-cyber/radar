package com.sekkati.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.audiofx.LoudnessEnhancer;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Floating control over other apps (e.g. Google Maps), like a screen-recorder bubble:
 * a draggable app-icon head, an alert pill next to it, and a row of quick buttons that opens on tap.
 * Button taps are sent to the web layer as "action" events ({id}).
 */
@CapacitorPlugin(name = "Bubble")
public class BubblePlugin extends Plugin {
    private static final String[][] BUTTONS = {
            {"voice", "🎤\nقول"}, {"write", "✍️\nاكتب"}, {"jam", "🚗\nزحمة"}, {"radar", "📷\nرادار"}, {"toll", "💳\nكارتة"},
            {"checkpoint", "🚓\nلجنة"}, {"mute", "🔊\nصوت"}, {"stop", "■\nإنهاء"}, {"open", "↗\nسكّتي"}, {"close", "✕\nإخفاء"}};
    /** v74: two rows of five so the menu fits a portrait phone. */
    private static final int PER_ROW = 5;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private LinearLayout root, menu;
    private TextView head;
    private TextView pill, muteBtn;
    private boolean muted;

    private static BubblePlugin self;
    private Boolean bubbleLand;
    /* Defaults: portrait top-left as before; landscape on the right edge, since Google's compass/search/voice buttons
       sat under it on the left (المستخدم بعت سكرين). */
    private boolean placeBubble() {
        return Spot.land(app())
                ? Spot.apply(app(), "bubble", lp, Gravity.TOP | Gravity.END, dp(8), dp(70))
                : Spot.apply(app(), "bubble", lp, Gravity.TOP | Gravity.START, dp(10), dp(150));
    }

    @Override
    public void load() { self = this; hud = new HudOverlay(app()); }

    /** Called by VoiceActivity with the recognised text (or null plus a reason). */
    static void deliverVoice(String text, String error) {
        if (self == null) return;
        JSObject d = new JSObject();
        d.put("text", text == null ? "" : text);
        if (error != null) d.put("error", error);
        self.notifyListeners("voice", d);
    }

    /** WakeService news for the web layer: heard | unavailable | nolang | noperm | bg | wave */
    static void wakeState(String st) {
        if (self == null) return;
        JSObject d = new JSObject(); d.put("state", st);
        self.notifyListeners("wake", d);
    }

    /** A Google Maps link (or any text) shared to the app, waiting for the web layer to take it. */
    private static String shared;

    /** Called by MainActivity when the app is opened by "Share" or by a maps link; tells the web layer if it is running. */
    static void deliverShared(String text) {
        if (text == null || text.trim().isEmpty()) return;
        shared = text;
        if (self != null) self.notifyListeners("shared", new JSObject());
    }

    /** Returns the waiting shared text once ({text: ""} when there is none). */
    @PluginMethod
    public void takeShared(PluginCall call) {
        JSObject r = new JSObject();
        r.put("text", shared == null ? "" : shared);
        shared = null;
        call.resolve(r);
    }

    /** Follows the redirects of a short link (maps.app.goo.gl) to the full Google Maps URL, which has the coordinates.
     *  Done here because the WebView can't read cross-site redirects. */
    @PluginMethod
    public void resolveUrl(PluginCall call) {
        final String start = call.getString("url", "");
        new Thread(() -> {
            String u = start;
            try {
                for (int i = 0; i < 6; i++) {
                    java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                    c.setInstanceFollowRedirects(false);
                    c.setConnectTimeout(8000);
                    c.setReadTimeout(8000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Sekkati");
                    int code = c.getResponseCode();
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (code < 300 || code >= 400 || loc == null) break;
                    u = new java.net.URL(new java.net.URL(u), loc).toString();
                }
            } catch (Exception ignored) { }
            JSObject r = new JSObject();
            r.put("url", u);
            call.resolve(r);
        }).start();
    }

    /** {on}: ask "أسجّل؟" in a notification when Android sees the phone start driving (Activity Recognition). */
    @PluginMethod
    public void driveAsk(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on", true));
        DriveReceiver.prefs(app()).edit().putBoolean("ask", on).apply();
        JSObject r = new JSObject();
        if (!on) { DriveReceiver.unregister(app()); r.put("granted", true); call.resolve(r); return; }
        boolean granted = DriveReceiver.permitted(app());
        if (!granted && getActivity() != null && Build.VERSION.SDK_INT >= 29)
            getActivity().requestPermissions(new String[]{android.Manifest.permission.ACTIVITY_RECOGNITION}, DriveReceiver.REQ);
        if (granted) DriveReceiver.register(app());
        r.put("granted", granted);
        call.resolve(r);
    }

    /** v75: {on, lat, lon, wlat, wlon, tkey}: watch the roads around home every 30 min (RoadWatch), even with the app closed. */
    @PluginMethod
    public void roadWatch(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on", true));
        android.content.SharedPreferences.Editor e = RoadWatch.prefs(app()).edit().putBoolean("on", on);
        Double lat = call.getDouble("lat"), lon = call.getDouble("lon"), wlat = call.getDouble("wlat"), wlon = call.getDouble("wlon");
        if (lat != null && lon != null) e.putFloat("lat", lat.floatValue()).putFloat("lon", lon.floatValue());
        if (wlat != null && wlon != null) e.putFloat("wlat", wlat.floatValue()).putFloat("wlon", wlon.floatValue());
        else e.remove("wlat").remove("wlon");
        e.putString("tkey", call.getString("tkey", "")).apply();
        RoadWatch.schedule(app(), on);
        call.resolve();
    }

    /** v75: look at the roads now (for the banner when the app opens). Resolves {level, title, text}. */
    @PluginMethod
    public void roadCheck(PluginCall call) {
        new Thread(() -> {
            try { call.resolve(new JSObject(RoadWatch.check(app()).toString())); }
            catch (Exception ex) { call.reject(ex.getMessage()); }
        }).start();
    }

    /** The web layer says whether a trip is being recorded, so the drive notification isn't shown during one. */
    @PluginMethod
    public void recState(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        DriveReceiver.prefs(app()).edit().putBoolean("rec", on).apply();
        if (on) DriveReceiver.cancel(app());
        motion(on && !Boolean.FALSE.equals(call.getBoolean("motion", true)));
        wave(on && Boolean.TRUE.equals(call.getBoolean("wave", false)));
        wantWake = on && Boolean.TRUE.equals(call.getBoolean("wake", false));
        JSObject r = new JSObject();
        r.put("wakeAvail", WakeService.available(app()));
        r.put("wakePerm", micOk());
        syncWake();
        call.resolve(r);
    }

    /* "سكّتي" من غير زرار: WakeService listens on-device while a trip is recorded. */
    private boolean wantWake, micAsked;
    private boolean micOk() {
        return Build.VERSION.SDK_INT < 23 || app().checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    private void syncWake() {
        if (!wantWake) { if (WakeService.running()) WakeService.stop(app()); return; }
        if (!WakeService.available(app())) { wakeState("unavailable"); return; }
        if (!micOk()) {
            if (!micAsked && getActivity() != null && Build.VERSION.SDK_INT >= 23) {
                micAsked = true;
                getActivity().requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 41);
            }
            return;
        }
        try { WakeService.start(app()); } catch (Exception e) { wakeState("bg"); }
    }

    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        if (wantWake && !WakeService.running()) syncWake();   // after the mic permission dialog, or a failed start from the background
    }

    /* ✋ تلويحة بالإيد قدام الموبايل (حساس القرب) تفتح المايك: near, then far again within 0.1-1.5 s. */
    private SensorEventListener waveL;
    private long nearAt, lastWave;
    private void wave(boolean on) {
        SensorManager sm = (SensorManager) app().getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return;
        if (waveL != null) { sm.unregisterListener(waveL); waveL = null; }
        if (!on) return;
        final Sensor px = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY, true) != null
                ? sm.getDefaultSensor(Sensor.TYPE_PROXIMITY, true) : sm.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        if (px == null) return;
        nearAt = 0;
        waveL = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) {
                long t = System.currentTimeMillis();
                boolean near = e.values[0] < Math.min(px.getMaximumRange(), 5f);
                if (near) { nearAt = t; return; }
                long d = nearAt == 0 ? -1 : t - nearAt;
                nearAt = 0;
                if (d >= 80 && d <= 1500 && t - lastWave > 4000) {
                    lastWave = t;
                    wakeState("wave");
                    main.post(() -> startVoice());
                }
            }
            @Override public void onAccuracyChanged(Sensor s, int a) {}
        };
        sm.registerListener(waveL, px, SensorManager.SENSOR_DELAY_NORMAL);
    }

    /* Bumps and broken roads from the accelerometer while a trip is recorded (keeps working in the background,
       because the GPS foreground service keeps the app alive). Sends "motion" events to the web layer:
       {type:"peak", v} for a vertical jolt (m/s²), and {type:"rms", v} every 2 s for the vibration level. */
    private SensorEventListener motionL;
    private final float[] grav = new float[3];
    private double sumSq; private int nSq; private long winStart, lastPeak;
    private void motion(boolean on) {
        SensorManager sm = (SensorManager) app().getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return;
        if (motionL != null) { sm.unregisterListener(motionL); motionL = null; }
        if (!on) return;
        Sensor acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (acc == null) return;
        grav[0] = 0; grav[1] = 0; grav[2] = 0; sumSq = 0; nSq = 0; winStart = 0; lastPeak = 0;
        motionL = new SensorEventListener() {
            @Override public void onSensorChanged(SensorEvent e) {
                long t = System.currentTimeMillis();
                for (int i = 0; i < 3; i++) grav[i] = grav[i] == 0 ? e.values[i] : grav[i] * 0.95f + e.values[i] * 0.05f;
                double g = Math.sqrt(grav[0] * grav[0] + grav[1] * grav[1] + grav[2] * grav[2]);
                if (g < 5) return;
                double v = (e.values[0] * grav[0] + e.values[1] * grav[1] + e.values[2] * grav[2]) / g - g;   // vertical, gravity removed
                sumSq += v * v; nSq++;
                if (winStart == 0) winStart = t;
                if (t - winStart >= 2000) {
                    JSObject d = new JSObject(); d.put("type", "rms"); d.put("v", Math.sqrt(sumSq / Math.max(1, nSq)));
                    notifyListeners("motion", d); sumSq = 0; nSq = 0; winStart = t;
                }
                if (Math.abs(v) > 4.0 && t - lastPeak > 800) {
                    lastPeak = t;
                    JSObject d = new JSObject(); d.put("type", "peak"); d.put("v", Math.abs(v));
                    notifyListeners("motion", d);
                }
            }
            @Override public void onAccuracyChanged(Sensor s, int a) {}
        };
        sm.registerListener(motionL, acc, SensorManager.SENSOR_DELAY_GAME);
    }

    /** Opens the voice-input dialog over the current screen (works on top of Google Maps). */
    @PluginMethod
    public void voice(PluginCall call) {
        startVoice();
        call.resolve();
    }

    private void startVoice() {
        if (WakeService.command()) return;   // the on-device listener has the mic already: no dialog needed (works in the background too)
        Intent i = new Intent(app(), VoiceActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        app().startActivity(i);
    }

    private Context app() { return getContext().getApplicationContext(); }

    private boolean allowed() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(app());
    }

    @PluginMethod
    public void canDraw(PluginCall call) {
        JSObject r = new JSObject();
        r.put("value", allowed());
        call.resolve(r);
    }

    @PluginMethod
    public void requestDraw(PluginCall call) {
        if (!allowed()) {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + app().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app().startActivity(i);
        }
        call.resolve();
    }

    /** Opens Android's text-to-speech settings so the user can pick Google's engine / download a better Arabic voice. */
    /** True when Android won't put the app to sleep for battery saving (background GPS keeps going). */
    @PluginMethod
    public void batteryOk(PluginCall call) {
        JSObject r = new JSObject();
        boolean ok = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) app().getSystemService(Context.POWER_SERVICE);
            ok = pm == null || pm.isIgnoringBatteryOptimizations(app().getPackageName());
        }
        r.put("value", ok);
        call.resolve(r);
    }

    /** Asks the user to exempt the app from battery optimisation; falls back to the settings list. */
    @SuppressLint("BatteryLife")
    @PluginMethod
    public void requestBattery(PluginCall call) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + app().getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app().startActivity(i);
            } catch (Exception e) {
                try {
                    Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    app().startActivity(i);
                } catch (Exception ignored) { }
            }
        }
        call.resolve();
    }

    private MediaPlayer player;

    /** One audio-focus hold for every spoken alert (clip or phone TTS). GAIN_TRANSIENT: music / YouTube pause while
     *  Sekkati talks and resume right after, so the alert is never buried under the music. */
    private AudioFocusRequest navFocus;
    private int focusHolders;
    private boolean wakePaused;
    private final Runnable focusRelease = () -> {
        if (focusHolders != 0) return;
        abandonFocus();
        if (wakePaused) { wakePaused = false; WakeService.resume(); }
    };

    private void holdFocus() {
        if (!wakePaused) { wakePaused = true; WakeService.pause(); }   // so "سكّتي" isn't heard from our own voice
        focusHolders++;
        main.removeCallbacks(focusRelease);
        if (navFocus != null) return;
        AudioManager am = (AudioManager) app().getSystemService(Context.AUDIO_SERVICE);
        if (am == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        navFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build();
        am.requestAudioFocus(navFocus);
    }

    /** Lets go a little later, so back-to-back sentences don't make the music jump in between. */
    private void dropFocus() {
        if (focusHolders > 0) focusHolders--;
        main.removeCallbacks(focusRelease);
        main.postDelayed(focusRelease, 700);
    }

    private void abandonFocus() {
        AudioManager am = (AudioManager) app().getSystemService(Context.AUDIO_SERVICE);
        if (am != null && navFocus != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) am.abandonAudioFocusRequest(navFocus);
        navFocus = null;
    }

    /** {on:true} before phone TTS speaks, {on:false} after it ends. */
    @PluginMethod
    public void focus(PluginCall call) {
        final boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        main.post(() -> { if (on) holdFocus(); else dropFocus(); call.resolve(); });
    }

    /** Plays a bundled voice clip (e.g. "voice/abc.mp3" from the web assets) over other apps, ducking Google Maps / music,
     *  and resolves when it finishes, so the web speech queue can play the next one. */
    @PluginMethod
    public void play(final PluginCall call) {
        final String file = call.getString("file", "");
        final boolean listen = Boolean.TRUE.equals(call.getBoolean("listen", false));
        final int boost = call.getInt("boost", 1200);   // mB: the clips were too quiet next to Google Maps and the road noise
        main.post(() -> {
            try {
                if (player != null) { try { player.release(); } catch (Exception ignored) { } player = null; }
                final AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
                holdFocus();
                AssetFileDescriptor fd = app().getAssets().openFd("public/" + file);
                final MediaPlayer mp = new MediaPlayer();
                player = mp;
                mp.setAudioAttributes(attrs);
                mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                fd.close();
                LoudnessEnhancer le = null;
                if (boost > 0) { try { le = new LoudnessEnhancer(mp.getAudioSessionId()); le.setTargetGain(Math.min(boost, 2500)); le.setEnabled(true); } catch (Exception ignored) { le = null; } }
                final LoudnessEnhancer leF = le;
                final Runnable done = () -> {
                    if (leF != null) try { leF.release(); } catch (Exception ignored) { }
                    dropFocus();
                    try { mp.release(); } catch (Exception ignored) { }
                    if (player == mp) player = null;
                };
                mp.setOnCompletionListener(p -> {
                    done.run();
                    JSObject r = new JSObject();
                    if (listen) { try { startVoice(); r.put("listening", true); } catch (Exception ignored) { } }
                    call.resolve(r);
                });
                mp.setOnErrorListener((p, what, extra) -> { done.run(); call.reject("play error " + what); return true; });
                mp.prepare();
                mp.start();
            } catch (Exception e) {
                dropFocus();
                call.reject("play failed: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void openTtsSettings(PluginCall call) {
        Intent i = new Intent("com.android.settings.TTS_SETTINGS");
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { app().startActivity(i); } catch (Exception e) {
            Intent s = new Intent(Settings.ACTION_SETTINGS);
            s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app().startActivity(s);
        }
        call.resolve();
    }

    @PluginMethod
    public void show(PluginCall call) {
        final String text = call.getString("text", "");
        final String level = call.getString("level", "info");
        final boolean m = Boolean.TRUE.equals(call.getBoolean("muted", false));
        final Boolean nightArg = call.getBoolean("night");
        main.post(() -> {
            if (!allowed()) return;
            ensure();
            if (root != null && lp != null && bubbleLand != null && bubbleLand != Spot.land(app())) {
                bubbleLand = placeBubble();
                try { wm.updateViewLayout(root, lp); } catch (Exception ignored) { }
            }
            night = nightArg != null ? nightArg : systemNight();
            applyTheme();
            boolean alert = "warn".equals(level) || "danger".equals(level);
            pill.setVisibility(alert && !text.isEmpty() ? View.VISIBLE : View.GONE);
            pill.setText(text);
            ((GradientDrawable) pill.getBackground()).setColor("danger".equals(level) ? Color.parseColor("#F2E5394F") : Color.parseColor("#F2F5C451"));
            pill.setTextColor("danger".equals(level) ? Color.WHITE : Color.parseColor("#1a1a1a"));
            ((GradientDrawable) head.getBackground()).setStroke(dp(3), Color.parseColor("danger".equals(level) ? "#FF5A6E" : alert ? "#F5C451" : night ? "#8AB4F8" : "#1A73E8"));
            setMuted(m);
            root.setVisibility(fgShown ? View.VISIBLE : View.GONE); fgStart();
        });
        call.resolve();
    }

    @PluginMethod
    public void hide(PluginCall call) {
        main.post(() -> { remove(); hud.hide(); });
        call.resolve();
    }

    /** The see-through strip + mini radar over Google Maps (HudOverlay). */
    private HudOverlay hud;

    @PluginMethod
    public void hud(PluginCall call) {
        final boolean on = Boolean.TRUE.equals(call.getBoolean("on", true));
        final String text = call.getString("text", "");
        final boolean over = Boolean.TRUE.equals(call.getBoolean("over", false));
        final boolean showRadar = !Boolean.FALSE.equals(call.getBoolean("radar", true));
        final Boolean nightArg = call.getBoolean("night");
        final com.getcapacitor.JSArray items = call.getArray("items", new com.getcapacitor.JSArray());
        main.post(() -> {
            if (!on || !allowed()) { hud.hide(); return; }
            hud.show(text, over, items, nightArg != null ? nightArg : systemNight(), showRadar);
            hud.setVisible(fgShown); fgStart();
        });
        call.resolve();
    }

    /* v77: الفقاعة والشريط والرادار بيبانوا بس وجوجل مابس (أو سكّتي) قدامك. لما تصغّر جوجل (صورة في صورة) أو تفتح أي تطبيق تاني
       بيستخبوا، ويرجعوا لما ترجع لجوجل. ده محتاج إذن "الوصول لبيانات الاستخدام" (بنعرف اسم التطبيق اللي قدام بس، مش بنقرا شاشته). */
    private String fgPkg; private long fgFrom; private boolean fgRun, fgShown = true;
    private boolean usageOk() {
        try {
            android.app.AppOpsManager ao = (android.app.AppOpsManager) app().getSystemService(Context.APP_OPS_SERVICE);
            int m = Build.VERSION.SDK_INT >= 29
                    ? ao.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), app().getPackageName())
                    : ao.checkOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), app().getPackageName());
            return m == android.app.AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) { return false; }
    }
    private boolean fgOnly() { return app().getSharedPreferences("overlay_pos", Context.MODE_PRIVATE).getBoolean("fg_only", true); }
    private final Runnable fgTick = new Runnable() {
        @Override public void run() {
            if (root == null && !hud.active()) { fgRun = false; return; }
            boolean show = true;
            if (fgOnly() && usageOk()) {
                try {
                    android.app.usage.UsageStatsManager um = (android.app.usage.UsageStatsManager) app().getSystemService(Context.USAGE_STATS_SERVICE);
                    long now = System.currentTimeMillis();
                    android.app.usage.UsageEvents ev = um.queryEvents(fgFrom > 0 ? fgFrom : now - 600000, now);
                    android.app.usage.UsageEvents.Event e = new android.app.usage.UsageEvents.Event();
                    while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.getEventType() == android.app.usage.UsageEvents.Event.MOVE_TO_FOREGROUND) fgPkg = e.getPackageName(); }
                    fgFrom = now;
                } catch (Exception ignored) { }
                show = fgPkg == null || fgPkg.startsWith("com.google.android.apps.maps") || fgPkg.equals(app().getPackageName());
            }
            if (show != fgShown) {
                fgShown = show;
                if (root != null) root.setVisibility(show ? View.VISIBLE : View.GONE);
                hud.setVisible(show);
            }
            main.postDelayed(this, 1200);
        }
    };
    private void fgStart() { if (!fgRun) { fgRun = true; main.postDelayed(fgTick, 600); } }

    @PluginMethod
    public void canUsage(PluginCall call) {
        JSObject r = new JSObject(); r.put("value", usageOk()); r.put("on", fgOnly()); call.resolve(r);
    }

    @PluginMethod
    public void requestUsage(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            if (Build.VERSION.SDK_INT >= 29) i.setData(Uri.parse("package:" + app().getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { app().startActivity(i); } catch (Exception e) { i.setData(null); app().startActivity(i); }
        } catch (Exception ignored) { }
        call.resolve();
    }

    @PluginMethod
    public void fgOnly(PluginCall call) {
        boolean on = !Boolean.FALSE.equals(call.getBoolean("on", true));
        app().getSharedPreferences("overlay_pos", Context.MODE_PRIVATE).edit().putBoolean("fg_only", on).apply();
        if (!on) main.post(() -> { fgShown = true; if (root != null) root.setVisibility(View.VISIBLE); hud.setVisible(true); });
        call.resolve();
    }

    @Override
    protected void handleOnDestroy() {
        main.post(() -> { remove(); hud.hide(); });
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, app().getResources().getDisplayMetrics());
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp((int) radiusDp));
        return g;
    }

    /** Colors follow Google Maps: white + blue #1a73e8 by day, #202124 + light blue #8ab4f8 at night. */
    private boolean night;
    private final java.util.List<TextView> buttons = new java.util.ArrayList<>();

    private boolean systemNight() {
        return (app().getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private void applyTheme() {
        if (root == null) return;
        ((GradientDrawable) head.getBackground()).setColor(Color.parseColor(night ? "#1B2836" : "#FFFFFF"));
        head.setTextColor(Color.parseColor(night ? "#5FD3A0" : "#0B7A6B"));
        ((GradientDrawable) menu.getBackground()).setColor(Color.parseColor(night ? "#F2202124" : "#F7FFFFFF"));
        for (TextView t : buttons) {
            ((GradientDrawable) t.getBackground()).setColor(Color.parseColor(night ? "#303134" : "#E8F0FE"));
            t.setTextColor(Color.parseColor(night ? "#8AB4F8" : "#1A73E8"));
        }
    }

    private void setMuted(boolean m) {
        muted = m;
        if (muteBtn != null) muteBtn.setText(m ? "🔇\nصامت" : "🔊\nصوت");
    }

    private void emit(String id) {
        JSObject d = new JSObject();
        d.put("id", id);
        notifyListeners("action", d);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void ensure() {
        if (root != null) return;
        wm = (WindowManager) app().getSystemService(Context.WINDOW_SERVICE);
        root = new LinearLayout(app());
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout top = new LinearLayout(app());
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        // The word "سكّتي" itself (not the logo), in the app's teal: stands apart from Google's blue route and the yellow/red alerts.
        head = new TextView(app());
        head.setText("سكّتي");
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        head.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        head.setGravity(Gravity.CENTER);
        head.setIncludeFontPadding(false);
        GradientDrawable ring = new GradientDrawable();
        ring.setCornerRadius(dp(24));
        ring.setColor(Color.parseColor("#FFFFFF"));
        ring.setStroke(dp(3), Color.parseColor("#1A73E8"));
        head.setBackground(ring);
        head.setPadding(dp(14), 0, dp(14), 0);
        head.setElevation(dp(6));
        top.addView(head, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)));
        pill = new TextView(app());
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pill.setPadding(dp(12), dp(8), dp(12), dp(8));
        pill.setMaxWidth(dp(230));
        pill.setBackground(round(Color.parseColor("#F2F5C451"), 18));
        pill.setElevation(dp(6));
        pill.setVisibility(View.GONE);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pl.setMarginStart(dp(8));
        top.addView(pill, pl);
        root.addView(top);

        menu = new LinearLayout(app());
        menu.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = null;
        menu.setPadding(dp(5), dp(5), dp(5), dp(5));
        menu.setBackground(round(Color.parseColor("#F2121214"), 22));
        menu.setElevation(dp(8));
        menu.setVisibility(View.GONE);
        for (int bi = 0; bi < BUTTONS.length; bi++) {
            String[] b = BUTTONS[bi];
            if (bi % PER_ROW == 0) {
                row = new LinearLayout(app());
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                if (bi > 0) rl.topMargin = dp(4);
                menu.addView(row, rl);
            }
            TextView t = new TextView(app());
            t.setText(b[1]);
            t.setGravity(Gravity.CENTER);
            t.setTextColor(Color.WHITE);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            t.setLineSpacing(0, 1.05f);
            t.setBackground(round(Color.parseColor("#2A2A2E"), 14));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(44), dp(54));
            bl.setMargins(dp(2), 0, dp(2), 0);
            final String id = b[0];
            t.setOnClickListener(v -> {
                if ("open".equals(id) || "write".equals(id)) openApp();   // الكتابة محتاجة كيبورد، فبتتعمل جوه سكّتي
                else if ("voice".equals(id)) startVoice();
                else if ("mute".equals(id)) setMuted(!muted);
                emit(id);
                if ("close".equals(id)) { main.post(this::remove); return; }
                if (!"mute".equals(id)) menu.setVisibility(View.GONE);
            });
            if ("mute".equals(id)) muteBtn = t;
            buttons.add(t);
            row.addView(t, bl);
        }
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ml.topMargin = dp(8);
        root.addView(menu, ml);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        bubbleLand = placeBubble();   // بيرجع مكان ما السواق ساب الفقاعة، لكل وضع (طولي/أفقي) لوحده
        head.setOnTouchListener(new View.OnTouchListener() {
            private int sx, sy;
            private float tx, ty;
            private boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN: {
                        int[] loc = new int[2]; root.getLocationOnScreen(loc);
                        lp.gravity = Gravity.TOP | Gravity.START; lp.x = loc[0]; lp.y = loc[1];
                        sx = lp.x; sy = lp.y; tx = e.getRawX(); ty = e.getRawY(); moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE:
                        int dx = (int) (e.getRawX() - tx), dy = (int) (e.getRawY() - ty);
                        if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true;
                        lp.x = sx + dx; lp.y = sy + dy;
                        wm.updateViewLayout(root, lp);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) Spot.save(app(), "bubble", lp.x, lp.y);
                        if (!moved) menu.setVisibility(menu.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                        return true;
                }
                return false;
            }
        });
        wm.addView(root, lp);
    }

    private void openApp() {
        Intent i = app().getPackageManager().getLaunchIntentForPackage(app().getPackageName());
        if (i == null) return;
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        app().startActivity(i);
    }

    private void remove() {
        if (root != null && wm != null) {
            try { wm.removeView(root); } catch (Exception ignored) { }
        }
        root = null; menu = null; head = null; pill = null; muteBtn = null;
        buttons.clear();
    }
}
