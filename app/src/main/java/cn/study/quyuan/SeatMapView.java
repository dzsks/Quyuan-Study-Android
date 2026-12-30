package cn.study.quyuan;

import android.content.Context;
import android.animation.ValueAnimator;
import android.view.animation.DecelerateInterpolator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.util.List;
import java.util.function.Consumer;

final class SeatMapView extends View {
    enum Symbol { SEAT, UNAVAILABLE, POWER, SELECTED }
    static final float ASPECT = 1.8f;

    static final class Spot {
        final String no;
        final float x, y;
        final boolean enabled, power;

        Spot(String no, float x, float y, boolean enabled, boolean power) {
            this.no = no;
            this.x = x;
            this.y = y;
            this.enabled = enabled;
            this.power = power;
        }

        float gap(Spot other) {
            return Math.max(Math.abs(x - other.x) * ASPECT, Math.abs(y - other.y));
        }
    }

    private final Spot[] seats;
    private final boolean live;
    private final Palette palette;
    private final int seatFace, seatEdge, unavailableFace;
    private final Consumer<Spot> onPick;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bolt = new Path();
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GestureDetector gestures;
    private final ScaleGestureDetector pinch;
    private final float density, midX, midY, spanX, spanY, side;
    private float fit, scale, panX, panY;
    private Spot selected;
    private ValueAnimator camera;

