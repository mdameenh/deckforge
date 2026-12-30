package com.deckforge.deck;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** The deck screen: PC readings, setups, recording, hands and a scrolling market ticker. */
final class DeckView extends View {
    interface Actions {
        void show(String target);
        void record(boolean start);
        void toggleHands();
        void recenterHands();
        void freezeHands(boolean on);
        void showGames();
        void openAssistant();
        void changeAddress();
        void dim(boolean on);
    }

    private static final long HOLD_MS = 2000, ADDRESS_HOLD_MS = 1000, STALE_MS = 3500;
    private static final long DIM_AFTER_MS = 180000, AWAY_AFTER_MS = 60000, SHIFT_EVERY_MS = 60000;
    private static final String[] TARGETS = {"desk", "playseat"};
    private static final String[] LABELS = {"Desk", "Playseat"};
    private static final String[] STATS = {"cpu", "gpu", "gpuTemp", "ramUsed", "vramUsed"};
    private static final String[] STAT_NAMES = {"CPU", "GPU", "GPU TEMP", "MEMORY", "VIDEO MEMORY"};
    private static final int HISTORY = 60;
    // What is under the finger.
    private static final int NOTHING = -1, DESK = 0, PLAYSEAT = 1, EMPTY = 2, RECORD = 3, HANDS = 4,
            RECENTER = 5, FREEZE = 6, GAMES = 7, ASSISTANT = 8;

    private final Actions actions;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();
    private final RectF[] hit = new RectF[9];

    private boolean tracking, frozen;
    private String trackingStatus = "", handTarget = "";
    private String active = "other", error = "";
    private String recState = "unavailable", recDetail = "";
    private int recSeconds;
    private JSONObject stats;
    private long statsAt, tickerAt;
    private JSONArray ticker = new JSONArray();
    private final float[][] history = new float[STATS.length][HISTORY];
    private int samples;
    private boolean connected, busy, dimmed;
    private long receivedAt, pressedAt, touchedAt, lastFrame;
    private int pressed = NOTHING;
    private float highlight = -1f, switchOn, shiftX, shiftY;

    DeckView(Context context, Actions actions) {
        super(context);
        this.actions = actions;
        Theme.load(context);
        for (int i = 0; i < hit.length; i++) hit[i] = new RectF();
        touchedAt = receivedAt = SystemClock.elapsedRealtime();
    }

    void setConnected(boolean now) {
        connected = now;
        if (!now) pressed = NOTHING;
        invalidate();
    }

    void setState(String activeNow, boolean busyNow, String errorNow) {
        if (!activeNow.equals(active)) wake();
        active = activeNow;
        busy = busyNow;
        error = errorNow;
        receivedAt = SystemClock.elapsedRealtime();
        invalidate();
    }

    void setRecording(String state, int seconds, String detail) {
        recState = state;
        recSeconds = seconds;
        recDetail = detail;
        invalidate();
    }

    void setStats(JSONObject message) {
        stats = message;
        statsAt = SystemClock.elapsedRealtime();
        for (int i = 0; i < STATS.length; i++) {
            System.arraycopy(history[i], 1, history[i], 0, HISTORY - 1);
            history[i][HISTORY - 1] = (float) message.optDouble(STATS[i]);
        }
        if (samples < HISTORY) samples++;
        invalidate();
    }

    void setTicker(JSONArray items) {
        if (items == null) return;
        ticker = items;
        tickerAt = SystemClock.elapsedRealtime();
        invalidate();
    }

    void setTracking(boolean on, String status) {
        tracking = on;
        trackingStatus = status;
        invalidate();
    }

    void setHandState(String target, boolean frozenNow) {
        handTarget = target;
        frozen = frozenNow;
        invalidate();
    }

    /** Full brightness again, for a touch or a card. */
    void wake() {
        touchedAt = SystemClock.elapsedRealtime();
        if (dimmed) {
            dimmed = false;
            actions.dim(false);
        }
        invalidate();
    }

    private boolean recording() {
        return recState.equals("active") || recState.equals("paused");
    }

