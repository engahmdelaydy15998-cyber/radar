package com.sekkati.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * المستخدم: "صعب أدوس على زرار قول وأنا في الطريق"، ومش عاوز مايك بيبعت كلامه لأي حتة.
 * Listens for the word "سكّتي" with the phone's ON-DEVICE recognizer only (createOnDeviceSpeechRecognizer, Android 12+):
 * no audio leaves the phone. After the word: a short beep, then the next sentence goes to the web layer like the 🎤 button.
 * "سكّتي هنا رادار" in one breath works too. Runs as a microphone foreground service during a recorded trip.
 */
public class WakeService extends Service {
    static final String CHANNEL = "wake";
    private static WakeService self;
    private static boolean wanted;

    private final Handler main = new Handler(Looper.getMainLooper());
    private SpeechRecognizer sr;
    private boolean cmd;          // listening for the command after the wake word
    private boolean heard;        // wake word seen in a partial result of this session
    private int paused;           // our own voice is playing / the dialog recogniser has the mic
    private boolean listening;
    private int fails;

    private static final Pattern WAKE = Pattern.compile("س\\s?ك+\\s?ت\\s?ي");

    static boolean running() { return self != null; }

    static void start(Context c) {
        wanted = true;
        if (self != null) return;
        Intent i = new Intent(c, WakeService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void stop(Context c) {
        wanted = false;
        c.stopService(new Intent(c, WakeService.class));
    }

    /** Is the on-device recogniser there at all? (Android 12+ with Google's speech services) */
    static boolean available(Context c) {
        return Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c);
    }

    /** Our alert is speaking: stop listening so it doesn't hear itself. */
    static void pause() { if (self != null) self.main.post(() -> { self.paused++; self.halt(); }); }
    static void resume() {
        if (self != null) self.main.post(() -> {
            if (self.paused > 0) self.paused--;
            if (self.paused == 0) self.main.postDelayed(self.loop, 400);
        });
    }
    /** The 🎤 button / the wave / the "أيوه؟" after an alert: take one sentence now. */
    static boolean command() {
        if (self == null || !self.ok()) return false;
        self.main.post(() -> { self.halt(); self.cmd = true; self.beep(); self.main.postDelayed(self.loop, 250); });
        return true;
    }

    private boolean ok() { return sr != null; }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        self = this;
        Notification n = note();
        try {
            if (Build.VERSION.SDK_INT >= 30) startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            else startForeground(7, n);
        } catch (Exception e) {          // Android 14: a mic service can't start from the background
            BubblePlugin.wakeState("bg");
            self = null; stopSelf(); return;
        }
        if (!available(this)) { BubblePlugin.wakeState("unavailable"); self = null; stopSelf(); return; }
        sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
        sr.setRecognitionListener(listener);
        main.post(loop);
    }

    @Override public int onStartCommand(Intent i, int f, int id) { return START_NOT_STICKY; }

    @Override
    public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (sr != null) { try { sr.destroy(); } catch (Exception ignored) { } sr = null; }
        if (self == this) self = null;
        super.onDestroy();
    }

    private Notification note() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "نادي سكّتي", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pi = open == null ? null : PendingIntent.getActivity(this, 7, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(getApplicationInfo().icon)
                .setContentTitle("قول \"سكّتي\" وأنا أسمعك")
                .setContentText("السمع على الموبايل نفسه، ومفيش صوت بيطلع برّه")
                .setOngoing(true);
        if (pi != null) b.setContentIntent(pi);
        return b.build();
    }

    private final Runnable loop = () -> {
        if (sr == null || paused > 0 || listening) return;
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, !cmd);
        i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        if (cmd) {
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L);
            i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2500L);
        }
        heard = false;
        try { sr.startListening(i); listening = true; } catch (Exception e) { listening = false; main.postDelayed(this.loop, 2000); }
    };

    private void halt() {
        main.removeCallbacks(loop);
        if (sr != null && listening) { try { sr.cancel(); } catch (Exception ignored) { } }
        listening = false;
    }

    private void again(long ms) { main.removeCallbacks(loop); main.postDelayed(loop, ms); }

    private void beep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            main.postDelayed(tg::release, 400);
        } catch (Exception ignored) { }
    }

    static String norm(String s) {
        return s.replaceAll("[\\u064B-\\u0652\\u0640]", "").replace('ى', 'ي').replace('ة', 'ه').trim();
    }

    /** The text after "سكّتي", or null if the word isn't there. */
    static String afterWake(String s) {
        Matcher m = WAKE.matcher(norm(s));
        if (!m.find()) return null;
        return norm(s).substring(m.end()).replaceAll("^[\\s،,.]+", "").trim();
    }

    private static String first(Bundle b) {
        if (b == null) return null;
        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return r == null || r.isEmpty() ? null : r.get(0);
    }

    private final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle p) { fails = 0; }
        @Override public void onBeginningOfSpeech() { }
        @Override public void onRmsChanged(float v) { }
        @Override public void onBufferReceived(byte[] b) { }
        @Override public void onEndOfSpeech() { }
        @Override public void onEvent(int t, Bundle p) { }

        @Override public void onPartialResults(Bundle b) {
            if (cmd || heard) return;
            String t = first(b);
            if (t != null && afterWake(t) != null) heard = true;   // wait for the final result: "سكّتي هنا رادار"
        }

        @Override public void onResults(Bundle b) {
            listening = false;
            if (cmd) {
                cmd = false;
                String t = first(b);
                BubblePlugin.deliverVoice(t, t == null ? "no-speech" : null);
                again(1200);
                return;
            }
            String rest = null;
            ArrayList<String> all = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
            if (all != null) for (String t : all) { String a = afterWake(t); if (a != null) { rest = a; break; } }
            if (rest == null && !heard) { again(150); return; }
            if (rest != null && rest.length() >= 2) { BubblePlugin.deliverVoice(rest, null); again(1200); return; }
            BubblePlugin.wakeState("heard");
            cmd = true; beep(); again(250);
        }

        @Override public void onError(int err) {
            listening = false;
            if (cmd && (err == SpeechRecognizer.ERROR_NO_MATCH || err == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                cmd = false; BubblePlugin.deliverVoice(null, "no-speech"); again(1200); return;
            }
            if (Build.VERSION.SDK_INT >= 31 && (err == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || err == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)) {
                cmd = false;
                if (Build.VERSION.SDK_INT >= 33) {
                    try {
                        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG");
                        sr.triggerModelDownload(i);
                    } catch (Exception ignored) { }
                }
                BubblePlugin.wakeState("nolang");
                again(120000);        // try again after the download had time
                return;
            }
            if (err == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) { BubblePlugin.wakeState("noperm"); stopSelf(); return; }
            cmd = false;
            fails++;
            // no match / timeout are the normal "nobody said anything" loop; busy/client errors back off
            again(err == SpeechRecognizer.ERROR_NO_MATCH || err == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ? 150 : Math.min(30000, 1000L * fails));
        }
    };
}