    SeatMapView(Context c, Palette palette, List<Spot> points, boolean live,
                String initialSeat, Consumer<Spot> onPick) {
        super(c);
        this.live = live;
        this.palette = palette;
        seatFace = live && !palette.mono ? Palette.mix(palette.surface, palette.accent, .09f) : palette.surface;
        seatEdge = live ? palette.accent : Palette.mix(palette.surface, palette.ink, .76f);
        unavailableFace = Palette.mix(palette.surface, palette.ink, palette.dark ? .15f : .10f);
        this.onPick = onPick;
        seats = points.toArray(new Spot[0]);
        density = getResources().getDisplayMetrics().density;
        stroke.setStrokeCap(Paint.Cap.ROUND);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        setBackgroundColor(palette.surface);
        setClickable(true);
        setFocusable(true);

        // Coordinates are percentages of the original plan. Keep its aisles and crop empty margins.
        float left = 100, right = 0, top = 100, bottom = 0, pitch = 4.5f;
        for (int i = 0; i < seats.length; i++) {
            Spot s = seats[i];
            if (s.no.equals(initialSeat)) this.selected = s;
            left = Math.min(left, s.x);
            right = Math.max(right, s.x);
            top = Math.min(top, s.y);
            bottom = Math.max(bottom, s.y);
            // The closest pair limits the size of the square markers at every zoom level.
            for (int j = 0; j < i; j++) {
                pitch = Math.min(pitch, s.gap(seats[j]));
            }
        }
        side = pitch * .82f;
        midX = (left + right) / 2;
        midY = (top + bottom) / 2;
        spanX = Math.max(0, right - left) * ASPECT + pitch;
        spanY = Math.max(0, bottom - top) + pitch;
        describe();

        pinch = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                scaleAt(d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        pinch.setQuickScaleEnabled(false);
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            private boolean autoFocused;

            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onScroll(MotionEvent first, MotionEvent e, float dx, float dy) {
                if (e.getPointerCount() == 1 && !pinch.isInProgress()) {
                    panX -= dx;
                    panY -= dy;
                    constrain();
                }
                return true;
            }

            @Override public boolean onSingleTapUp(MotionEvent e) {
                // Update the preview before a quick press on the action or refresh button.
                boolean small = markerSize() < dp(26);
                boolean picked = pick(e.getX(), e.getY());
                autoFocused = picked && small;
                return picked;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                if (autoFocused) {
                    if(selected!=null && markerSize()<dp(26))focus(x(selected),y(selected));
                    return true;
                }
                if (scale > fit && side * scale >= dp(30)) reset();
                else focus(e.getX(), e.getY());
                return true;
            }
        });
        gestures.setIsLongpressEnabled(false);
    }

    private float dp(float value) { return value * density; }
    private float x(Spot s) { return getWidth() / 2f + panX + (s.x - midX) * ASPECT * scale; }
    private float y(Spot s) { return getHeight() / 2f + panY + (s.y - midY) * scale; }
    private float markerSize() { return Math.min(dp(68), side * scale); }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        stopCamera();
        if (w <= 0 || h <= 0) return;
        float oldFit = fit;
        fit = Math.min(Math.max(1, w - dp(20)) / spanX, Math.max(1, h - dp(20)) / spanY);
        if (oldFit == 0 || scale <= oldFit) fitNow();
        else scaleAt(fit / oldFit, w / 2f, h / 2f);
    }

    private void fitNow() {
        scale = fit;
        panX = panY = 0;
        invalidate();
    }

    void reset() { transition(this::fitNow); }
    void zoom(float factor) { transition(()->zoomNow(factor)); }
    private void zoomNow(float factor) {
        if (factor > 1 && selected != null && x(selected) >= 0 && x(selected) <= getWidth()
                && y(selected) >= 0 && y(selected) <= getHeight()) {
            scaleAt(factor, x(selected), y(selected));
        } else {
            float cx=getWidth()/2f, cy=getHeight()/2f;
            scaleAt(factor, cx, cy);
            // In U-shaped rooms repeated + presses can leave only an empty aisle in view.
            if(factor<=1 || cx<=0 || cy<=0)return;
            float distance=Float.MAX_VALUE;
            Spot nearest=null;
            for(Spot s:seats) {
                float d=Math.max(Math.abs(x(s)-cx)/cx, Math.abs(y(s)-cy)/cy);
                if(d<=.74f)return;
                if(d<distance){nearest=s;distance=d;}
            }
            if(nearest!=null) {
                panX+=cx-x(nearest);
                panY+=cy-y(nearest);
                constrain();
            }
        }
    }

    private void scaleAt(float factor, float px, float py) {
        if (scale <= 0 || !Float.isFinite(factor) || factor <= 0) return;
        float next = Math.max(fit, Math.min(dp(68) / side, scale * factor));
        float change = next / scale - 1;
        panX += (getWidth() / 2f + panX - px) * change;
        panY += (getHeight() / 2f + panY - py) * change;
        scale = next;
        constrain();
    }

    private void focus(float px, float py) {
        if (scale <= 0) return;
        transition(()->{
            panX += getWidth() / 2f - px;
            panY += getHeight() / 2f - py;
            scaleAt(Math.max(2f, dp(39) / (scale * side)), getWidth() / 2f, getHeight() / 2f);
        });
    }

    // Interpolate the actual camera, so picking and dragging always use the displayed positions.
    private void transition(Runnable change) {
        stopCamera();
        float start=scale, x0=panX, y0=panY;
        change.run();
        if(start<=0 || getParent()==null || !ValueAnimator.areAnimatorsEnabled())return;
        float end=scale, x1=panX, y1=panY;
        if(start==end && x0==x1 && y0==y1)return;
        camera=ValueAnimator.ofFloat(0f,1f);
        camera.setDuration(215);
        camera.setInterpolator(new DecelerateInterpolator(1.65f));
        camera.addUpdateListener(v->{
            float t=v.getAnimatedFraction();
            scale=start+(end-start)*t;
            panX=x0+(x1-x0)*t;
            panY=y0+(y1-y0)*t;
            invalidate();
        });
        camera.start();
    }
    private void stopCamera(){
        if(camera!=null){camera.cancel();camera=null;}
    }
    @Override protected void onDetachedFromWindow(){
        stopCamera();
        super.onDetachedFromWindow();
    }

    private void constrain() {
        float dx = Math.max(0, (spanX * scale + dp(20) - getWidth()) / 2f);
        float dy = Math.max(0, (spanY * scale + dp(20) - getHeight()) / 2f);
        panX = Math.max(-dx, Math.min(dx, panX));
        panY = Math.max(-dy, Math.min(dy, panY));
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = markerSize();
        if (size <= 0) return;
        for (Spot s : seats) if (s != selected) drawSeat(canvas, s, size);
        if (selected != null) drawSeat(canvas, selected, size);
    }

    private void drawSeat(Canvas canvas, Spot s, float size) {
        float cx = x(s), cy = y(s);
        if (cx < -size || cy < -size || cx > getWidth() + size || cy > getHeight() + size) return;
        boolean active = s == selected;
        boolean numbers = size >= dp(22);
        if (numbers) {
            label.setTextSize(Math.min(dp(17), size * .42f));
            float width = label.measureText(s.no);
            if (width > size * .84f) label.setTextSize(label.getTextSize() * size * .84f / width);
            numbers = label.getTextSize() >= dp(9);
        }
        drawMarker(canvas, cx, cy, size, s.enabled, active, numbers);
        if (numbers) {
            float baseline = -(label.ascent() + label.descent()) / 2;
            label.setColor(active && s.enabled ? palette.onAccent : palette.ink);
            canvas.drawText(s.no, cx, cy + baseline, label);
        }
        if (s.power) {
            float shift = size * (numbers ? .41f : .35f);
            float dot = Math.min(dp(7), size * (numbers ? .15f : .19f));
            drawPower(canvas, cx + shift, cy - shift, dot);
        }
    }

    // The legend uses exactly the same symbols as the map, including in monochrome.
    View legend(Symbol symbol) {
        return new View(getContext()) {
            @Override protected void onDraw(Canvas c) {
                float x = getWidth() / 2f, y = getHeight() / 2f;
                float size = Math.min(getWidth(), getHeight()) * .82f;
                if (symbol == Symbol.POWER) drawPower(c, x, y, size / 2f);
                else drawMarker(c, x, y, size, symbol != Symbol.UNAVAILABLE, symbol == Symbol.SELECTED, false);
            }
        };
    }

    private void drawMarker(Canvas c, float x, float y, float size, boolean enabled,
                            boolean active, boolean numbered) {
        float r = size / 2f, radius = Math.min(dp(10), size * .23f);
        float edge = Math.min(size * .15f, dp(1.35f));
        if (active) {
            float extra = Math.min(dp(3), size * .095f);
            fill.setColor(palette.accent);
            c.drawRoundRect(x-r-extra, y-r-extra, x+r+extra, y+r+extra,
                    radius+extra, radius+extra, fill);
        }
        fill.setColor(active ? palette.surface : enabled ? seatEdge : unavailableFace);
        c.drawRoundRect(x-r, y-r, x+r, y+r, radius, radius, fill);
        r -= edge;
        fill.setColor(!enabled ? unavailableFace : active ? palette.accent : seatFace);
        c.drawRoundRect(x-r, y-r, x+r, y+r, radius-edge, radius-edge, fill);

        // Keep the number readable by moving the cross or check below it when zoomed in.
        if (enabled && !active) return;
        float dy = numbered ? size * .30f : 0;
        float h = size * (numbered ? .075f : .185f);
        stroke.setStrokeWidth(Math.min(dp(2.4f), h * .73f));
        stroke.setColor(enabled ? palette.onAccent : palette.muted);
        if (enabled) {
            c.drawLine(x-h, y+dy, x-h*.28f, y+dy+h*.65f, stroke);
            c.drawLine(x-h*.28f, y+dy+h*.65f, x+h, y+dy-h*.72f, stroke);
        } else {
            c.drawLine(x-h, y+dy-h, x+h, y+dy+h, stroke);
            c.drawLine(x-h, y+dy+h, x+h, y+dy-h, stroke);
        }
    }

    private void drawPower(Canvas c, float x, float y, float r) {
        fill.setColor(palette.surface);
        c.drawCircle(x, y, r + Math.min(dp(1), r * .24f), fill);
        fill.setColor(palette.ink);
        c.drawCircle(x, y, r, fill);
        if (r >= dp(4)) {
            bolt.reset();
            bolt.moveTo(x + r * .22f, y - r * .74f);
            bolt.lineTo(x - r * .50f, y + r * .10f);
            bolt.lineTo(x - r * .08f, y + r * .10f);
            bolt.lineTo(x - r * .22f, y + r * .74f);
            bolt.lineTo(x + r * .50f, y - r * .10f);
            bolt.lineTo(x + r * .08f, y - r * .10f);
            bolt.close();
            fill.setColor(palette.surface);
            c.drawPath(bolt, fill);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        int action = event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN || event.getPointerCount()>1)stopCamera();
        if (getParent() != null && (action == MotionEvent.ACTION_DOWN ||
                action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
            getParent().requestDisallowInterceptTouchEvent(action == MotionEvent.ACTION_DOWN);
        }
        pinch.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }

    private boolean pick(float px, float py) {
        float size = markerSize();
        if (size <= 0) return false;
        float reach = Math.max(Math.min(dp(8), size * 1.25f), size * .5f + Math.min(dp(5), size * .35f));
        Spot nearest = null;
        float best = Float.MAX_VALUE;
        for (Spot s : seats) {
            float dx = px - x(s), dy = py - y(s);
            float distance = dx * dx + dy * dy;
            if (Math.max(Math.abs(dx), Math.abs(dy)) <= reach && distance < best) {
                nearest = s;
                best = distance;
            }
        }
        if (nearest == null) return false;
        selected = nearest;
        if (size < dp(26)) focus(x(selected), y(selected));
        describe();
        invalidate();
        return performClick();
    }

    private void describe() {
        String desc = "座位分布图，双击切换缩放，双指缩放，拖动查看";
        if (selected != null) desc += "，" + selected.no + " 号" +
                (!selected.enabled ? "，不可选" : live ? "，空闲" : "，离线位置") +
                (selected.power ? "，插座参考位" : "");
        setContentDescription(desc);
    }

    @Override public boolean performClick() {
        super.performClick();
        if (selected == null) return false;
        onPick.accept(selected);
        return true;
    }
}