    boolean live() {
        return connected && SystemClock.elapsedRealtime() - receivedAt < STALE_MS;
    }

    /** The PC has been gone for a while: show only a drifting clock. */
    private boolean away() {
        long now = SystemClock.elapsedRealtime();
        return !live() && now - receivedAt > AWAY_AFTER_MS && now - touchedAt > AWAY_AFTER_MS;
    }

    private boolean available(int i) {
        return live() && !busy && !TARGETS[i].equals(active);
    }

    private int under(float x, float y) {
        for (int i = 0; i < hit.length; i++) {
            if (i != EMPTY && hit[i].contains(x, y)) return i;
        }
        return EMPTY;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX() - shiftX, y = event.getY() - shiftY;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (dimmed || away()) { // the first touch only wakes the screen
                    wake();
                    pressed = NOTHING;
                    return true;
                }
                wake();
                pressed = under(x, y);
                if ((pressed == DESK || pressed == PLAYSEAT) && !available(pressed)) pressed = NOTHING;
                if (pressed == RECORD && (!live() || recState.equals("unavailable")
                        || recState.equals("starting"))) pressed = NOTHING;
                pressedAt = SystemClock.elapsedRealtime();
                break;
            case MotionEvent.ACTION_MOVE:
                touchedAt = SystemClock.elapsedRealtime();
                if (pressed >= 0 && pressed != EMPTY && !hit[pressed].contains(x, y)) pressed = NOTHING;
                break;
            case MotionEvent.ACTION_UP:
                if (pressed == GAMES) actions.showGames();
                else if (pressed == ASSISTANT) actions.openAssistant();
                else if (pressed == HANDS) actions.toggleHands(); // switching off works without the PC too
                else if (pressed == RECENTER && live()) actions.recenterHands();
                else if (pressed == FREEZE && live()) actions.freezeHands(!frozen);
                // Starting is a tap; stopping needs the hold handled in finishHold().
                else if (pressed == RECORD && live() && (recState.equals("idle") || recState.equals("closed"))) {
                    actions.record(true);
                }
                pressed = NOTHING;
                break;
            case MotionEvent.ACTION_CANCEL:
                pressed = NOTHING;
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void finishHold() {
        boolean holds = pressed == DESK || pressed == PLAYSEAT || pressed == EMPTY
                || (pressed == RECORD && recording());
        if (!holds) return;
        long held = SystemClock.elapsedRealtime() - pressedAt;
        if (held < (pressed == EMPTY ? ADDRESS_HOLD_MS : HOLD_MS)) return;
        int done = pressed;
        pressed = NOTHING;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (done == EMPTY) actions.changeAddress();
        else if (done == RECORD) actions.record(false);
        else if (available(done)) actions.show(TARGETS[done]);
    }

    private float held() {
        return Math.min(1f, (SystemClock.elapsedRealtime() - pressedAt) / (float) HOLD_MS);
    }

    private float text(Canvas c, String value, float x, float y, float size, int colour, Typeface face,
            Paint.Align align, float maxWidth) {
        return Theme.text(c, paint, value, x, y, size, colour, face, align, maxWidth, 0f);
    }

    private void label(Canvas c, String value, float x, float y, int colour) {
        Theme.text(c, paint, value, x, y, getHeight() * 0.026f, colour, Theme.medium, Paint.Align.LEFT,
                getWidth() * 0.3f, 0.16f);
    }

    private void fill(Canvas c, RectF r, float radius, int colour) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colour);
        c.drawRoundRect(r, radius, radius, paint);
    }

    private void stroke(float width, int colour) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(colour);
    }

    @Override protected void onDraw(Canvas c) {
        finishHold();
        long now = SystemClock.elapsedRealtime();
        float step = lastFrame == 0 ? 1f : Math.min(1f, (now - lastFrame) / 120f);
        lastFrame = now;
        if (!dimmed && now - touchedAt > DIM_AFTER_MS) {
            dimmed = true;
            actions.dim(true);
        }
        float w = getWidth(), h = getHeight();
        c.drawColor(Theme.BLACK);
        if (away()) {
            drawAway(c, w, h, now);
            postInvalidateDelayed(1000);
            return;
        }
        // Everything moves a few pixels each minute, so that nothing burns into the screen.
        long turn = now / SHIFT_EVERY_MS;
        shiftX = h * 0.006f * ((turn % 3) - 1);
        shiftY = h * 0.006f * ((turn / 3 % 3) - 1);
        c.save();
        c.translate(shiftX, shiftY);
        drawHeader(c, w, h);
        drawAssistant(c, w, h);
        drawStats(c, w, h);
        drawSetups(c, w, h, step);
        drawRecord(c, w, h, now);
        drawHands(c, w, h, step);
        drawTicker(c, w, h, now);
        if (!error.isEmpty()) {
            text(c, error, w * 0.5f, h * 0.755f, h * 0.03f, Theme.AMBER, Theme.medium, Paint.Align.CENTER, w * 0.9f);
        }
        c.restore();
        if (dimmed) postInvalidateDelayed(100);
        else if (pressed >= 0 || ticker.length() > 0 || recording()) postInvalidateOnAnimation();
        else postInvalidateDelayed(100);
    }

    private static String format(String pattern) {
        return new SimpleDateFormat(pattern, Locale.US).format(new Date());
    }

    private void drawAway(Canvas c, float w, float h, long now) {
        float x = w * 0.5f + w * 0.2f * (float) Math.sin(now / 97000.0);
        float y = h * 0.52f + h * 0.18f * (float) Math.sin(now / 71000.0);
        text(c, format("HH:mm"), x, y, h * 0.24f, Theme.DIM, Theme.light, Paint.Align.CENTER, w * 0.6f);
        text(c, "waiting for the PC", x, y + h * 0.09f, h * 0.032f, Theme.DIM, Theme.medium,
                Paint.Align.CENTER, w * 0.6f);
    }

    private void drawHeader(Canvas c, float w, float h) {
        float base = h * 0.092f;
        float used = text(c, format("HH:mm"), w * 0.04f, base, h * 0.072f, Theme.WHITE, Theme.light,
                Paint.Align.LEFT, w * 0.2f);
        float x = w * 0.04f + used + w * 0.012f;
        used = text(c, format("EEE d MMM"), x, base, h * 0.03f, Theme.MUTED, Theme.medium, Paint.Align.LEFT, w * 0.2f);
        x += used + w * 0.025f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(live() ? Theme.GREEN : Theme.AMBER);
        c.drawCircle(x, base - h * 0.011f, h * 0.008f, paint);
        text(c, live() ? "PC" : "Waiting for the PC  \u00B7  hold an empty spot to change the address",
                x + w * 0.01f, base, h * 0.03f, live() ? Theme.MUTED : Theme.AMBER, Theme.medium,
                Paint.Align.LEFT, w * 0.4f);

        box.set(w * 0.835f, h * 0.032f, w * 0.96f, h * 0.112f);
        hit[GAMES].set(box.left - w * 0.01f, 0, w, h * 0.125f);
        fill(c, box, box.height() / 2, pressed == GAMES ? Theme.LINE : Theme.SURFACE);
        // A little cartridge.
        float ix = box.left + h * 0.038f, iy = box.centerY(), s = h * 0.018f;
        stroke(h * 0.004f, live() ? Theme.ACCENT : Theme.DIM);
        path.reset();
        path.moveTo(ix - s * 0.8f, iy - s);
        path.lineTo(ix + s * 0.35f, iy - s);
        path.lineTo(ix + s * 0.8f, iy - s * 0.55f);
        path.lineTo(ix + s * 0.8f, iy + s);
        path.lineTo(ix - s * 0.8f, iy + s);
        path.close();
        c.drawPath(path, paint);
        c.drawLine(ix - s * 0.35f, iy + s * 0.45f, ix + s * 0.35f, iy + s * 0.45f, paint);
        Theme.text(c, paint, "GAMES", box.centerX() + h * 0.022f, box.centerY() + h * 0.011f, h * 0.031f,
                live() ? Theme.WHITE : Theme.DIM, Theme.medium, Paint.Align.CENTER, box.width() * 0.6f, 0.14f);
    }

    private void drawAssistant(Canvas c, float w, float h) {
        box.set(w * 0.665f, h * 0.032f, w * 0.82f, h * 0.112f);
        hit[ASSISTANT].set(box.left - w * 0.005f, 0, box.right + w * 0.005f, h * 0.125f);
        fill(c, box, box.height() / 2, pressed == ASSISTANT ? Theme.LINE : Theme.SURFACE);
        // A four-pointed spark.
        float x = box.left + h * 0.042f, y = box.centerY(), s = h * 0.021f, t = s * 0.22f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(live() ? Theme.ACCENT : Theme.DIM);
        path.reset();
        path.moveTo(x, y - s);
        path.lineTo(x + t, y - t);
        path.lineTo(x + s, y);
        path.lineTo(x + t, y + t);
        path.lineTo(x, y + s);
        path.lineTo(x - t, y + t);
        path.lineTo(x - s, y);
        path.lineTo(x - t, y - t);
        path.close();
        c.drawPath(path, paint);
        Theme.text(c, paint, "ASSISTANT", box.centerX() + h * 0.022f, box.centerY() + h * 0.011f, h * 0.031f,
                live() ? Theme.WHITE : Theme.DIM, Theme.medium, Paint.Align.CENTER, box.width() * 0.66f, 0.14f);
    }

    private double value(String key) {
        return stats == null ? Double.NaN : stats.optDouble(key);
    }

    private void drawStats(Canvas c, float w, float h) {
        boolean fresh = live() && stats != null && SystemClock.elapsedRealtime() - statsAt < STALE_MS;
        float each = w * 0.92f / STATS.length;
        for (int i = 0; i < STATS.length; i++) {
            float left = w * 0.04f + each * i, right = left + each - w * 0.028f;
            double now = value(STATS[i]);
            double total = i == 3 ? value("ramTotal") : i == 4 ? value("vramTotal") : 100;
            int tint = Theme.ACCENT;
            if (i == 2 && now >= 83) tint = Theme.RED;
            else if (i == 2 && now >= 73) tint = Theme.AMBER;
            else if (i >= 3 && now / total > 0.9) tint = Theme.AMBER;
            if (!fresh) tint = Theme.DIM;
            label(c, STAT_NAMES[i], left, h * 0.185f, Theme.MUTED);
            String number = Double.isNaN(now) ? "--" : String.format(Locale.US, i >= 3 ? "%.1f" : "%.0f", now);
            float used = text(c, number, left, h * 0.3f, h * 0.115f, fresh ? Theme.WHITE : Theme.DIM,
                    Theme.light, Paint.Align.LEFT, each * 0.6f);
            String unit = i < 2 ? "%" : i == 2 ? "\u00B0C"
                    : Double.isNaN(total) ? "GB" : String.format(Locale.US, "/ %.0f GB", total);
            text(c, unit, left + used + h * 0.008f, h * 0.3f, h * 0.035f, Theme.MUTED, Theme.medium,
                    Paint.Align.LEFT, each * 0.35f);
            if (i < 3) sparkline(c, history[i], left, right, h * 0.33f, h * 0.4f, tint, h);
            else {
                box.set(left, h * 0.362f, right, h * 0.372f);
                fill(c, box, h * 0.005f, Theme.LINE);
                double part = Double.isNaN(now / total) ? 0 : Math.max(0, Math.min(1, now / total));
                box.right = left + (right - left) * (float) part;
                if (part > 0) fill(c, box, h * 0.005f, tint);
            }
        }
    }

    /** The last minute of one reading, on a scale of 0 to 100. */
    private void sparkline(Canvas c, float[] values, float left, float right, float top, float bottom,
            int tint, float h) {
        path.reset();
        boolean started = false;
        float x = right, y = bottom;
        for (int i = HISTORY - samples; i < HISTORY; i++) {
            if (Float.isNaN(values[i])) {
                started = false;
                continue;
            }
            x = right - (right - left) * (HISTORY - 1 - i) / (HISTORY - 1);
            y = bottom - (bottom - top) * Math.max(0f, Math.min(100f, values[i])) / 100f;
            if (started) path.lineTo(x, y);
            else path.moveTo(x, y);
            started = true;
        }
        stroke(h * 0.002f, Theme.LINE);
        c.drawLine(left, bottom, right, bottom, paint);
        if (samples == 0) return;
        stroke(h * 0.0045f, tint);
        c.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        if (started) c.drawCircle(x, y, h * 0.007f, paint);
    }

    private void drawSetups(Canvas c, float w, float h, float step) {
        RectF track = new RectF(w * 0.04f, h * 0.47f, w * 0.615f, h * 0.71f);
        fill(c, track, h * 0.045f, Theme.SURFACE);
        float half = track.width() / 2, gap = h * 0.012f;
        int current = !live() ? -1 : active.equals("desk") ? 0 : active.equals("playseat") ? 1 : -1;
        if (current >= 0) {
            highlight = highlight < 0 ? current : highlight + (current - highlight) * step;
            box.set(track.left + half * highlight + gap, track.top + gap,
                    track.left + half * (highlight + 1) - gap, track.bottom - gap);
            fill(c, box, h * 0.035f, Theme.alpha(Theme.ACCENT, 0.13f));
            stroke(h * 0.003f, Theme.alpha(Theme.ACCENT, 0.7f));
            c.drawRoundRect(box, h * 0.035f, h * 0.035f, paint);
        }
        for (int i = 0; i < 2; i++) {
            hit[i].set(track.left + half * i, track.top, track.left + half * (i + 1), track.bottom);
            boolean on = i == current;
            if (pressed == i) { // fills from the bottom while held
                box.set(hit[i].left + gap, hit[i].bottom - gap - (hit[i].height() - 2 * gap) * held(),
                        hit[i].right - gap, hit[i].bottom - gap);
                fill(c, box, h * 0.02f, Theme.alpha(Theme.WHITE, 0.16f));
            }
            int colour = on ? Theme.ACCENT : available(i) ? Theme.WHITE : Theme.DIM;
            float cx = hit[i].left + half * 0.24f, cy = hit[i].centerY();
            icon(c, i, cx, cy, h * 0.045f, colour);
            float tx = cx + h * 0.085f, room = hit[i].right - tx - w * 0.01f;
            text(c, LABELS[i], tx, cy + h * 0.008f, h * 0.068f, on || available(i) ? Theme.WHITE : Theme.DIM,
                    Theme.light, Paint.Align.LEFT, room);
            text(c, on ? "active" : busy ? "switching\u2026" : "hold to switch", tx, cy + h * 0.052f,
                    h * 0.028f, on ? Theme.ACCENT : Theme.MUTED, Theme.medium, Paint.Align.LEFT, room);
        }
    }

    private void icon(Canvas c, int which, float x, float y, float s, int colour) {
        stroke(s * 0.11f, colour);
        if (which == 0) { // monitor
            box.set(x - s, y - s * 0.75f, x + s, y + s * 0.45f);
            c.drawRoundRect(box, s * 0.14f, s * 0.14f, paint);
            c.drawLine(x, y + s * 0.45f, x, y + s * 0.8f, paint);
            c.drawLine(x - s * 0.45f, y + s * 0.82f, x + s * 0.45f, y + s * 0.82f, paint);
        } else { // steering wheel
            c.drawCircle(x, y, s * 0.92f, paint);
            c.drawCircle(x, y, s * 0.24f, paint);
            c.drawLine(x - s * 0.9f, y - s * 0.05f, x - s * 0.24f, y, paint);
            c.drawLine(x + s * 0.24f, y, x + s * 0.9f, y - s * 0.05f, paint);
            c.drawLine(x, y + s * 0.24f, x, y + s * 0.9f, paint);
        }
    }

    private void drawRecord(Canvas c, float w, float h, long now) {
        RectF area = hit[RECORD];
        area.set(w * 0.635f, h * 0.47f, w * 0.96f, h * 0.71f);
        fill(c, area, h * 0.045f, Theme.SURFACE);
        boolean known = live() && !recState.equals("unavailable");
        boolean running = known && recording(), paused = recState.equals("paused");
        float cx = area.left + h * 0.12f, cy = area.centerY(), r = h * 0.065f;
        if (running && !paused) { // a slow pulse
            float pulse = (now % 1600) / 1600f;
            stroke(h * 0.004f, Theme.alpha(Theme.RED, 0.6f * (1 - pulse)));
            c.drawCircle(cx, cy, r + h * 0.035f * pulse, paint);
        }
        stroke(h * 0.005f, running ? Theme.RED : known ? Theme.MUTED : Theme.DIM);
        c.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(known ? paused ? Theme.AMBER : Theme.RED : Theme.DIM);
        if (running) { // a square: stop
            float s = r * 0.36f;
            box.set(cx - s, cy - s, cx + s, cy + s);
            c.drawRoundRect(box, s * 0.3f, s * 0.3f, paint);
        } else {
            c.drawCircle(cx, cy, r * 0.55f, paint);
        }
        if (pressed == RECORD && recording()) {
            stroke(h * 0.01f, Theme.WHITE);
            box.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(box, -90, 360 * held(), false, paint);
        }
        float tx = cx + r + h * 0.05f, room = area.right - tx - h * 0.025f;
        String big, small;
        if (!known) {
            big = "Record";
            small = live() ? recDetail : "unavailable";
        } else if (running) {
            big = String.format(Locale.US, "%d:%02d:%02d", recSeconds / 3600, recSeconds / 60 % 60, recSeconds % 60);
            small = paused ? "paused \u00B7 hold to stop" : "recording \u00B7 hold to stop";
        } else {
            big = "Record";
            small = recState.equals("starting") ? "starting OBS\u2026" : recState.equals("closed") ? "tap \u00B7 opens OBS"
                    : "tap to start";
        }
        text(c, big, tx, cy + h * 0.008f, h * 0.068f, known ? Theme.WHITE : Theme.DIM, Theme.light,
                Paint.Align.LEFT, room);
        text(c, small, tx, cy + h * 0.052f, h * 0.028f, running ? Theme.RED : Theme.MUTED, Theme.medium,
                Paint.Align.LEFT, room);
    }

    private void drawHands(Canvas c, float w, float h, float step) {
        float top = h * 0.785f, bottom = h * 0.875f, mid = (top + bottom) / 2;
        hit[HANDS].set(w * 0.04f, top, w * 0.615f, bottom);
        switchOn += ((tracking ? 1f : 0f) - switchOn) * step;
        box.set(w * 0.04f, mid - h * 0.026f, w * 0.04f + h * 0.1f, mid + h * 0.026f);
        fill(c, box, h * 0.026f, tracking ? Theme.alpha(Theme.ACCENT, 0.35f) : Theme.LINE);
        paint.setColor(tracking ? Theme.ACCENT : Theme.MUTED);
        c.drawCircle(box.left + h * 0.026f + (box.width() - h * 0.052f) * switchOn, mid, h * 0.02f, paint);
        float x = box.right + h * 0.03f;
        float used = text(c, "Hands", x, mid + h * 0.016f, h * 0.048f, Theme.WHITE, Theme.light,
                Paint.Align.LEFT, w * 0.1f);
        String target = handTarget.equals("local") ? "other apps" : "nowhere";
        text(c, tracking ? trackingStatus + "  \u2192  " + target : "camera off", x + used + h * 0.03f,
                mid + h * 0.012f, h * 0.03f, Theme.MUTED, Theme.medium, Paint.Align.LEFT,
                hit[HANDS].right - x - used - h * 0.04f);
        chip(c, RECENTER, "Recenter", w * 0.635f, w * 0.79f, top, bottom, live() ? Theme.WHITE : Theme.DIM, false);
        chip(c, FREEZE, frozen ? "Frozen" : "Freeze", w * 0.805f, w * 0.96f, top, bottom,
                frozen ? Theme.AMBER : live() ? Theme.WHITE : Theme.DIM, frozen);
    }

    private void chip(Canvas c, int which, String words, float left, float right, float top, float bottom,
            int colour, boolean lit) {
        RectF r = hit[which];
        r.set(left, top, right, bottom);
        float radius = r.height() / 2;
        fill(c, r, radius, lit ? Theme.alpha(Theme.AMBER, 0.16f) : pressed == which ? Theme.LINE : Theme.SURFACE);
        text(c, words, r.centerX(), r.centerY() + getHeight() * 0.014f, getHeight() * 0.038f, colour,
                Theme.medium, Paint.Align.CENTER, r.width() * 0.85f);
    }

    private static String age(long seconds) {
        if (seconds < 3600) return seconds / 60 + "m";
        return seconds < 86400 ? seconds / 3600 + "h" : seconds / 86400 + "d";
    }

    private void drawTicker(Canvas c, float w, float h, long now) {
        stroke(h * 0.0018f, Theme.LINE);
        c.drawLine(w * 0.04f, h * 0.91f, w * 0.96f, h * 0.91f, paint);
        float base = h * 0.968f, size = h * 0.038f;
        int count = ticker.length();
        if (count == 0) {
            text(c, "No market data yet", w / 2, base, h * 0.03f, Theme.DIM, Theme.medium, Paint.Align.CENTER, w);
            return;
        }
        long since = (now - tickerAt) / 1000;
        String[] names = new String[count], prices = new String[count], changes = new String[count];
        float[][] widths = new float[count][3];
        int[] colours = new int[count];
        boolean[] up = new boolean[count], arrow = new boolean[count];
        float total = 0, gap = h * 0.11f, space = h * 0.018f, mark = h * 0.03f;
        for (int i = 0; i < count; i++) {
            JSONObject item = ticker.optJSONObject(i);
            if (item == null) item = new JSONObject();
            double price = item.optDouble("price", 0), change = item.optDouble("change");
            boolean stale = !live() || item.optLong("fetched") + since > 180;
            long old = item.optLong("age") + since;
            names[i] = item.optString("name");
            prices[i] = String.format(Locale.US, price < 10 ? "%,.4f" : "%,.2f", price);
            changes[i] = (Double.isNaN(change) ? "" : String.format(Locale.US, "%.2f%%", Math.abs(change)))
                    // Show the age of a quote once it is more than 20 minutes old.
                    + (stale ? "  stale" : old > 1200 ? "  (" + age(old) + " old)" : "");
            arrow[i] = !stale && !Double.isNaN(change);
            up[i] = !(change < 0);
            colours[i] = !arrow[i] ? Theme.MUTED : up[i] ? Theme.GREEN : Theme.RED;
            paint.setTextSize(size);
            paint.setTypeface(Theme.medium);
            widths[i][0] = paint.measureText(names[i]);
            widths[i][2] = paint.measureText(changes[i]);
            paint.setTypeface(Theme.light);
            widths[i][1] = paint.measureText(prices[i]);
            total += widths[i][0] + widths[i][1] + widths[i][2] + mark + 3 * space + gap;
        }
        float x = -((now * h * 0.00007f) % total);
        while (x < w) {
            for (int i = 0; i < count; i++) {
                text(c, names[i], x, base, size, Theme.MUTED, Theme.medium, Paint.Align.LEFT, w);
                x += widths[i][0] + space;
                text(c, prices[i], x, base, size, Theme.WHITE, Theme.light, Paint.Align.LEFT, w);
                x += widths[i][1] + space;
                if (arrow[i]) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(colours[i]);
                    float ay = base - size * 0.33f, a = h * 0.008f, tip = up[i] ? -a : a;
                    path.reset();
                    path.moveTo(x, ay - tip);
                    path.lineTo(x + 2 * a, ay - tip);
                    path.lineTo(x + a, ay + tip);
                    path.close();
                    c.drawPath(path, paint);
                }
                x += mark;
                text(c, changes[i], x, base, size, colours[i], Theme.medium, Paint.Align.LEFT, w);
                x += widths[i][2] + space + gap;
            }
        }
    }
}
