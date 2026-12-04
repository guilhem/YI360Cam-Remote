package com.yi360.remote;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.Locale;

/** Copies original camera bytes into Android's shared DCIM/Yi360 gallery album. Call off the main thread. */
public final class MediaTransfer {
    public interface Progress { void onProgress(long received, long expected); }
    private MediaTransfer() {}
    public static final String ALBUM = Environment.DIRECTORY_DCIM + "/Yi360/";
    public static boolean isVideo(String address) {
        String path = URI.create(address).getPath().toLowerCase(Locale.US);
        return path.endsWith(".mp4") || path.endsWith(".mov") || path.endsWith(".insv");
    }
    public static boolean isImage(String address) {
        String path = URI.create(address).getPath().toLowerCase(Locale.US);
        return path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp");
    }
    public static boolean isSupported(String s) { return isVideo(s) || isImage(s); }
    public static String name(String address) {
        String path = URI.create(address).getPath();
        String name = path.substring(path.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.isEmpty() || name.startsWith(".")) return "YI360_media";
        return name;
    }
    public static String mime(String s) {
        String n = name(s).toLowerCase(Locale.US);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mov")) return "video/quicktime";
        return "application/octet-stream";
    }
    public static void validate(String address) throws IOException {
        URI u;
        try { u = URI.create(address); } catch (Exception e) { throw new IOException("Invalid camera URL", e); }
        if (!"http".equalsIgnoreCase(u.getScheme()) ||
            !"192.168.42.1".equals(u.getHost()) ||
            u.getPort() > 0 && u.getPort() != 80 ||
            u.getPath() == null || !u.getPath().startsWith("/DCIM/") ||
            !isSupported(address)) throw new IOException("Not a supported camera file URL");
    }
    private static Uri collection(String address) {
        return isVideo(address) ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    }
    public static boolean alreadyDownloaded(Context context, String address) {
        if (Build.VERSION.SDK_INT < 29) return false;
        String where = MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?";
        try (Cursor c = context.getContentResolver().query(collection(address),
            new String[]{MediaStore.MediaColumns._ID}, where, new String[]{name(address), ALBUM}, null)) {
            return c != null && c.moveToFirst();
        } catch (Exception ignored) { return false; }
    }
    /** Returns true when newly saved, false when already present. Android 10+ supports direct shared album writes. */
    public static boolean save(Context context, String address, Progress progress) throws Exception {
        validate(address);
        if (Build.VERSION.SDK_INT < 29)
            throw new IOException("On Android 8-9, use Save file to select the destination");
        if (alreadyDownloaded(context, address)) return false;
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name(address));
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime(address));
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, ALBUM);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri item = resolver.insert(collection(address), values);
        if (item == null) throw new IOException("Could not create media in the Android gallery");
        try {
            try (OutputStream out = resolver.openOutputStream(item)) {
                if (out == null) throw new IOException("Could not open Android gallery destination");
                transfer(address, out, progress);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(item, ready, null, null);
            return true;
        } catch (Exception ex) {
            resolver.delete(item, null, null); throw ex;
        }
    }
    public static void transfer(String address, OutputStream out, Progress progress) throws Exception {
        validate(address);
        HttpURLConnection conn = (HttpURLConnection)new URL(address).openConnection();
        conn.setConnectTimeout(8000); conn.setReadTimeout(45000);
        conn.setInstanceFollowRedirects(false);
        try {
            if (conn.getResponseCode() != 200)
                throw new IOException("Camera download HTTP " + conn.getResponseCode());
            long total = conn.getContentLengthLong(), received = 0;
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) != -1) {
                    if (Thread.currentThread().isInterrupted()) throw new IOException("Download interrupted");
                    out.write(buf, 0, n); received += n;
                    if (progress != null) progress.onProgress(received, total);
                }
                out.flush();
            }
            if (total >= 0 && received != total)
                throw new IOException("Incomplete download: " + received + "/" + total);
        } finally { conn.disconnect(); }
    }
}
