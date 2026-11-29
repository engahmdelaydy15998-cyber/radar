package com.sekkati.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/**
 * المستخدم: "ما يغطّوش أي حاجة من جوجل ويبقوا جميلين". Where each window over Google Maps sits, separately for portrait
 * and landscape: a default spot away from Google's buttons, and once the driver drags it, the spot is remembered.
 */
final class Spot {
    private Spot() { }

    static boolean land(Context c) {
        return c.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("overlay_pos", Context.MODE_PRIVATE); }

    /** Puts the saved spot (or the default) into p. Returns the orientation it was laid out for. */
    static boolean apply(Context c, String key, WindowManager.LayoutParams p, int defGravity, int defX, int defY) {
        boolean l = land(c);
        String k = key + (l ? "_l" : "_p");
        SharedPreferences sp = prefs(c);
        if (sp.contains(k + "x")) {
            p.gravity = Gravity.TOP | Gravity.START;
            p.x = sp.getInt(k + "x", 0); p.y = sp.getInt(k + "y", 0);
        } else { p.gravity = defGravity; p.x = defX; p.y = defY; }
        return l;
    }

    static void save(Context c, String key, int x, int y) {
        String k = key + (land(c) ? "_l" : "_p");
        prefs(c).edit().putInt(k + "x", x).putInt(k + "y", y).apply();
    }

    /** Drag to move; a tap without moving calls onTap (may be null). */
    static void draggable(final Context c, final String key, final View v, final WindowManager wm,
                          final WindowManager.LayoutParams p, final Runnable onTap) {
        final float slop = 8 * c.getResources().getDisplayMetrics().density;
        v.setOnTouchListener(new View.OnTouchListener() {
            private int sx, sy; private float tx, ty; private boolean moved;
            @Override public boolean onTouch(View view, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN: {
                        int[] loc = new int[2]; v.getLocationOnScreen(loc);
                        p.gravity = Gravity.TOP | Gravity.START; p.x = loc[0]; p.y = loc[1];
                        sx = p.x; sy = p.y; tx = e.getRawX(); ty = e.getRawY(); moved = false;
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        int dx = (int) (e.getRawX() - tx), dy = (int) (e.getRawY() - ty);
                        if (Math.abs(dx) > slop || Math.abs(dy) > slop) moved = true;
                        if (!moved) return true;
                        p.x = sx + dx; p.y = sy + dy;
                        try { wm.updateViewLayout(v, p); } catch (Exception ignored) { }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                        if (moved) save(c, key, p.x, p.y);
                        else if (onTap != null) onTap.run();
                        return true;
                }
                return false;
            }
        });
    }
}
