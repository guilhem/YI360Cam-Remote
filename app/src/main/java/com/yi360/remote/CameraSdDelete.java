package com.yi360.remote;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** Camera-side SD deletion. Does not touch the Android DCIM/Yi360 album.
 * Ambarella 1281 is documented on related cameras; YI 360 V10 requires testing.
 * Fail closed if the V10 does not report its filesystem media_folder.
 */
public final class CameraSdDelete {
    private CameraSdDelete() {}
    private static final String HOST = "192.168.42.1";

    public static void delete(String address) throws Exception {
        MediaTransfer.validate(address);
        URI file = URI.create(address);
        String relative = file.getRawPath().substring("/DCIM/".length());
        // Only concrete media filenames from discovered DCIM subfolders.
        if (relative.isEmpty() || relative.endsWith("/") || relative.contains("..") ||
                relative.indexOf('\\') >= 0 || relative.indexOf('%') >= 0 ||
                !relative.matches("[A-Za-z0-9_./-]+")) {
            throw new IOException("Unsafe camera media filename");
        }
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, 7878), 5000);
            socket.setSoTimeout(4000);
            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();
            JSONObject authRequest = new JSONObject();
            authRequest.put("msg_id", 257); authRequest.put("token", 0);
            send(output, authRequest);
            JSONObject auth = readFor(input, 257);
            if (auth.optInt("rval", -1) != 0) throw new IOException("Camera authentication rejected");
            int token = auth.getInt("param");
            try {
                JSONObject info = new JSONObject();
                info.put("msg_id", 11); info.put("token", token);
                send(output, info);
                JSONObject details = readFor(input, 11);
                if (details.optInt("rval", -1) != 0)
                    throw new IOException("Camera cannot identify SD storage path");
                String mediaFolder = details.optString("media_folder", "");
                // Avoid guessing /tmp/SD0, /tmp/fuse_d or other mount points.
                if (!mediaFolder.matches("/[-A-Za-z0-9_./]+/DCIM/?") || mediaFolder.contains(".."))
                    throw new IOException("V10 did not report a verified DCIM mount path. No files deleted. Camera reported: " +
                        (mediaFolder.isEmpty() ? "none" : mediaFolder));
                String path = mediaFolder.replaceAll("/+$", "") + "/" + relative;
                JSONObject delete = new JSONObject();
                delete.put("msg_id", 1281); delete.put("token", token);
                delete.put("param", path);
                send(output, delete);
                JSONObject result = readFor(input, 1281);
                if (result.optInt("rval", -1) != 0)
                    throw new IOException("Camera rejected delete " + MediaTransfer.name(address) +
                        " (rval=" + result.optInt("rval") + ")");
            } finally {
                try {
                    JSONObject close = new JSONObject();
                    close.put("msg_id", 258); close.put("token", token);
                    send(output, close);
                    // Some camera firmware closes the socket immediately.
                } catch (Exception ignored) {}
            }
        }
    }

    private static void send(OutputStream output, JSONObject message) throws Exception {
        output.write((message.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
    }
    private static JSONObject readFor(InputStream input, int id) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        boolean inString = false, escape = false, started = false;
        int depth = 0;
        while (buf.size() < 65536) {
            int b = input.read();
            if (b < 0) throw new IOException("Camera closed the control socket");
            char c = (char) b;
            if (!started) { if (c != '{') continue; started = true; }
            buf.write(b);
            if (inString) {
                if (escape) escape = false;
                else if (c == '\\') escape = true;
                else if (c == '"') inString = false;
            } else {
                if (c == '"') inString = true;
                else if (c == '{') depth++;
                else if (c == '}') depth--;
            }
            if (depth == 0 && started) {
                JSONObject answer = new JSONObject(buf.toString("UTF-8"));
                if (answer.optInt("msg_id", -1) == id) return answer;
                buf.reset(); started = false; inString = false; escape = false;
            }
        }
        throw new IOException("Camera response too large");
    }
}
