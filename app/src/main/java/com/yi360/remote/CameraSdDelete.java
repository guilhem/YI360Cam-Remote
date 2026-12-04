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

    public static void delete(String address) throws Exception {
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
                requireSuccess(pwd, "read camera working directory (1284)");
                String root = pwd.optString("param", pwd.optString("pwd", ""));
                root = root.replaceAll("/+$", "");
                // The root must come directly from the camera and look like a camera SD mount.
                // Fail safely on an unfamiliar mount instead of assuming /tmp/fuse_d or /tmp/SD0.
                if (!root.matches("/[-A-Za-z0-9_./]+") || root.contains("..") ||
                        !(root.startsWith("/tmp/") || root.startsWith("/mnt/")))
                    throw new IOException("Camera did not supply a usable SD working directory: " + pwd);
                if (root.endsWith("/DCIM")) root = root.substring(0, root.length()-5);
                if (root.matches(".*/DCIM/[^/]+"))
                    root = root.substring(0, root.indexOf("/DCIM/"));

                // Confirm the target is in the camera's own directory listing.
                // 1283 = change directory, 1282 = list; no delete is issued until confirmed.
                JSONObject cd = command(in, out, token, 1283, root + "/" + folder);
                requireSuccess(cd, "open camera media folder (1283)");
                JSONObject listing = command(in, out, token, 1282, null);
                requireSuccess(listing, "list camera media folder (1282)");
                if (!containsFile(listing, name))
                    throw new IOException("Camera did not confirm selected file " + name + " in " + folder);

                // 1281 is the Ambarella delete-one-file command, not card format.
                // Use the camera-confirmed absolute working directory and exact selected filename.
                String cameraPath = root + "/" + folder + "/" + name;
                JSONObject result = command(in, out, token, 1281, cameraPath);
                requireSuccess(result, "delete " + name + " (1281)");
                // Re-list the same folder to detect firmware returning OK without deleting.
                JSONObject after = command(in, out, token, 1282, null);
                requireSuccess(after, "verify deletion (1282)");
                if (containsFile(after, name))
                    throw new IOException("Camera acknowledged delete, but " + name + " is still listed on SD");
            } finally {
                try { command(in, out, token, 258, null); } catch (Exception ignored) {}
            }
        }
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
