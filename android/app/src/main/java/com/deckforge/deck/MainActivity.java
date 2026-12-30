package com.deckforge.deck;

import android.Manifest;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.nfc.NfcAdapter;
import android.nfc.Tag;
import android.os.Bundle;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.ComponentActivity;
import org.json.JSONException;
import org.json.JSONObject;

/** Connect screen and the deck. */
public final class MainActivity extends ComponentActivity {
    private SharedPreferences prefs;
    private Link link;
    private DeckView deck;
    private HandTracker tracker; // not null only while hand tracking is on
    private Cards cards;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("deckforge", MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override protected void onStart() {
        super.onStart();
        String address = prefs.getString("address", null);
        String token = prefs.getString("token", null);
        if (address != null && token != null) open(address, token, null);
        else showConnect(null);
    }

    @Override protected void onResume() {
        super.onResume();
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
        if (nfc == null) return;
        // Cards are only read while the deck is on screen. Only their factory ID is used.
        nfc.enableReaderMode(this, new NfcAdapter.ReaderCallback() {
            @Override public void onTagDiscovered(Tag tag) {
                final StringBuilder id = new StringBuilder();
                for (byte b : tag.getId()) id.append(String.format(java.util.Locale.US, "%02X", b & 0xFF));
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (deck != null) {
                            deck.wake();
                            deck.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        }
                        if (cards != null) cards.tapped(id.toString());
                    }
                });
            }
        }, NfcAdapter.FLAG_READER_NFC_A | NfcAdapter.FLAG_READER_NFC_B | NfcAdapter.FLAG_READER_NFC_F
                | NfcAdapter.FLAG_READER_NFC_V | NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK, null);
    }

    @Override protected void onPause() {
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(this);
        if (nfc != null) nfc.disableReaderMode(this);
        if (cards != null) cards.dismiss(); // nothing starts while the deck is not on screen
        super.onPause();
    }

    @Override protected void onStop() {
        close();
        super.onStop();
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }
    }

    private void startHands() {
        if (tracker != null || link == null || deck == null) return;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.CAMERA}, 1);
            return;
        }
        final Link to = link;
        final DeckView view = deck;
        final HandTracker[] mine = new HandTracker[1];
        mine[0] = new HandTracker(this, prefs.getBoolean("handsOnCpu", false), new HandTracker.Listener() {
            @Override public void onFrame(JSONObject message) {
                to.sendLatest(message);
            }

            @Override public void onStatus(final String status) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (tracker == mine[0]) view.setTracking(true, status);
                    }
                });
            }
        });
        tracker = mine[0];
        view.setTracking(true, "starting camera...");
        tracker.start();
    }

    private void stopHands() {
        if (tracker != null) tracker.stop();
        tracker = null;
        if (deck != null) deck.setTracking(false, "");
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startHands();
        else if (results.length > 0) Toast.makeText(this, "Camera permission denied", Toast.LENGTH_LONG).show();
    }

    private void close() {
        stopHands(); // tracking never restarts by itself
        deck = null;
        if (cards != null) cards.close();
        cards = null;
        if (link != null) link.stop();
        link = null;
    }

    private void showConnect(String problem) {
        close();
        Theme.load(this);
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE; // may be dimmed
        getWindow().setAttributes(window);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(48, 32, 48, 32);

        final TextView title = new TextView(this);
        title.setText(problem == null ? "Connect to your PC" : problem);
        title.setTextSize(26);
        title.setTypeface(Theme.light);
        form.addView(title);

        final EditText address = new EditText(this);
        address.setHint("PC address, for example 192.168.1.20");
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setText(prefs.getString("address", ""));
        form.addView(address);

        final EditText code = new EditText(this);
        code.setHint("6-digit code (first time only)");
        code.setInputType(InputType.TYPE_CLASS_NUMBER);
        form.addView(code);

        CheckBox cpu = new CheckBox(this);
        cpu.setText("Use CPU for hand tracking (if GPU misbehaves)");
        cpu.setChecked(prefs.getBoolean("handsOnCpu", false));
        cpu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.edit().putBoolean("handsOnCpu", ((CheckBox) v).isChecked()).apply();
            }
        });
        form.addView(cpu);

        Button connect = new Button(this);
        connect.setText("Connect");
        connect.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String a = address.getText().toString().trim();
                String c = code.getText().toString().trim();
                String saved = prefs.getString("token", null);
                if (a.isEmpty() || (c.isEmpty() ? saved == null : c.length() != 6)) {
                    title.setText("Enter the PC address and the 6-digit code");
                    return;
                }
                prefs.edit().putString("address", a).apply();
                if (!c.isEmpty()) prefs.edit().remove("token").apply();
                open(a, c.isEmpty() ? saved : null, c);
            }
        });
        form.addView(connect);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(form);
        scroll.setBackgroundColor(Theme.BLACK);
        setContentView(scroll);
    }

    private void open(String address, String token, String code) {
        close();
        final Link[] mine = new Link[1];
        final DeckView view = new DeckView(this, new DeckView.Actions() {
            @Override public void show(String target) {
                JSONObject command = Link.command("display.show");
                try {
                    command.put("target", target);
                } catch (JSONException e) {
                    throw new IllegalStateException(e);
                }
                mine[0].send(command);
            }

            @Override public void record(boolean start) {
                mine[0].send(Link.command(start ? "record.start" : "record.stop"));
            }

            @Override public void toggleHands() {
                if (tracker == null) startHands();
                else stopHands();
            }

            @Override public void recenterHands() {
                mine[0].send(Link.command("hands.recenter"));
            }

            @Override public void freezeHands(boolean on) {
                JSONObject command = Link.command("hands.freeze");
                try {
                    command.put("on", on);
                } catch (JSONException e) {
                    throw new IllegalStateException(e);
                }
                mine[0].send(command);
            }

            @Override public void showGames() {
                if (cards != null) cards.showGames();
            }

            @Override public void dim(boolean on) {
                WindowManager.LayoutParams window = getWindow().getAttributes();
                window.screenBrightness = on ? 0.04f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
                getWindow().setAttributes(window);
            }

            @Override public void openAssistant() {
                if (deck != null && deck.live()) mine[0].send(Link.command("assistant.open"));
                else Toast.makeText(MainActivity.this, "The PC is not connected", Toast.LENGTH_SHORT).show();
            }

            @Override public void changeAddress() {
                showConnect(null);
            }
        });
        Link.Listener listener = new Link.Listener() {
            // Calls arrive on a network thread; ignore those from a link that was replaced.
            private void onUi(final Runnable r) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (link == mine[0]) r.run();
                    }
                });
            }

            @Override public void onPaired(final String newToken) {
                onUi(new Runnable() {
                    @Override public void run() {
                        prefs.edit().putString("token", newToken).apply();
                    }
                });
            }

            @Override public void onConnected(final boolean connected) {
                onUi(new Runnable() {
                    @Override public void run() {
                        view.setConnected(connected);
                    }
                });
            }

            @Override public void onState(final JSONObject m) {
                onUi(new Runnable() {
                    @Override public void run() {
                        String type = m.optString("type");
                        if (type.equals("games") || type.startsWith("card") || type.equals("launched")) {
                            cards.onMessage(m);
                        } else if (type.equals("assistant")) {
                            Toast.makeText(MainActivity.this, m.optString("state").equals("open")
                                    ? "Assistant opened on the PC" : "Opening the assistant...",
                                    Toast.LENGTH_SHORT).show();
                        } else if (type.equals("handstate")) {
                            view.setHandState(m.optString("target"), m.optBoolean("frozen"));
                        } else if (m.optString("type").equals("stats")) {
                            view.setStats(m);
                        } else if (m.optString("type").equals("ticker")) {
                            view.setTicker(m.optJSONArray("items"));
                        } else if (m.optString("type").equals("recording")) {
                            view.setRecording(m.optString("state"), m.optInt("seconds"), m.optString("detail"));
                        } else {
                            view.setState(m.optString("active", "other"), m.optBoolean("busy"),
                                    m.optString("error"));
                        }
                    }
                });
            }

            @Override public void onError(final String message) {
                onUi(new Runnable() {
                    @Override public void run() {
                        cards.refused();
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
            }

            @Override public void onRefused(final String message) {
                onUi(new Runnable() {
                    @Override public void run() {
                        showConnect(message);
                    }
                });
            }
        };
        try {
            mine[0] = new Link(address, token, code, listener);
        } catch (IllegalArgumentException e) {
            showConnect("That address is not valid");
            return;
        }
        link = mine[0];
        deck = view;
        cards = new Cards(this, new Cards.Pc() {
            @Override public boolean connected() {
                return view.live();
            }

            @Override public void send(JSONObject command) {
                mine[0].send(command);
            }
        });
        setContentView(view);
        link.start();
    }
}
