package com.yi360.remote;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Enables the camera's RTSP viewfinder in standby via its JSON TCP control API. */
public final class PreviewActivator {
    private PreviewActivator() {}
    private static final String HOST = "192.168.42.1";

    public static String enable() throws Exception {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, 7878), 6000);
            socket.setSoTimeout(10000);
            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();

            JSONObject hello = new JSONObject();
            hello.put("msg_id", 257);
            hello.put("token", 0);
            send(output, hello);
            JSONObject auth = readJson(input, 257);
            if (auth.optInt("rval", -1) != 0) {
                throw new IOException("Camera authentication rejected: " + auth);
            }
            int token = auth.getInt("param");
            String url = auth.optString("rtsp", "rtsp://192.168.42.1/live");
            if (!url.startsWith("rtsp://192.168.42.1") &&
                !url.startsWith("rtsp://root@192.168.42.1")) {
                throw new IOException("Unexpected stream host: " + url);
            }

            JSONObject enable = new JSONObject();
            enable.put("msg_id", 259);
            enable.put("token", token);
            enable.put("param", "none_force");
            send(output, enable);
            JSONObject answer = readJson(input, 259);
            if (answer.optInt("rval", -1) != 0) {
                throw new IOException("Camera refused preview: " + answer);
            }
            return url;
        }
    }

    private static void send(OutputStream output, JSONObject command) throws IOException {
        byte[] bytes = (command.toString() + "\n").getBytes(StandardCharsets.UTF_8);
        output.write(bytes);
        output.flush();
    }

    /** Reads a complete JSON object even if the device does not append newline characters. */
    private static JSONObject readJson(InputStream input, int expectedMessage) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        boolean insideString = false;
        boolean escaped = false;
        int depth = 0;
        boolean started = false;
        while (bytes.size() < 65536) {
            int n = input.read(); // Socket read timeout is enforced by caller.
            if (n < 0) throw new IOException("Camera closed control connection");
            char c = (char)n;
            if (!started) {
                if (c != '{') continue;
                started = true;
            }
            bytes.write(n);
            if (insideString) {
                if (escaped) escaped = false;
                else if (c == '\\') escaped = true;
                else if (c == '"') insideString = false;
            } else {
                if (c == '"') insideString = true;
                else if (c == '{') depth++;
                else if (c == '}') depth--;
            }
            if (started && depth == 0) {
                JSONObject message = new JSONObject(bytes.toString("UTF-8"));
                if (message.optInt("msg_id", -1) == expectedMessage) return message;
                bytes.reset();
                started = false;
                escaped = false;
                insideString = false;
            }
        }
        throw new IOException("Camera JSON response too large");
    }
}
