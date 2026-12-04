package com.yi360.remote;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Deletes only one explicitly selected DCIM file from the camera SD card.
 * This protocol is known on related Ambarella cameras but has not been validated on YI 360 V10.
 * Never guess the camera's mount prefix or report success without post-delete verification.
 */
public final class CameraSdDelete {
    private CameraSdDelete() {}
    private static final String HOST = "192.168.42.1";

    /**
     * v0.9.8 diagnostic-only. Command 1026 (GET_MEDIAINFO) is read-only.
     * No deletion command is issued in this version. Firmware support and path
     * layout must be determined from real camera replies before enabling delete.
     */
    public static void diagnose(android.content.Context context, String address) throws Exception {
        MediaTransfer.validate(address);
        URI uri = URI.create(address);
        String raw = uri.getRawPath();
        String relative = raw.substring("/DCIM/".length());
        if (!relative.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)+\\.[A-Za-z0-9]+") ||
            relative.contains("..") || relative.contains("%") || relative.contains("\\\\"))
            throw new IOException("Unsafe media path");
        String filename = MediaTransfer.name(address);
        CameraDebugLog.add(context, "v0.9.8 read-only media info diagnostic: " + filename);
        // Confirm the exact gallery URL resolves before probing the control API.
        if (!httpFileExists(address)) throw new IOException("Selected file not available through gallery: " + filename);
        StringBuilder report = new StringBuilder("v0.9.8 READ-ONLY diagnostics for " + filename + "\n");
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, 7878), 5000);
            socket.setSoTimeout(4000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            JSONObject auth = command(in, out, 0, 257, null);
            requireSuccess(auth, "authenticate");
            int token = auth.getInt("param");
            try {
                JSONObject device = command(in, out, token, 11, null);
                String media = cameraSdRoot(null, device);
                report.append("Camera media_folder: ").append(device.optString("media_folder", "unavailable"))
                    .append("\nHTTP file: /DCIM/").append(relative).append("\n");
                if (media == null) {
                    throw new IOException(report + "Camera did not return a safe SD media folder; nothing was deleted.");
                }
                String parent = media.substring(0, media.lastIndexOf('/'));
                String[] paths = {
                    media + "/" + relative,
                    media + "/" + filename,
                    parent + "/" + relative,
                    media + "/DCIM/" + relative,
                    parent + "/DCIM/" + relative,
                    "/DCIM/" + relative
                };
                java.util.LinkedHashSet<String> unique = new java.util.LinkedHashSet<>();
                for (String candidate : paths) {
                    if (!unique.add(candidate)) continue;
                    try {
                        JSONObject reply = command(in, out, token, 1026, candidate);
                        String shortReply = reply.toString();
                        if (shortReply.length() > 650) shortReply = shortReply.substring(0, 650) + "...";
                        report.append("GET_MEDIAINFO(1026) ").append(candidate)
                            .append(" => ").append(shortReply).append("\n");
                    } catch (Exception ex) {
                        report.append("GET_MEDIAINFO(1026) ").append(candidate)
                            .append(" => ").append(ex.getClass().getSimpleName())
                            .append(": ").append(ex.getMessage()).append("\n");
                        // A timed-out response may arrive on the next request; avoid
                        // misattributing it to a different path.
                        if (ex instanceof java.net.SocketTimeoutException) break;
                    }
                }
            } finally {
                try { command(in, out, token, 258, null); } catch (Exception ignored) {}
            }
        }
        report.append("No delete command was sent. Copy these results for analysis.");
        String diagnostic = report.toString();
        CameraDebugLog.add(context, diagnostic);
        throw new IOException(diagnostic);
    }

    /**
     * Delete exactly one user-selected file. A read-only GET_MEDIAINFO check
     * must positively identify the file first. Never retry the destructive
     * command automatically: a timeout may mean the deletion succeeded.
     */
    public static void delete(android.content.Context context, String address) throws Exception {
        MediaTransfer.validate(address);
        URI uri = URI.create(address);
        String raw = uri.getRawPath();
        String relative = raw.substring("/DCIM/".length());
        if (!relative.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)+\\.[A-Za-z0-9]+") ||
                relative.contains("..") || relative.contains("%") || relative.contains("\\\\"))
            throw new IOException("Unsafe camera media path");
        String filename = MediaTransfer.name(address);
        String cameraPath = "/tmp/SD0/DCIM/" + relative;
        // The V10 itself verified this mapping with GET_MEDIAINFO for a file
        // in DCIM/100MEDIA; require the per-file GET_MEDIAINFO match below.
        if (!httpFileExists(address))
            throw new IOException("Selected file is missing from HTTP gallery: " + filename);

        CameraDebugLog.add(context, "v0.10.1 filename-only delete test requested: " + cameraPath);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, 7878), 5000);
            socket.setSoTimeout(6000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            JSONObject auth = command(in, out, 0, 257, null);
            requireSuccess(auth, "authenticate");
            int token = auth.getInt("param");
            try {
                JSONObject device = command(in, out, token, 11, null);
                requireSuccess(device, "read device information");
                if (!"/tmp/SD0/AMBA".equals(device.optString("media_folder")))
                    throw new IOException("Unexpected SD layout; refusing deletion: " + device.optString("media_folder"));

                JSONObject before = command(in, out, token, 1026, cameraPath);
                CameraDebugLog.add(context, "GET_MEDIAINFO before " + filename + ": " + CameraDebugLog.safeJson(before));
                requireSuccess(before, "verify selected camera file (1026)");
                long expectedSize = before.optLong("size", -1);
                String type = before.optString("media_type", "");
                boolean image = MediaTransfer.isImage(address);
                if (expectedSize <= 0 || !(image ? "img".equals(type) : "video".equals(type) || "vid".equals(type)))
                    throw new IOException("Camera returned unexpected media info for " + filename + ": " + before);

                // V0.10.1: The camera positively identified this file using the
                // absolute path, but rejected absolute-path delete (-26). The
                // next carefully scoped experiment uses a verified CD into the
                // parent directory and a *filename-only string* delete request.
                // This may still be rejected by YI V10 firmware.
                String parent = cameraPath.substring(0, cameraPath.lastIndexOf('/'));
                JSONObject cd = command(in, out, token, 1283, parent);
                CameraDebugLog.add(context, "DELETE test CD (1283) " + parent + ": " + CameraDebugLog.safeJson(cd));
                requireSuccess(cd, "enter exact media directory before delete (1283)");
                String confirmedPwd = cd.optString("pwd", "");
                if (!parent.equals(confirmedPwd))
                    throw new IOException("Camera did not confirm exact directory before deletion: " + cd);

                // Double-check the same file is still present after changing directory.
                JSONObject secondCheck = command(in, out, token, 1026, cameraPath);
                requireSuccess(secondCheck, "reverify target immediately before deletion (1026)");
                if (secondCheck.optLong("size", -1) != expectedSize ||
                    !type.equals(secondCheck.optString("media_type", "")))
                    throw new IOException("Camera media details changed; refusing delete: " + secondCheck);

                JSONObject deleteRequest = new JSONObject();
                deleteRequest.put("msg_id", 1281);
                deleteRequest.put("token", token);
                deleteRequest.put("param", filename);
                CameraDebugLog.add(context, "v0.10.1 DELETE 1281 filename-only after verified CD: "
                    + CameraDebugLog.safeJson(deleteRequest));
                JSONObject result;
                try {
                    // Destructive command is submitted EXACTLY ONCE. Never retry
                    // after a timeout, since the outcome would be unknown.
                    result = commandObject(in, out, deleteRequest);
                } catch (Exception ex) {
                    CameraDebugLog.add(context, "v0.10.1 DELETE response unknown for " + filename + ": " + ex);
                    throw new IOException("Delete outcome unknown for " + filename
                        + ". Refresh gallery and check the file; do not retry automatically.", ex);
                }
                CameraDebugLog.add(context, "v0.10.1 DELETE response 1281 " + filename + ": "
                    + CameraDebugLog.safeJson(result));
                requireSuccess(result, "delete " + filename + " (1281)");

                // Check camera control API first; do not interpret an HTTP cache hit as proof.
                JSONObject after = command(in, out, token, 1026, cameraPath);
                CameraDebugLog.add(context, "GET_MEDIAINFO after " + filename + ": " + CameraDebugLog.safeJson(after));
                if (after.optInt("rval", 0) == 0)
                    throw new IOException("Camera acknowledged delete but still reports " + filename + " as present; refresh before retrying");
                if (after.optInt("rval", 0) != -26)
                    throw new IOException("Camera acknowledged delete but verification was inconclusive: " + after);

                // A successful 1026 missing-file reply verifies camera-side removal.
                CameraDebugLog.add(context, "Confirmed removed from SD using GET_MEDIAINFO: " + filename);
            } finally {
                try { command(in, out, token, 258, null); } catch (Exception ignored) {}
            }
        }
    }

    /** SD location is taken from command 11, not guessed from PWD=/ . */
    private static String cameraSdRoot(JSONObject pwd, JSONObject device) {
        if (device == null || device.optInt("rval", -1) != 0) return null;
        String path = device.optString("media_folder", "").replaceAll("/+$", "");
        // The V10 reports /tmp/SD0/AMBA. Reject any non-SD or ambiguous path.
        if (!path.matches("/(?:tmp|mnt)/[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*") ||
            path.contains("..") || !path.startsWith("/tmp/SD0/")) return null;
        return path;
    }

    private static boolean httpFileExists(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("HEAD"); conn.setUseCaches(false);
        conn.setConnectTimeout(4000); conn.setReadTimeout(4000);
        try {
            int code = conn.getResponseCode();
            if (code == 404 || code == 410) return false;
            if (code == 200 || code == 206) return true;
            throw new IOException("Could not verify deletion (HTTP " + code + ")");
        } finally { conn.disconnect(); }
    }

    private static boolean containsFile(JSONObject listing, String name) {
        JSONArray entries = listing.optJSONArray("listing");
        if (entries == null) return false;
        for (int i=0; i<entries.length(); i++) {
            Object item = entries.opt(i);
            if (item instanceof JSONObject) {
                JSONObject obj = (JSONObject)item;
                if (obj.has(name)) return true;
                if (name.equals(obj.optString("name"))) return true;
            } else if (item instanceof String) {
                if (name.equals(item)) return true;
            }
        }
        return false;
    }
    private static void requireSuccess(JSONObject response, String operation) throws IOException {
        if (response.optInt("rval", -999) != 0)
            throw new IOException("Camera rejected " + operation + ": " + response);
    }
    private static JSONObject commandObject(InputStream input, OutputStream output, JSONObject req) throws Exception {
        int id = req.getInt("msg_id");
        output.write((req.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
        return readFor(input, id);
    }

    private static JSONObject command(InputStream input, OutputStream output, int token, int id,
                                      String parameter) throws Exception {
        JSONObject req = new JSONObject();
        req.put("msg_id", id); req.put("token", token);
        if (parameter != null) req.put("param", parameter);
        output.write((req.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        output.flush();
        return readFor(input, id);
    }
    private static JSONObject readFor(InputStream input, int id) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        boolean inString=false, escape=false, started=false;
        int depth=0;
        while (buf.size() < 65536) {
            int b=input.read();
            if (b<0) throw new IOException("Camera closed control connection awaiting " + id);
            char c=(char)b;
            if (!started) { if (c!='{') continue; started=true; }
            buf.write(b);
            if (inString) {
                if (escape) escape=false;
                else if (c=='\\') escape=true;
                else if (c=='"') inString=false;
            } else {
                if (c=='"') inString=true;
                else if (c=='{') depth++;
                else if (c=='}') depth--;
            }
            if (depth==0 && started) {
                JSONObject response=new JSONObject(buf.toString("UTF-8"));
                if (response.optInt("msg_id", -1)==id) return response;
                buf.reset(); started=false; inString=false; escape=false;
            }
        }
        throw new IOException("Camera response too large awaiting " + id);
    }
}
