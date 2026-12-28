package com.deckforge.deck;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** The deck screen: PC readings, setups, recording and a scrolling market ticker. */
final class DeckView extends View {
    interface Actions {
        void show(String target);
        void record(boolean start);
        void toggleHands();
        void recenterHands();
        void freezeHands(boolean on);
        void changeAddress();
    }

    private static final long HOLD_MS = 2000, ADDRESS_HOLD_MS = 1000, STALE_MS = 3500;
    private static final int BACKGROUND = 0xFF080A0F, CARD = 0xFF141821, WHITE = 0xFFF3F5F9,
            MUTED = 0xFF8D97AA, DIM = 0xFF4A5264, GREEN = 0xFF2FD67B, AMBER = 0xFFFFB020, BLUE = 0xFF3D8BFF,
            RED = 0xFFFF3B47;
    private static final String[] TARGETS = {"desk", "playseat"};
    private static final String[] LABELS = {"DESK", "PLAYSEAT"};

    private final Actions actions;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF[] buttons = {new RectF(), new RectF()};

    private final RectF recordButton = new RectF();

    private final RectF[] handButtons = {new RectF(), new RectF(), new RectF()};
    private boolean tracking, frozen;
    private String trackingStatus = "", handTarget = "";

    private String active = "other", error = "";
    private String recState = "unavailable", recDetail = "";
    private int recSeconds;
    private JSONObject stats;
    private long statsAt, tickerAt;
    private JSONArray ticker = new JSONArray();
    private boolean connected, busy;
    private long receivedAt, pressedAt;
    private int pressed = -1; // 0 or 1: a setup; 2: elsewhere; 3: record; 4-6: hands; -1: nothing

    DeckView(Context context, Actions actions) {
        super(context);
        this.actions = actions;
        paint.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        paint.setTextAlign(Paint.Align.CENTER);
    }

    void setConnected(boolean now) {
        connected = now;
        if (!now) pressed = -1;
        invalidate();
    }

    void setState(String activeNow, boolean busyNow, String errorNow) {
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

    private boolean recording() {
        return recState.equals("active") || recState.equals("paused");
    }

    private boolean live() {
        return connected && SystemClock.elapsedRealtime() - receivedAt < STALE_MS;
    }

    private boolean available(int i) {
        return live() && !busy && !TARGETS[i].equals(active);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pressed = buttons[0].contains(x, y) ? 0 : buttons[1].contains(x, y) ? 1
                        : recordButton.contains(x, y) ? 3 : 2;
                for (int i = 0; i < 3; i++) {
                    if (handButtons[i].contains(x, y)) pressed = 4 + i;
                }
                if (pressed < 2 && !available(pressed)) pressed = -1;
                if (pressed == 3 && (!live() || recState.equals("unavailable")
                        || recState.equals("starting"))) pressed = -1;
                pressedAt = SystemClock.elapsedRealtime();
                break;
            case MotionEvent.ACTION_MOVE:
                if (pressed >= 0 && pressed < 2 && !buttons[pressed].contains(x, y)) pressed = -1;
                if (pressed == 3 && !recordButton.contains(x, y)) pressed = -1;
                break;
            case MotionEvent.ACTION_UP:
                if (pressed >= 4 && handButtons[pressed - 4].contains(x, y)) {
                    if (pressed == 4) actions.toggleHands(); // switching off works without the PC too
                    else if (pressed == 5 && live()) actions.recenterHands();
                    else if (pressed == 6 && live()) actions.freezeHands(!frozen);
                }
                // Starting is a tap; stopping needs the hold handled in finishHold().
                if (pressed == 3 && live() && (recState.equals("idle") || recState.equals("closed"))) {
                    actions.record(true);
                }
                pressed = -1;
                break;
            case MotionEvent.ACTION_CANCEL:
                pressed = -1;
                break;
            default:
                break;
        }
        invalidate();
        return true;
    }

    private void finishHold() {
        if (pressed < 0 || pressed >= 4 || (pressed == 3 && !recording())) return;
        long held = SystemClock.elapsedRealtime() - pressedAt;
        if (held < (pressed == 2 ? ADDRESS_HOLD_MS : HOLD_MS)) return;
        int done = pressed;
        pressed = -1;
        if (done == 2) actions.changeAddress();
        else if (done == 3) actions.record(false);
        else if (available(done)) actions.show(TARGETS[done]);
    }

