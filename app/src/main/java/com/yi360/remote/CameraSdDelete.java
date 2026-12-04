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

    public static void delete(android.content.Context context, String address) throws Exception {
        CameraDebugLog.add(context, "SD delete requested: " + MediaTransfer.name(address));
        MediaTransfer.validate(address);
        URI uri = URI.create(address);
        String relative = uri.getRawPath().substring("/DCIM/".length());
        // Require an actual file under a concrete camera-generated DCIM directory.
        if (!relative.matches("[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)+\\.[A-Za-z0-9]+") ||
                relative.contains("..") || relative.contains("%") || relative.contains("\\\\"))
            throw new IOException("Unsafe SD-card file path: " + MediaTransfer.name(address));

        String[] parts = relative.split("/");
        String name = parts[parts.length - 1];
        String folder = "DCIM/" + relative.substring(0, relative.length() - name.length() - 1);
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, 7878), 5000);
            socket.setSoTimeout(5000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            JSONObject auth = command(in, out, 0, 257, null);
            requireSuccess(auth, "authenticate");
            int token = auth.getInt("param");
            try {
                // 1284 is PWD, not command 11. The previous implementation checked
                // an undocumented media_folder field from 11 and always stopped here.
                JSONObject pwd = command(in, out, token, 1284, null);
                CameraDebugLog.add(context, "PWD 1284: " + CameraDebugLog.safeJson(pwd));
                // Some Ambarella builds return PWD as an object/string while others
                // provide a generic working directory unrelated to the SD card.
                // Only a camera-reported, absolute path with a known DCIM directory is accepted.
                JSONObject device = null;
                try { device = command(in, out, token, 11, null);
                    CameraDebugLog.add(context, "Device 11: " + CameraDebugLog.safeJson(device)); }
                catch (Exception ex) { CameraDebugLog.add(context, "Device 11 unavailable: " + ex.getClass().getSimpleName()); }
                String root = cameraSdRoot(pwd, device);
                CameraDebugLog.add(context, "v0.9.6 path resolver: " + (root == null ? "no safe media root" : root));
                if (root == null) {
                    // Read-only diagnostics. Never assume /tmp/SD0 or /tmp/fuse_d.
                    String ls;
                    try { ls = command(in, out, token, 1282, null).toString();
                        CameraDebugLog.add(context, "LS 1282: " + CameraDebugLog.safeJson(new JSONObject(ls))); }
                    catch (Exception ex) { ls = "unavailable: " + ex.getMessage();
                        CameraDebugLog.add(context, "LS 1282 failed: " + ex.getClass().getSimpleName()); }
                    CameraDebugLog.add(context, "Delete stopped: no verified SD root");
                    throw new IOException("v0.9.6: No valid camera-reported SD path. "
                        + "PWD(1284)=" + pwd.toString() + "\n"
                        + "Device(11)=" + (device == null ? "unavailable" : device.toString()) + "\n"
                        + "LS(1282)=" + ls);
                }

                // v0.9.7: -26 means invalid path on Ambarella; do not assume
                // that HTTP /DCIM maps to media_folder/DCIM.
                // Probe only small known directories with read-only CD/LS commands.
                // No delete command is sent unless an exact filename appears in LS.
                String cameraPath = null;
                String[] candidates = {
                    root,
                    root + "/" + relative.substring(0, relative.lastIndexOf('/')),
                    root + "/" + folder,
                    root.substring(0, root.lastIndexOf('/')) + "/" + folder,
                    root.substring(0, root.lastIndexOf('/')) + "/DCIM",
                    "/DCIM/" + relative.substring(0, relative.lastIndexOf('/')),
                    "/DCIM"
                };
                StringBuilder diagnostics = new StringBuilder("v0.9.7 read-only path tests: ");
                java.util.Set<String> tested = new java.util.LinkedHashSet<>();
                for (String directory : candidates) {
                    if (cameraPath != null) break;
                    if (!tested.add(directory)) continue;
                    try {
                        JSONObject cd = command(in, out, token, 1283, directory);
                        CameraDebugLog.add(context, "CD " + directory + ": " + CameraDebugLog.safeJson(cd));
                        if (cd.optInt("rval", -999) != 0) {
                            diagnostics.append("CD ").append(directory).append("=")
                                .append(cd.optInt("rval", -999)).append("; ");
                            continue;
                        }
                        diagnostics.append("CD ").append(directory).append("=OK; ");
                        // This shape matches Ambarella's reference RemoteCam client.
                        // Use 10, not 100, to avoid firmware-specific limit errors.
                        String expectedType = MediaTransfer.isVideo(address) ? "video" : "photo";
                        for (String mediaType : new String[]{expectedType, "all"}) {
                            JSONObject req = new JSONObject();
                            req.put("msg_id", 1282); req.put("token", token);
                            req.put("type", mediaType); req.put("param", 10);
                            req.put("start_uid", 0);
                            JSONObject listing = commandObject(in, out, req);
                            CameraDebugLog.add(context, "LS " + mediaType + " " + directory + ": " + CameraDebugLog.safeJson(listing));
                            diagnostics.append("LS ").append(mediaType).append("=")
                                .append(listing.optInt("rval", -999)).append("; ");
                            if (listing.optInt("rval", -999) == 0 && containsFile(listing, name)) {
                                cameraPath = directory + "/" + name;
                                break;
                            }
                        }
                    } catch (Exception ex) {
                        diagnostics.append(directory).append(" error: ")
                            .append(ex.getClass().getSimpleName()).append("; ");
                    }
                }
                if (cameraPath == null) {
                    // This intentionally blocks deletion until firmware has proved the exact
                    // filename; HTTP paths alone are not safe filesystem delete targets.
                    throw new IOException("v0.9.7: Exact SD path not verified. " + diagnostics);
                }
                CameraDebugLog.add(context, "Verified selected file on SD: " + cameraPath);
                JSONObject result = command(in, out, token, 1281, cameraPath);
                CameraDebugLog.add(context, "Delete 1281 response: " + CameraDebugLog.safeJson(result));
                requireSuccess(result, "delete " + name + " (1281)");
                // Verify through the independent HTTP path used by the gallery.
                // A successful protocol response alone does not establish deletion.
                if (httpFileExists(address))
                    throw new IOException("Camera acknowledged deletion, but gallery file still exists: " + name);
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
