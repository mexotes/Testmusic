package com.mexo.music;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

/* v4 - Now Playing wali badi gol disc (reference app jaisa look):
   album art gol ghumta rehta hai, aas-paas pink progress ring hai.
   Ring par ungli ghuma kar seek hota hai, halka tap = play/pause. */
public class DiscView extends View {

    public interface Listener {
        void onSeek(float frac);
        void onTap();
    }

    private Bitmap bmp;
    private float progress = 0f;
    private float rotation = 0f;
    private Listener listener;
    private boolean dragging = false;
    private float downX, downY;
    private long downT;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hole = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint holeRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint placeholder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();

    public DiscView(Context c) { super(c); init(); }
    public DiscView(Context c, AttributeSet a) { super(c, a); init(); }

    private void init() {
        track.setStyle(Paint.Style.STROKE);
        track.setColor(0xFF3A424B);
        arc.setStyle(Paint.Style.STROKE);
        arc.setColor(0xFFE91E63);
        arc.setStrokeCap(Paint.Cap.ROUND);
        knob.setStyle(Paint.Style.FILL);
        knob.setColor(0xFFE91E63);
        hole.setStyle(Paint.Style.FILL);
        hole.setColor(0xFF0B0D10);
        holeRing.setStyle(Paint.Style.STROKE);
        holeRing.setColor(0xFFE91E63);
        placeholder.setStyle(Paint.Style.FILL);
        placeholder.setColor(0xFF282828);
    }

    public void setListener(Listener l) { listener = l; }
    public void setBitmap(Bitmap b) { bmp = b; invalidate(); }
    public void setProgress(float f) { progress = Math.max(0f, Math.min(1f, f)); invalidate(); }
    public void setRotation(float deg) { rotation = deg; invalidate(); }
    public float getRotationAngle() { return rotation; }

    @Override
    protected void onDraw(Canvas cv) {
        super.onDraw(cv);
        float w = getWidth(), h = getHeight();
        float size = Math.min(w, h);
        if (size <= 0) return;
        float cx = w / 2f, cy = h / 2f;
        float stroke = Math.max(6f, size * 0.028f);
        float r = size / 2f - stroke;
        track.setStrokeWidth(stroke);
        arc.setStrokeWidth(stroke);
        RectF oval = new RectF(cx - r, cy - r, cx + r, cy + r);
        cv.drawCircle(cx, cy, r, track);
        if (progress > 0.001f) cv.drawArc(oval, -90f, progress * 360f, false, arc);
        double ang = Math.toRadians(-90 + progress * 360.0);
        float kx = cx + (float) Math.cos(ang) * r;
        float ky = cy + (float) Math.sin(ang) * r;
        cv.drawCircle(kx, ky, stroke * 0.95f, knob);

        float ir = r - stroke * 1.5f;
        clip.reset();
        clip.addCircle(cx, cy, ir, Path.Direction.CW);
        cv.save();
        cv.clipPath(clip);
        if (bmp != null) {
            cv.save();
            cv.rotate(rotation, cx, cy);
            float bw = bmp.getWidth(), bh = bmp.getHeight();
            float sc = Math.max((ir * 2) / bw, (ir * 2) / bh);
            cv.translate(cx - bw * sc / 2f, cy - bh * sc / 2f);
            cv.scale(sc, sc);
            cv.drawBitmap(bmp, 0, 0, null);
            cv.restore();
        } else {
            cv.drawCircle(cx, cy, ir, placeholder);
        }
        cv.restore();

        float hr = size * 0.055f;
        holeRing.setStrokeWidth(Math.max(3f, size * 0.012f));
        cv.drawCircle(cx, cy, hr, hole);
        cv.drawCircle(cx, cy, hr, holeRing);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                dragging = true;
                downX = e.getX(); downY = e.getY();
                downT = System.currentTimeMillis();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging && listener != null) {
                    double dist = Math.hypot(e.getX() - cx, e.getY() - cy);
                    if (dist > getWidth() * 0.26) listener.onSeek(angleFrac(e.getX(), e.getY(), cx, cy));
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (listener != null) {
                    float moved = (float) Math.hypot(e.getX() - downX, e.getY() - downY);
                    if (moved < 24 && System.currentTimeMillis() - downT < 300) listener.onTap();
                    else listener.onSeek(angleFrac(e.getX(), e.getY(), cx, cy));
                }
                dragging = false;
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private float angleFrac(float x, float y, float cx, float cy) {
        double deg = Math.toDegrees(Math.atan2(y - cy, x - cx)) + 90;
        while (deg < 0) deg += 360;
        while (deg >= 360) deg -= 360;
        return (float) (deg / 360.0);
    }
}
