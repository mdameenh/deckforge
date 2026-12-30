package com.deckforge.deck;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONException;
import org.json.JSONObject;

/** Connection to the PC, on its own thread. Reconnects by itself until stopped or refused. */
final class Link implements Runnable {
    interface Listener {
        void onPaired(String token);
        void onConnected(boolean connected);
        /** A "snapshot", "display", "recording", "stats", "ticker", "handstate", games or card message. */
        void onState(JSONObject message);
        /** The PC would not carry out a command. */
        void onError(String message);
        /** The PC refused the code or token; the link has stopped. */
        void onRefused(String message);
    }

    private final Listener listener;
    private final String host;
    private final int port;
    private final Thread thread = new Thread(this, "deckforge-link");
    private String token;
    private final String code;
    private final ExecutorService sender = Executors.newSingleThreadExecutor();
    private volatile boolean stopped;
    private volatile WebSocket socket;
    private final AtomicReference<JSONObject> newest = new AtomicReference<>();

    /** Throws IllegalArgumentException if the address cannot be used. */
    Link(String address, String token, String code, Listener listener) {
        int colon = address.lastIndexOf(':');
        this.host = colon < 0 ? address : address.substring(0, colon);
        this.port = colon < 0 ? 8771 : Integer.parseInt(address.substring(colon + 1));
        if (host.isEmpty() || !host.matches("[A-Za-z0-9._-]+") || port < 1 || port > 65535) {
            throw new IllegalArgumentException("bad address");
        }
        this.token = token;
        this.code = code;
        this.listener = listener;
    }

    void start() {
        thread.start();
    }

    void stop() {
        stopped = true;
        WebSocket current = socket;
        if (current != null) current.close();
        thread.interrupt();
        sender.shutdown();
    }

    /** Sends a command such as {"type":"display.show"}. Without a connection it is dropped, never sent later. */
    void send(final JSONObject command) {
        final WebSocket current = socket;
        if (current == null || stopped) return;
        try {
            command.put("v", 1);
            sender.execute(new Runnable() {
                @Override public void run() {
                    try {
                        current.send(command.toString());
                    } catch (IOException e) {
                        current.close(); // the reading thread reconnects
                    }
                }
            });
        } catch (JSONException | RejectedExecutionException e) {
            // stopping
        }
    }

    /** For streams: if the link is busy, an unsent message is replaced by the newer one. */
    void sendLatest(JSONObject message) {
        if (socket == null || stopped) return;
        if (newest.getAndSet(message) != null) return; // a send is already waiting
        try {
            sender.execute(new Runnable() {
                @Override public void run() {
                    JSONObject next = newest.getAndSet(null);
                    WebSocket current = socket;
                    if (next == null || current == null) return;
                    try {
                        next.put("v", 1);
                        current.send(next.toString());
                    } catch (IOException e) {
                        current.close();
                    } catch (JSONException e) {
                        throw new IllegalStateException(e);
                    }
                }
            });
        } catch (RejectedExecutionException e) {
            // stopping
        }
    }

    static JSONObject command(String type) {
        try {
            return new JSONObject().put("type", type);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public void run() {
        while (!stopped) {
            boolean connected = false;
            try (WebSocket ws = new WebSocket()) {
                socket = ws;
                if (stopped) return;
                ws.connect(host, port, 3000, 5000);
                ws.send(hello());
                while (!stopped) {
                    JSONObject m = new JSONObject(ws.receive());
                    switch (m.optString("type")) {
                        case "paired":
                            token = m.getString("token");
                            listener.onPaired(token);
                            break;
                        case "snapshot":
                            connected = true;
                            listener.onState(m);
                            listener.onConnected(true);
                            break;
                        case "display":
                        case "recording":
                        case "stats":
                        case "ticker":
                        case "handstate":
                        case "games":
                        case "card":
                        case "card.linked":
                        case "card.conflict":
                        case "launched":
                        case "assistant":
                            listener.onState(m);
                            break;
                        case "error":
                            String error = m.optString("code");
                            if (error.equals("BAD_CODE") || error.equals("BAD_TOKEN")) {
                                stopped = true;
                                listener.onRefused(m.optString("message"));
                            } else {
                                listener.onError(m.optString("message"));
                            }
                            break;
                        default:
                            break;
                    }
                }
            } catch (IOException | JSONException e) {
                // fall through and try again
            }
            if (stopped) return;
            if (connected) listener.onConnected(false);
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private String hello() throws JSONException {
        JSONObject m = new JSONObject().put("v", 1);
        if (token != null) return m.put("type", "hello").put("token", token).toString();
        return m.put("type", "pair").put("code", code).toString();
    }
}
