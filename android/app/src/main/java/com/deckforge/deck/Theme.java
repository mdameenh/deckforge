package com.deckforge.deck;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;

/** Colours, fonts and the few drawing helpers every screen shares. */
final class Theme {
    static final int BLACK = 0xFF000000, SURFACE = 0xFF0E1116, LINE = 0xFF232833, WHITE = 0xFFF2F4F8,
            MUTED = 0xFF7F899C, DIM = 0xFF434B5B, ACCENT = 0xFF5EE6C8, AMBER = 0xFFFFB454, RED = 0xFFFF4D5E,
            GREEN = 0xFF45D98A;
    static Typeface light = Typeface.create("sans-serif-light", Typeface.NORMAL);
    static Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    static void load(Context context) {
        try {
            light = Typeface.createFromAsset(context.getAssets(), "fonts/light.ttf");
            medium = Typeface.createFromAsset(context.getAssets(), "fonts/medium.ttf");
        } catch (RuntimeException e) {
            // the system fonts stay
        }
    }

    static int alpha(int colour, float amount) {
        int a = Math.round(255 * Math.max(0f, Math.min(1f, amount)));
        return (colour & 0x00FFFFFF) | (a << 24);
    }

    /** Draws text, shrunk if it is wider than maxWidth. Returns the width drawn. */
    static float text(Canvas c, Paint p, String value, float x, float y, float size, int colour,
            Typeface face, Paint.Align align, float maxWidth, float spacing) {
        p.setStyle(Paint.Style.FILL);
        p.setTypeface(face);
        p.setTextAlign(align);
        p.setLetterSpacing(spacing);
        p.setFontFeatureSettings("tnum"); // digits of equal width, so numbers do not jitter
        p.setTextSize(size);
        float width = p.measureText(value);
        if (width > maxWidth) {
            p.setTextSize(size * maxWidth / width);
            width = maxWidth;
        }
        p.setColor(colour);
        c.drawText(value, x, y, p);
        p.setLetterSpacing(0f);
        return width;
    }
}