    private void text(Canvas c, String value, float x, float y, float size, int colour, float maxWidth) {
        paint.setTextSize(size);
        float width = paint.measureText(value);
        if (width > maxWidth) paint.setTextSize(size * maxWidth / width);
        paint.setColor(colour);
        c.drawText(value, x, y, paint);
    }

    @Override protected void onDraw(Canvas c) {
        finishHold();
        float w = getWidth(), h = getHeight();
        c.drawColor(BACKGROUND);
        text(c, live() ? "PC connected" : "Waiting for the PC...", w / 2, h * 0.075f, h * 0.045f,
                live() ? GREEN : AMBER, w * 0.9f);
        for (int i = 0; i < 2; i++) {
            RectF box = buttons[i];
            box.set(w * (0.04f + 0.47f * i), h * 0.28f, w * (0.49f + 0.47f * i), h * 0.53f);
            boolean current = live() && TARGETS[i].equals(active);
            paint.setColor(current ? BLUE : CARD);
            c.drawRoundRect(box, h * 0.04f, h * 0.04f, paint);
            if (pressed == i) {
                float part = Math.min(1f, (SystemClock.elapsedRealtime() - pressedAt) / (float) HOLD_MS);
                paint.setColor(WHITE);
                c.drawRect(box.left + h * 0.04f, box.bottom - h * 0.05f,
                        box.left + h * 0.04f + (box.width() - h * 0.08f) * part, box.bottom - h * 0.025f, paint);
            }
            int colour = current || available(i) ? WHITE : DIM;
            text(c, LABELS[i], box.centerX(), box.centerY(), h * 0.11f, colour, box.width() * 0.85f);
            text(c, current ? "active" : busy ? "switching..." : "hold to switch", box.centerX(),
                    box.centerY() + h * 0.09f, h * 0.045f, current ? WHITE : MUTED, box.width() * 0.85f);
        }
        drawRecord(c, w, h);
        drawHands(c, w, h);
        drawStats(c, w, h);
        drawTicker(c, w, h);
        if (!error.isEmpty()) text(c, error, w / 2, h * 0.825f, h * 0.035f, AMBER, w * 0.92f);
        text(c, "Hold an empty spot to change the PC address", w / 2, h * 0.975f, h * 0.03f, DIM, w * 0.9f);
        // Redraw while holding, and regularly so that stale data shows as stale.
        if (pressed >= 0 || ticker.length() > 0) postInvalidateOnAnimation();
        else postInvalidateDelayed(500);
    }

    private String number(String key, String format) {
        double value = stats == null ? Double.NaN : stats.optDouble(key);
        return Double.isNaN(value) ? "--" : String.format(Locale.US, format, value);
    }

    private void drawStats(Canvas c, float w, float h) {
        boolean fresh = live() && stats != null && SystemClock.elapsedRealtime() - statsAt < STALE_MS;
        String[] names = {"CPU", "GPU", "GPU TEMP", "RAM GB", "VRAM GB"};
        String[] values = {number("cpu", "%.0f%%"), number("gpu", "%.0f%%"), number("gpuTemp", "%.0f\u00B0C"),
                number("ramUsed", "%.1f") + " / " + number("ramTotal", "%.0f"),
                number("vramUsed", "%.1f") + " / " + number("vramTotal", "%.0f")};
        float each = w * 0.92f / names.length;
        for (int i = 0; i < names.length; i++) {
            float left = w * 0.04f + each * i;
            paint.setColor(CARD);
            c.drawRoundRect(new RectF(left + w * 0.004f, h * 0.105f, left + each - w * 0.004f, h * 0.265f),
                    h * 0.025f, h * 0.025f, paint);
            text(c, names[i], left + each / 2, h * 0.15f, h * 0.032f, MUTED, each * 0.9f);
            text(c, values[i], left + each / 2, h * 0.232f, h * 0.068f, fresh ? WHITE : DIM, each * 0.88f);
        }
    }

    private static String age(long seconds) {
        if (seconds < 3600) return seconds / 60 + "m";
        return seconds < 86400 ? seconds / 3600 + "h" : seconds / 86400 + "d";
    }

