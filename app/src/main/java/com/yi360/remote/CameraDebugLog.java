package com.yi360.remote;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/** Temporary support log; private to this app until user explicitly exports. */
public final class CameraDebugLog {
    private CameraDebugLog() {}
    private static final int MAX_BYTES = 96 * 1024;
    private static final Object LOCK = new Object();
    private static File file(Context context) { return new File(context.getFilesDir(), "camera-debug.txt"); }
    public static void add(Context context, String event) {
        synchronized (LOCK) {
            String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
            String entry = time + "  " + event.replace('\r', ' ').replace('\n', ' ') + "\n";
            File f = file(context);
            try {
                if (f.length() + entry.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
                    // Keep the most recent portion, without holding unlimited personal data.
                    String previous = f.exists() ? new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8) : "";
                    if (previous.length() > 28000) previous = previous.substring(previous.length() - 28000);
                    try (FileOutputStream out = new FileOutputStream(f, false)) {
                        out.write(("--- Older events truncated ---\n" + previous).getBytes(StandardCharsets.UTF_8));
                    }
                }
                try (FileOutputStream out = new FileOutputStream(f, true)) {
                    out.write(entry.getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException ignored) { /* diagnostics must never break camera controls */ }
        }
    }
    public static String read(Context context) {
        synchronized (LOCK) {
            try {
                File f = file(context);
                if (!f.exists()) return "No diagnostic events recorded yet. Reproduce the error and export again.\n";
                return new String(java.nio.file.Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            } catch (IOException ex) { return "Unable to read diagnostic log: " + ex.getMessage(); }
        }
    }
    /** Remove auth tokens and password/key fields recursively, retaining command results. */
    public static String safeJson(JSONObject input) {
        try { return safeObject(input).toString(); }
        catch (Exception ex) { return "[unable to sanitize camera response]"; }
    }
    private static JSONObject safeObject(JSONObject input) throws Exception {
        JSONObject result = new JSONObject();
        java.util.Iterator<String> keys = input.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            String k = key.toLowerCase(Locale.US);
            if (k.contains("token") || k.contains("password") || k.contains("passwd") ||
                k.contains("secret") || k.contains("credential") || k.contains("api_key") ||
                k.equals("ssid") || k.equals("key")) {
                result.put(key, "[redacted]");
            } else {
                Object value = input.opt(key);
                if (value instanceof JSONObject) value = safeObject((JSONObject)value);
                else if (value instanceof JSONArray) {
                    JSONArray original = (JSONArray)value, copy = new JSONArray();
                    for (int i=0; i<original.length(); i++) {
                        Object element = original.opt(i);
                        copy.put(element instanceof JSONObject ? safeObject((JSONObject)element) : element);
                    }
                    value = copy;
                }
                result.put(key, value);
            }
        }
        return result;
    }
}
