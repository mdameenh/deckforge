package com.deckforge.deck;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

/** Just enough of RFC 6455 to exchange small text messages with the DeckForge agent. */
final class WebSocket implements Closeable {
    private static final int TEXT = 1, CONTINUATION = 0, CLOSE = 8, PING = 9, PONG = 10;
    private static final int LIMIT = 65536;

    private final Socket socket = new Socket();
    private final SecureRandom random = new SecureRandom();
    private DataInputStream in;
    private volatile OutputStream out;

    /** Blocks until connected. A silent connection fails after readTimeoutMs. */
    void connect(String host, int port, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        socket.connect(new InetSocketAddress(host, port), connectTimeoutMs);
        socket.setSoTimeout(readTimeoutMs);
        socket.setTcpNoDelay(true);
        in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        out = socket.getOutputStream();

        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);
        out.write(("GET / HTTP/1.1\r\nHost: " + host + ":" + port + "\r\nUpgrade: websocket\r\n"
                + "Connection: Upgrade\r\nSec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();

        String status = line();
        if (!status.startsWith("HTTP/1.1 101")) throw new IOException("refused: " + status);
        boolean accepted = false;
        for (String header = line(); !header.isEmpty(); header = line()) {
            int colon = header.indexOf(':');
            if (colon > 0 && header.substring(0, colon).equalsIgnoreCase("Sec-WebSocket-Accept")) {
                accepted = header.substring(colon + 1).trim().equals(accept(key));
            }
        }
        if (!accepted) throw new IOException("not a WebSocket server");
    }

    void send(String text) throws IOException {
        frame(TEXT, text.getBytes(StandardCharsets.UTF_8));
    }

    /** The next text message. Answers pings; throws when the connection ends. */
    String receive() throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (true) {
            int first = in.readUnsignedByte();
            int second = in.readUnsignedByte();
            long length = second & 0x7F;
            if (length == 126) length = in.readUnsignedShort();
            else if (length == 127) length = in.readLong();
            if (length < 0 || length + message.size() > LIMIT || (second & 0x80) != 0) {
                throw new IOException("bad frame");
            }
            byte[] payload = new byte[(int) length];
            in.readFully(payload);
            int opcode = first & 0x0F;
            if (opcode == PING) {
                frame(PONG, payload);
            } else if (opcode == CLOSE) {
                throw new IOException("closed by the PC");
            } else if (opcode == TEXT || opcode == CONTINUATION) {
                message.write(payload);
                if ((first & 0x80) != 0) return new String(message.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }

    @Override public void close() {
        try {
            socket.close();
        } catch (IOException ignored) {
            // nothing useful to do
        }
    }

    /** Client frames must be masked. */
    private synchronized void frame(int opcode, byte[] payload) throws IOException {
        if (out == null) throw new IOException("not connected");
        if (payload.length >= LIMIT) throw new IOException("message too long");
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(0x80 | opcode);
        if (payload.length < 126) {
            f.write(0x80 | payload.length);
        } else {
            f.write(0x80 | 126);
            f.write(payload.length >> 8);
            f.write(payload.length & 0xFF);
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        f.write(mask);
        for (int i = 0; i < payload.length; i++) f.write(payload[i] ^ mask[i % 4]);
        out.write(f.toByteArray());
        out.flush();
    }

    private String line() throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c = in.read(); c != '\n'; c = in.read()) {
            if (c < 0 || line.length() > 1000) throw new IOException("bad handshake");
            if (c != '\r') line.append((char) c);
        }
        return line.toString();
    }

    private static String accept(String key) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(
                    (key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