    private void drawTicker(Canvas c, float w, float h) {
        int count = ticker.length();
        if (count == 0) {
            text(c, "No market data yet", w / 2, h * 0.895f, h * 0.035f, DIM, w * 0.9f);
            return;
        }
        long since = (SystemClock.elapsedRealtime() - tickerAt) / 1000;
        String[] names = new String[count];
        String[] changes = new String[count];
        int[] colours = new int[count];
        float[] widths = new float[count];
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setTextSize(h * 0.05f);
        float total = 0, gap = h * 0.09f;
        for (int i = 0; i < count; i++) {
            JSONObject item = ticker.optJSONObject(i);
            if (item == null) item = new JSONObject();
            double price = item.optDouble("price", 0), change = item.optDouble("change");
            boolean stale = !live() || item.optLong("fetched") + since > 180;
            long old = item.optLong("age") + since;
            names[i] = item.optString("name") + "  "
                    + String.format(Locale.US, price < 10 ? "%,.4f" : "%,.2f", price) + "  ";
            changes[i] = (Double.isNaN(change) ? "" : String.format(Locale.US, "%+.2f%%", change))
                    // Show the age of a quote once it is more than 20 minutes old.
                    + (stale ? "  stale" : old > 1200 ? "  (" + age(old) + " old)" : "");
            colours[i] = stale || Double.isNaN(change) ? MUTED : change < 0 ? RED : GREEN;
            widths[i] = paint.measureText(names[i] + changes[i]) + gap;
            total += widths[i];
        }
        float x = -((SystemClock.elapsedRealtime() * h * 0.00009f) % total);
        while (x < w) {
            for (int i = 0; i < count; i++) {
                paint.setColor(WHITE);
                c.drawText(names[i], x, h * 0.895f, paint);
                paint.setColor(colours[i]);
                c.drawText(changes[i], x + paint.measureText(names[i]), h * 0.895f, paint);
                x += widths[i];
            }
        }
        paint.setTextAlign(Paint.Align.CENTER);
    }

    private void drawHands(Canvas c, float w, float h) {
        String target = handTarget.equals("local") ? "other apps" : "nowhere";
        String[] labels = {
            tracking ? "HANDS ON  " + trackingStatus + "  \u2192 " + target : "HANDS OFF  (tap for camera)",
            "RECENTER", frozen ? "FROZEN" : "FREEZE"};
        float[] left = {0.04f, 0.575f, 0.775f}, right = {0.56f, 0.76f, 0.96f};
        for (int i = 0; i < 3; i++) {
            RectF box = handButtons[i];
            box.set(w * left[i], h * 0.69f, w * right[i], h * 0.79f);
            paint.setColor(i == 0 && tracking ? BLUE : i == 2 && frozen ? RED : CARD);
            c.drawRoundRect(box, h * 0.03f, h * 0.03f, paint);
            text(c, labels[i], box.centerX(), box.centerY() + h * 0.015f, h * 0.042f,
                    i == 0 || live() ? WHITE : DIM, box.width() * 0.92f);
        }
    }

    private void drawRecord(Canvas c, float w, float h) {
        recordButton.set(w * 0.04f, h * 0.555f, w * 0.96f, h * 0.67f);
        boolean known = live() && !recState.equals("unavailable");
        paint.setColor(known && recording() ? RED : CARD);
        c.drawRoundRect(recordButton, h * 0.04f, h * 0.04f, paint);
        if (pressed == 3 && recording()) {
            float part = Math.min(1f, (SystemClock.elapsedRealtime() - pressedAt) / (float) HOLD_MS);
            paint.setColor(WHITE);
            c.drawRect(recordButton.left + h * 0.04f, recordButton.bottom - h * 0.028f,
                    recordButton.left + h * 0.04f + (recordButton.width() - h * 0.08f) * part,
                    recordButton.bottom - h * 0.015f, paint);
        }
        String label;
        if (!known) {
            label = live() ? recDetail : "Recording unavailable";
        } else if (recording()) {
            String time = String.format(java.util.Locale.US, "%d:%02d:%02d",
                    recSeconds / 3600, recSeconds / 60 % 60, recSeconds % 60);
            label = (recState.equals("paused") ? "PAUSED  " : "REC  ") + time + "  -  hold to stop";
        } else if (recState.equals("starting")) {
            label = "Starting OBS...";
        } else if (recState.equals("closed")) {
            label = "TAP TO RECORD  (opens OBS)";
        } else {
            label = "TAP TO RECORD";
        }
        text(c, label, recordButton.centerX(), recordButton.centerY() + h * 0.022f, h * 0.055f,
                known ? WHITE : MUTED, recordButton.width() * 0.9f);
    }
}
