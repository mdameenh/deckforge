package com.deckforge.deck;

import android.app.Activity;
import android.app.Dialog;
import android.content.DialogInterface;
import android.nfc.NfcAdapter;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The games list, linking cards to games, and the countdown before a launch. All on the UI thread. */
final class Cards {
    interface Pc {
        boolean connected();
        void send(JSONObject command);
    }

    private static final long ANSWER_MS = 5000, REPEAT_MS = 5000;
    private static final long DONE_MS = 3000;

    private final Activity activity;
    private final Pc pc;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Dialog dialog;
    private int linking = -1; // app ID being linked, -1 when not linking
    private String linkingName = "", lastUid = "", countingUid;
    private boolean sent, counting;
    private long lastAt;

    private final Runnable noAnswer = new Runnable() {
        @Override public void run() {
            lastUid = "";
            stopWaiting();
            say("No answer from the PC");
        }
    };

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            String uid = countingUid;
            dismiss();
            ask("game.launch", uid, -1, false);
        }
    };

    Cards(Activity activity, Pc pc) {
        this.activity = activity;
        this.pc = pc;
    }

    void showGames() {
        dismiss();
        ask("games.list", null, -1, false);
    }

    /** A card was held to the phone. */
    void tapped(String uid) {
        if (counting) return;
        if (linking >= 0) {
            if (!sent) sent = ask("card.link", uid, linking, false);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        boolean repeat = uid.equals(lastUid) && now - lastAt < REPEAT_MS; // a card left on the phone
        lastUid = uid;
        lastAt = now;
        if (!repeat && dialog == null) ask("card.read", uid, -1, false);
    }

    private boolean ask(String type, String uid, int appid, boolean replace) {
        if (!pc.connected()) {
            say("The PC is not connected");
            return false;
        }
        JSONObject command = Link.command(type);
        try {
            if (uid != null) command.put("uid", uid);
            if (appid >= 0) command.put("appid", appid);
            if (replace) command.put("replace", true);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        handler.removeCallbacks(noAnswer);
        handler.postDelayed(noAnswer, ANSWER_MS);
        pc.send(command);
        return true;
    }

    /** The PC refused; its message is shown by the caller. */
    void refused() {
        handler.removeCallbacks(noAnswer);
        stopWaiting();
    }

    /** Lets the card be tapped again, or gives up on linking if no dialog is asking for it. */
    private void stopWaiting() {
        sent = false;
        if (dialog == null) linking = -1;
    }

    void onMessage(JSONObject m) {
        handler.removeCallbacks(noAnswer);
        switch (m.optString("type")) {
            case "games":
                list(m.optJSONArray("items"));
                break;
            case "card":
                if (linking >= 0 || counting || dialog != null) break;
                if (!m.optBoolean("known")) say("New card. Tap GAMES to link it to a game.");
                else if (!m.optBoolean("installed")) say(m.optString("name") + " is not installed");
                else countdown(m.optString("uid"), m.optString("name"));
                break;
            case "card.linked":
                if (linking < 0) break;
                dismiss();
                lastUid = m.optString("uid"); // so that the card just linked does not start the game
                lastAt = SystemClock.elapsedRealtime();
                sheet(SheetView.DONE, m.optString("name"), "Tap this card to start the game.", null);
                final Dialog done = dialog;
                handler.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (dialog == done) dismiss();
                    }
                }, DONE_MS);
                break;
            case "card.conflict":
                if (linking >= 0) confirmReplace(m);
                break;
            case "launched":
                say("Starting " + m.optString("name"));
                break;
            default:
                break;
        }
    }

    private void list(final JSONArray games) {
        dismiss();
        if (games == null || games.length() == 0) {
            say("No installed Steam games found");
            return;
        }
        show(Sheets.games(activity, games, new Sheets.Pick() {
            @Override public void picked(JSONObject game) {
                startLinking(game.optInt("appid"), game.optString("name"));
            }
        }));
    }

    private void startLinking(int appid, String name) {
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(activity);
        if (nfc == null || !nfc.isEnabled()) {
            say(nfc == null ? "This phone has no NFC" : "Turn NFC on in Android settings first");
            return;
        }
        dismiss();
        linking = appid;
        linkingName = name;
        sent = false;
        sheet(SheetView.WAIT, name, "Hold a card to the back of the phone.", null);
    }

    private void confirmReplace(final JSONObject m) {
        final int appid = linking;
        final String name = linkingName, uid = m.optString("uid");
        dismiss();
        linking = appid; // still linking while the question is open
        linkingName = name;
        sent = true; // ignore further taps until answered
        sheet(SheetView.ASK, name, "This card now starts " + m.optString("current") + ".", new Runnable() {
            @Override public void run() {
                linking = appid; // closing the question cleared it
                ask("card.link", uid, appid, true);
            }
        });
    }

    private void countdown(String uid, String name) {
        counting = true;
        countingUid = uid;
        sheet(SheetView.COUNTDOWN, name, "Lift the card. It starts by itself.", null);
        handler.postDelayed(tick, 3000);
    }

    /** yes: what the right-hand button does, after the screen has closed. */
    private void sheet(int kind, String title, String detail, final Runnable yes) {
        show(Sheets.screen(activity, new SheetView(activity, kind, title, detail, new SheetView.Choice() {
            @Override public void chosen(boolean agreed) {
                dismiss();
                if (agreed && yes != null) yes.run();
            }
        })));
    }

    private void show(final Dialog next) {
        dialog = next; // any dialog being replaced is no longer "the" dialog
        // Closing by button or back ends whatever the screen was for.
        next.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (dialog != next) return; // replaced by another one
                dialog = null;
                reset();
            }
        });
        Sheets.show(next);
    }

    private void reset() {
        handler.removeCallbacks(tick);
        counting = false;
        countingUid = null;
        linking = -1;
        sent = false;
    }

    /** Closes any dialog and stops any countdown. */
    void dismiss() {
        Dialog old = dialog;
        dialog = null;
        reset();
        if (old != null) old.dismiss();
    }

    void close() {
        handler.removeCallbacksAndMessages(null);
        dismiss();
    }

    private void say(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }
}
