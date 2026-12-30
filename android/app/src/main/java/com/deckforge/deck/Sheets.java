package com.deckforge.deck;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;

/** Full-screen windows for the card screens and the games grid. */
final class Sheets {
    interface Pick {
        void picked(JSONObject game);
    }

    private Sheets() {
    }

    static Dialog screen(Activity activity, View content) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        return dialog;
    }

    static void show(Dialog dialog) {
        Window window = dialog.getWindow();
        // Not focusable while appearing, so that the system bars stay hidden.
        window.setFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        window.setBackgroundDrawable(new ColorDrawable(0));
        dialog.show();
        window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        window.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
    }

    private static TextView words(Activity activity, String value, float sp, int colour, boolean strong) {
        TextView view = new TextView(activity);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(colour);
        view.setTypeface(strong ? Theme.medium : Theme.light);
        return view;
    }

    private static GradientDrawable rounded(int colour, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(colour);
        shape.setCornerRadius(radius);
        return shape;
    }

    static Dialog games(final Activity activity, final JSONArray games, final Pick pick) {
        final float dp = activity.getResources().getDisplayMetrics().density;
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(Theme.BLACK);
        page.setPadding((int) (32 * dp), (int) (16 * dp), (int) (32 * dp), 0);

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(words(activity, "Link a card to\u2026", 26, Theme.WHITE, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView close = words(activity, "Close", 16, Theme.WHITE, true);
        close.setPadding((int) (24 * dp), (int) (10 * dp), (int) (24 * dp), (int) (10 * dp));
        close.setBackground(rounded(Theme.SURFACE, 30 * dp));
        top.addView(close);
        page.addView(top);

        GridView grid = new GridView(activity);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing((int) (12 * dp));
        grid.setVerticalSpacing((int) (12 * dp));
        grid.setClipToPadding(false);
        grid.setPadding(0, (int) (16 * dp), 0, (int) (24 * dp));
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() {
                return games.length();
            }

            @Override public Object getItem(int position) {
                return games.optJSONObject(position);
            }

            @Override public long getItemId(int position) {
                return position;
            }

            @Override public View getView(int position, View reuse, ViewGroup parent) {
                JSONObject game = games.optJSONObject(position);
                boolean linked = game.optInt("cards") > 0;
                LinearLayout tile = new LinearLayout(activity);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setGravity(Gravity.BOTTOM);
                tile.setMinimumHeight((int) (84 * dp));
                tile.setPadding((int) (16 * dp), (int) (12 * dp), (int) (16 * dp), (int) (12 * dp));
                tile.setBackground(rounded(Theme.SURFACE, 16 * dp));
                TextView name = words(activity, game.optString("name"), 18, Theme.WHITE, false);
                name.setLines(2);
                tile.addView(name);
                tile.addView(words(activity, linked ? "\u25CF card linked" : "no card", 12,
                        linked ? Theme.ACCENT : Theme.DIM, true));
                return tile;
            }
        });
        page.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        final Dialog dialog = screen(activity, page);
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
            }
        });
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                pick.picked(games.optJSONObject(position));
            }
        });
        return dialog;
    }
}
