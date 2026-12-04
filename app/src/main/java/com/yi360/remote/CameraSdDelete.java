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
                if (root == null) {
                    // Read-only diagnostics. Never assume /tmp/SD0 or /tmp/fuse_d.
                    String ls;
                    try { ls = command(in, out, token, 1282, null).toString();
                        CameraDebugLog.add(context, "LS 1282: " + CameraDebugLog.safeJson(new JSONObject(ls))); }
                    catch (Exception ex) { ls = "unavailable: " + ex.getMessage();
                        CameraDebugLog.add(context, "LS 1282 failed: " + ex.getClass().getSimpleName()); }
                    CameraDebugLog.add(context, "Delete stopped: no verified SD root");
                    throw new IOException("Cannot identify SD mount safely. "
                        + "PWD(1284)=" + pwd.toString() + "\n"
                        + "Device(11)=" + (device == null ? "unavailable" : device.toString()) + "\n"
                        + "LS(1282)=" + ls);
                }

                // Confirm the target is in the camera's own directory listing.
                // 1283 = change directory, 1282 = list; no delete is issued until confirmed.
                JSONObject cd = command(in, out, token, 1283, root + "/" + folder);
                CameraDebugLog.add(context, "CD 1283: " + CameraDebugLog.safeJson(cd));
                requireSuccess(cd, "open camera media folder (1283)");
                JSONObject listing = command(in, out, token, 1282, null);
                CameraDebugLog.add(context, "Folder listing 1282: " + CameraDebugLog.safeJson(listing));
                requireSuccess(listing, "list camera media folder (1282)");
                if (!containsFile(listing, name))
                    throw new IOException("Camera did not confirm selected file " + name + " in " + folder);

                // 1281 is the Ambarella delete-one-file command, not card format.
                // Use the camera-confirmed absolute working directory and exact selected filename.
                String cameraPath = root + "/" + folder + "/" + name;
                JSONObject result = command(in, out, token, 1281, cameraPath);
                CameraDebugLog.add(context, "Delete 1281 response: " + CameraDebugLog.safeJson(result));
                requireSuccess(result, "delete " + name + " (1281)");
                // Re-list the same folder to detect firmware returning OK without deleting.
                JSONObject after = command(in, out, token, 1282, null);
                requireSuccess(after, "verify deletion (1282)");
                CameraDebugLog.add(context, "Verify 1282: " + CameraDebugLog.safeJson(after));
                if (containsFile(after, name))
                    throw new IOException("Camera acknowledged delete, but " + name + " is still listed on SD");
                CameraDebugLog.add(context, "Confirmed deleted: " + name);
            } finally {
                try { command(in, out, token, 258, null); } catch (Exception ignored) {}
            }
        }
    }

    /** Use only a path reported by this camera, never a hard-coded mount prefix. */
    private static String cameraSdRoot(JSONObject pwd, JSONObject device) {
        String[] candidates = {
            device == null ? "" : device.optString("media_folder", ""),
            pwd.optString("param", ""),
            pwd.optString("pwd", ""),
            pwd.optString("cwd", "")
        };
        for (String candidate : candidates) {
            String path = candidate.replaceAll("/+$", "");
            if (!path.matches("/[-A-Za-z0-9_./]+") || path.contains("..") ||
                !(path.startsWith("/tmp/") || path.startsWith("/mnt/"))) continue;
            int dcim = path.indexOf("/DCIM");
            if (dcim >= 0 && (dcim + 5 == path.length() || path.charAt(dcim + 5) == '/'))
                return path.substring(0, dcim);
            // If PWD itself is in a recognized media mount, accept only the
            // camera-advertised root; directory and filename still require LS verification.
            if (path.matches("/(?:tmp|mnt)/[^/]+")) return path;
        }
        return null;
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
