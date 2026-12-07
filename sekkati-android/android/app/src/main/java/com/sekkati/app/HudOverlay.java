package com.sekkati.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The see-through layer over Google Maps: a strip with what's coming and how far ("📷 ٤٠٠ م · 🚦 ٢٠٠ م"),
 * and a small round radar that places the icons around the car, turned to the driving direction (car always points up).
 * Both can be dragged anywhere (the spot is kept per orientation, see Spot). Drawn only — nothing is read from Google's screen.
 */
class HudOverlay {
    private final Context ctx;
    private WindowManager wm;
    private TextView strip;
    private RadarView radar;
    private boolean night;
    private WindowManager.LayoutParams stripP, radarP;
    private Boolean stripLand, radarLand;     // the orientation each window was laid out for

    HudOverlay(Context c) { ctx = c; }

    private int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()); }

    private WindowManager.LayoutParams params(int gravity, int x, int y) {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);   // touchable now, only to drag them (they're small; Google underneath keeps working around them)
        p.gravity = gravity; p.x = x; p.y = y;
        return p;
    }

    /** strip: text (empty = hide the strip); over: speeding (red strip); items: [{ic, d (m), a (deg, 0 = ahead)}]. */
    void show(String text, boolean over, JSONArray items, boolean isNight, boolean showRadar) {
        night = isNight;
        if (wm == null) wm = (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        if (strip == null) {
            strip = new TextView(ctx);
            strip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            strip.setTypeface(Typeface.DEFAULT_BOLD);
            strip.setPadding(dp(14), dp(7), dp(14), dp(7));
            strip.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(20));
            strip.setBackground(g);
            stripP = params(0, 0, 0);
            stripLand = placeStrip();
            Spot.draggable(ctx, "strip", strip, wm, stripP, null);
            try { wm.addView(strip, stripP); } catch (Exception e) { strip = null; }
        } else if (stripLand != Spot.land(ctx)) {
            stripLand = placeStrip();
            try { wm.updateViewLayout(strip, stripP); } catch (Exception ignored) { }
        }
        if (strip != null) {
            strip.setVisibility(!visible || text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
            strip.setText(text);
            GradientDrawable g = (GradientDrawable) strip.getBackground();
            g.setColor(over ? Color.parseColor("#E6D93025") : Color.parseColor(night ? "#D91B2836" : "#E6FFFFFF"));
            g.setStroke(dp(1), Color.parseColor(over ? "#FFFF8A80" : night ? "#998AB4F8" : "#661A73E8"));
            strip.setTextColor(over ? Color.WHITE : Color.parseColor(night ? "#E8EAED" : "#202124"));
        }
        if (showRadar && radar == null) {
            radar = new RadarView(ctx);
            radarP = params(0, 0, 0);
            radarLand = placeRadar();
            Spot.draggable(ctx, "radar", radar, wm, radarP, () -> {     // ضغطة = يكبر/يصغر (بيتحفظ)
                big = !big; ctx.getSharedPreferences("overlay_pos", Context.MODE_PRIVATE).edit().putBoolean("radar_big", big).apply();
                radar.requestLayout(); try { wm.updateViewLayout(radar, radarP); } catch (Exception ignored) { }
            });
            try { wm.addView(radar, radarP); } catch (Exception e) { radar = null; }
        } else if (showRadar && radarLand != Spot.land(ctx)) {
            radarLand = placeRadar();
            try { wm.updateViewLayout(radar, radarP); } catch (Exception ignored) { }
        } else if (!showRadar && radar != null) {
            try { wm.removeView(radar); } catch (Exception ignored) { }
            radar = null;
        }
        if (radar != null) {   // فاضي = مخفي (الدايرة الفاضية كانت بتاخد مكان على الفاضي)
            radar.items = items; radar.invalidate();
            radar.setVisibility(visible && items != null && items.length() > 0 ? View.VISIBLE : View.GONE);
        }
    }

    /* Default spots, away from Google's buttons (they sit on the sides, mirrored in Arabic) and its bottom card:
       portrait: strip at the top under the turn banner, radar bottom-centre above the time/distance bar;
       landscape: strip top-centre under the status bar, radar bottom-centre (Google's card is on the side panel). */
    private boolean placeStrip() {
        return Spot.land(ctx)
                ? Spot.apply(ctx, "strip", stripP, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, dp(6))
                : Spot.apply(ctx, "strip", stripP, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, dp(150));
    }
    private boolean placeRadar() {
        return Spot.land(ctx)
                ? Spot.apply(ctx, "radar", radarP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, dp(8))
                : Spot.apply(ctx, "radar", radarP, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, dp(108));
    }

    /** v77: hidden (not removed) while Google Maps isn't on screen (BubblePlugin's foreground check). */
    private boolean visible = true;
    void setVisible(boolean v) {
        visible = v;
        if (strip != null) strip.setVisibility(v && strip.getText().length() > 0 ? View.VISIBLE : View.GONE);
        if (radar != null) radar.setVisibility(v && radar.items != null && radar.items.length() > 0 ? View.VISIBLE : View.GONE);
    }
    boolean active() { return strip != null || radar != null; }

    void hide() {
        if (wm == null) return;
        if (strip != null) { try { wm.removeView(strip); } catch (Exception ignored) { } strip = null; }
        if (radar != null) { try { wm.removeView(radar); } catch (Exception ignored) { } radar = null; }
    }

    private boolean big;
    private static int kindColor(String e) {
        if (e.contains("📷")) return Color.parseColor("#E6EA4335");      // رادار: أحمر
        if (e.contains("🚦")) return Color.parseColor("#E6FBBC04");      // إشارة: أصفر
        if (e.contains("〰")) return Color.parseColor("#E6FA7B17");      // مطب: برتقالي
        if (e.contains("💳")) return Color.parseColor("#E61A73E8");      // كارتة: أزرق
        if (e.contains("🚓")) return Color.parseColor("#E69334E6");      // لجنة: بنفسجي
        if (e.contains("⛔") || e.contains("🚗")) return Color.parseColor("#E6D93025");
        return Color.parseColor("#E634A853");
    }
    private class RadarView extends View {
        JSONArray items = new JSONArray();
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
                car = new Paint(Paint.ANTI_ALIAS_FLAG), ic = new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final float RANGE = 600f;   // متر: حافة الدايرة

        RadarView(Context c) {
            super(c);
            line.setStyle(Paint.Style.STROKE);
            ic.setTextAlign(Paint.Align.CENTER);
            big = c.getSharedPreferences("overlay_pos", Context.MODE_PRIVATE).getBoolean("radar_big", false);
        }

        @Override
        protected void onMeasure(int w, int h) { int s = dp(big ? 160 : 104); setMeasuredDimension(s, s); }

        @Override
        protected void onDraw(Canvas cv) {
            float s = getWidth(), cx = s / 2f, cy = s / 2f, R = s / 2f - dp(3);
            // ألوان ملاحة جوجل: كحلي بالليل وأبيض بالنهار، والحلقة أزرق جوجل
            fill.setColor(Color.parseColor(night ? "#B31B2836" : "#B3FFFFFF"));
            cv.drawCircle(cx, cy, R, fill);
            line.setStrokeWidth(dp(1.5f));
            line.setColor(Color.parseColor(night ? "#B38AB4F8" : "#B31A73E8"));
            cv.drawCircle(cx, cy, R, line);
            line.setStrokeWidth(dp(1));
            line.setColor(Color.parseColor(night ? "#4DE8EAED" : "#4D202124"));
            cv.drawCircle(cx, cy, R * 300f / RANGE, line);   // دايرة ٣٠٠ م
            // العربية: سهم أزرق زي جوجل، دايماً لفوق
            car.setColor(Color.parseColor(night ? "#8AB4F8" : "#1A73E8"));
            Path p = new Path();
            p.moveTo(cx, cy - dp(10)); p.lineTo(cx + dp(7), cy + dp(8)); p.lineTo(cx, cy + dp(4)); p.lineTo(cx - dp(7), cy + dp(8)); p.close();
            cv.drawPath(p, car);
            ic.setTextSize(dp(17));
            for (int i = 0; items != null && i < items.length(); i++) {
                JSONObject o = items.optJSONObject(i);
                if (o == null) continue;
                double d = Math.min(RANGE, o.optDouble("d", 0)), a = Math.toRadians(o.optDouble("a", 0));
                float r = (float) (d / RANGE) * (R - dp(10));
                float x = cx + (float) (Math.sin(a) * r), y = cy - (float) (Math.cos(a) * r);
                String e = o.optString("ic", "•");
                fill.setColor(kindColor(e));               // دايرة ملونة ورا كل أيقونة عشان تبان على أي خلفية
                cv.drawCircle(x, y, dp(big ? 13 : 11), fill);
                cv.drawText(e, x, y + dp(6), ic);
            }
        }
    }
}
