package com.deckforge.deck;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/** The full-screen card screens: waiting for a card, counting down, linked, and replace. */
final class SheetView extends View {
    interface Choice {
        /** The button on the right ("Replace" or "OK") or on the left ("Cancel"). */
        void chosen(boolean yes);
    }

    static final int WAIT = 0, COUNTDOWN = 1, DONE = 2, ASK = 3;
    private static final long COUNT_MS = 3000;

    private final int kind;
    private final String title, detail;
    private final Choice choice;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF(), no = new RectF(), yes = new RectF();
    private final long shownAt = SystemClock.elapsedRealtime();

    SheetView(Context context, int kind, String title, String detail, Choice choice) {
        super(context);
        this.kind = kind;
        this.title = title;
        this.detail = detail;
        this.choice = choice;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_UP) {
            if (no.contains(event.getX(), event.getY())) choice.chosen(false);
            else if (yes.contains(event.getX(), event.getY())) choice.chosen(true);
        }
        return true;
    }

    private void stroke(float width, int colour) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setColor(colour);
    }

    /** A game cartridge with a contactless mark. */
    private void card(Canvas c, float x, float y, float s, int colour) {
        stroke(s * 0.045f, colour);
        path.reset();
        path.moveTo(x - s * 0.62f, y - s * 0.85f);
        path.lineTo(x + s * 0.35f, y - s * 0.85f);
        path.lineTo(x + s * 0.62f, y - s * 0.58f);
        path.lineTo(x + s * 0.62f, y + s * 0.85f);
        path.lineTo(x - s * 0.62f, y + s * 0.85f);
        path.close();
        c.drawPath(path, paint);
        for (int i = 1; i <= 3; i++) {
            float r = s * 0.13f * i;
            box.set(x - s * 0.2f - r, y - r, x - s * 0.2f + r, y + r);
            c.drawArc(box, -45, 90, false, paint);
        }
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        long age = SystemClock.elapsedRealtime() - shownAt;
        float in = Math.min(1f, age / 280f);
        in = 1 - (1 - in) * (1 - in) * (1 - in); // ease out
        c.drawColor(Theme.alpha(Theme.BLACK, 0.95f));
        float cx = w * 0.27f, cy = h * 0.47f + h * 0.06f * (1 - in);
        float tx = w * 0.47f, room = w * 0.47f;

        if (kind == WAIT) {
            float pulse = (age % 1800) / 1800f;
            for (int i = 0; i < 3; i++) {
                float p = (pulse + i / 3f) % 1f;
                stroke(h * 0.004f, Theme.alpha(Theme.ACCENT, 0.5f * (1 - p)));
                c.drawCircle(cx, cy, h * (0.2f + 0.18f * p), paint);
            }
            card(c, cx, cy + h * 0.012f * (float) Math.sin(age / 450.0), h * 0.15f, Theme.WHITE);
        } else if (kind == COUNTDOWN) {
            float part = Math.min(1f, age / (float) COUNT_MS), r = h * 0.25f;
            stroke(h * 0.012f, Theme.LINE);
            c.drawCircle(cx, cy, r, paint);
            stroke(h * 0.012f, Theme.ACCENT);
            box.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(box, -90, 360 * (1 - part), false, paint);
            int left = Math.max(1, (int) Math.ceil((COUNT_MS - age) / 1000.0));
            float beat = 1f + 0.12f * Math.max(0f, 1f - (age % 1000) / 250f);
            Theme.text(c, paint, String.valueOf(left), cx, cy + h * 0.09f, h * 0.25f * beat, Theme.WHITE,
                    Theme.light, Paint.Align.CENTER, r * 2, 0f);
        } else if (kind == DONE) {
            float draw = Math.min(1f, Math.max(0f, (age - 120) / 420f)), r = h * 0.2f;
            stroke(h * 0.008f, Theme.ACCENT);
            box.set(cx - r, cy - r, cx + r, cy + r);
            c.drawArc(box, -90, 360 * Math.min(1f, age / 450f), false, paint);
            stroke(h * 0.022f, Theme.ACCENT);
            float first = Math.min(1f, draw * 2.5f), second = Math.max(0f, (draw - 0.4f) / 0.6f);
            float ax = cx - r * 0.45f, ay = cy, bx = cx - r * 0.12f, by = cy + r * 0.32f;
            if (first > 0) c.drawLine(ax, ay, ax + (bx - ax) * first, ay + (by - ay) * first, paint);
            if (second > 0) c.drawLine(bx, by, bx + r * 0.6f * second, by - r * 0.64f * second, paint);
        } else {
            card(c, cx, cy, h * 0.2f, Theme.AMBER);
        }

        String heading = kind == COUNTDOWN ? "LAUNCHING" : kind == WAIT ? "LINK A CARD"
                : kind == DONE ? "CARD LINKED" : "REPLACE CARD";
        Theme.text(c, paint, heading, tx, h * 0.31f, h * 0.032f, kind == ASK ? Theme.AMBER : Theme.ACCENT,
                Theme.medium, Paint.Align.LEFT, room, 0.2f);
        Theme.text(c, paint, title, tx, h * 0.45f, h * 0.11f, Theme.alpha(Theme.WHITE, in), Theme.light,
                Paint.Align.LEFT, room, 0f);
        Theme.text(c, paint, detail, tx, h * 0.55f, h * 0.042f, Theme.MUTED, Theme.medium, Paint.Align.LEFT,
                room, 0f);

        no.setEmpty();
        yes.setEmpty();
        if (kind == DONE) button(c, yes, "OK", tx, h, false);
        else button(c, no, "Cancel", tx, h, false);
        if (kind == ASK) button(c, yes, "Replace", tx + w * 0.18f, h, true);
        postInvalidateOnAnimation();
    }

    private void button(Canvas c, RectF r, String words, float left, float h, boolean strong) {
        r.set(left, h * 0.67f, left + getWidth() * 0.16f, h * 0.79f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(strong ? Theme.alpha(Theme.AMBER, 0.2f) : Theme.SURFACE);
        c.drawRoundRect(r, r.height() / 2, r.height() / 2, paint);
        Theme.text(c, paint, words, r.centerX(), r.centerY() + h * 0.016f, h * 0.045f,
                strong ? Theme.AMBER : Theme.WHITE, Theme.medium, Paint.Align.CENTER, r.width() * 0.8f, 0f);
    }
}
