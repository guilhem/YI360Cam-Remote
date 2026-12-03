package com.yi360.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;
import androidx.media3.ui.PlayerView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {
    private static final String HOST = "192.168.42.1";
    private static final String BASE = "http://192.168.42.1/";
    private static final int WHITE = Color.WHITE;
    private static final int MUTED = Color.rgb(187, 201, 224);
    private static final int BACKGROUND = Color.rgb(15, 21, 32);
    private final ExecutorService worker = Executors.newFixedThreadPool(3);
    // All camera control commands execute sequentially; never race preview stop with shutter.
    private final ExecutorService cameraWorker = Executors.newSingleThreadExecutor();
    private static final int SAVE_FILE_REQUEST = 4705;
    private String pendingDownloadUrl;
    private final Handler mainHandler = new Handler(android.os.Looper.getMainLooper());
    private LinearLayout root;
    private TextView status;
    private Button recordButton;
    private Button previewButton;
    private PlayerView playerView;
    private ExoPlayer player;
    private volatile int previewGeneration;
    private boolean previewStarting;
    private boolean recording;
    private boolean inGallery;
    private int delay;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        showControls();
    }

    private TextView label(String s, int size) {
        TextView view = new TextView(this);
        view.setText(s);
        view.setTextColor(WHITE);
        view.setTextSize(size);
        view.setPadding(2, 8, 2, 8);
        return view;
    }

    private Button button(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        return b;
    }

    private LinearLayout screen(String heading) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(22, 22, 22, 32);
        layout.setBackgroundColor(BACKGROUND);
        scroll.addView(layout);
        setContentView(scroll);
        TextView title = label(heading, 24);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        layout.addView(title);
        return layout;
    }

    private void showControls() {
        stopPreview();
        inGallery = false;
        root = screen("YI 360 REMOTE");
        status = label("Connect to the YI camera Wi-Fi to begin", 14);
        status.setTextColor(MUTED);
        root.addView(status);

        Button updates = button("Check for app updates");
        root.addView(updates);
        updates.setOnClickListener(v -> AppUpdater.checkForUpdate(this, status));
        Button wifi = button("Connect to camera Wi-Fi");
        root.addView(wifi);
        wifi.setOnClickListener(v -> showWifiDialog());

        root.addView(label("Live 360 panorama preview", 18));
        playerView = (PlayerView) getLayoutInflater().inflate(R.layout.preview_player, root, false);
        playerView.setKeepScreenOn(true);
        if (playerView.getVideoSurfaceView() instanceof
                androidx.media3.exoplayer.video.spherical.SphericalGLSurfaceView) {
            ((androidx.media3.exoplayer.video.spherical.SphericalGLSurfaceView)
                playerView.getVideoSurfaceView()).setUseSensorRotation(false);
        }
        root.addView(playerView);
        TextView previewTip = label("Swipe video to look around the room", 12);
        previewTip.setTextColor(MUTED);
        root.addView(previewTip);
        previewButton = button("Start live panorama preview");
        root.addView(previewButton);
        previewButton.setOnClickListener(v -> {
            if (player != null || previewStarting) {
                stopPreview();
                status.setText("Preview stopped");
            } else startPreview();
        });

        root.addView(label("Photo delay", 16));
        Spinner spinner = new Spinner(this);
        String[] options = {"No delay", "5 seconds", "10 seconds", "30 seconds"};
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options);
        spinner.setAdapter(adapter);
        root.addView(spinner);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            public void onNothingSelected(android.widget.AdapterView<?> p) { }
            public void onItemSelected(android.widget.AdapterView<?> p, View v, int position, long id) {
                delay = new int[]{0, 5, 10, 30}[position];
            }
        });
        Button photo = button("TAKE PHOTO");
        root.addView(photo);
        photo.setOnClickListener(v -> {
            status.setText("Photo in " + delay + " seconds...");
            mainHandler.postDelayed(() -> send(769, "Photo"), delay * 1000L);
        });
        recordButton = button(recording ? "STOP VIDEO" : "START VIDEO");
        root.addView(recordButton);
        recordButton.setOnClickListener(v -> send(recording ? 514 : 513, recording ? "Stop video" : "Start video"));
        Button gallery = button("View camera gallery");
        root.addView(gallery);
        gallery.setOnClickListener(v -> {
            stopPreview();
            openGallery(BASE + "DCIM/");
        });
        TextView note = label("Camera: " + HOST + "   |   No YI account required", 12);
        note.setTextColor(MUTED);
        root.addView(note);
    }

    private int dp(int units) { return (int)(units * getResources().getDisplayMetrics().density + .5f); }

    private void showWifiDialog() {
        new AlertDialog.Builder(this)
            .setTitle("Connect to the YI camera")
            .setMessage("1. Turn on the camera's Wi-Fi.\n2. Connect to the YI Wi-Fi network in Android Settings.\n3. Default Wi-Fi password: 1234567890\n4. If prompted, stay connected without internet.\n5. Return to this app.")
            .setNeutralButton("Copy password", (d, w) -> {
                ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                clipboard.setPrimaryClip(ClipData.newPlainText("YI Wi-Fi password", "1234567890"));
                android.widget.Toast.makeText(this, "Password copied", android.widget.Toast.LENGTH_SHORT).show();
            })
            .setPositiveButton("Open Wi-Fi Settings", (d, w) -> {
                try { startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); }
                catch (Exception e) { status.setText("Could not open Wi-Fi settings: " + e.getMessage()); }
            })
            .setNegativeButton("Close", null)
            .show();
    }

    private void startPreview() {
        if (previewStarting || player != null) return;
        previewStarting = true;
        final int generation = ++previewGeneration;
        status.setText("Enabling camera viewfinder...");
        if (previewButton != null) previewButton.setText("Stop preview");
        cameraWorker.execute(() -> {
            try {
                final String url = PreviewActivator.enable();
                runOnUiThread(() -> {
                    if (generation != previewGeneration || isFinishing() || isDestroyed()) return;
                    previewStarting = false;
                    try {
                        player = new ExoPlayer.Builder(this).build();
                        playerView.setPlayer(player);
                        player.addListener(new Player.Listener() {
                            @Override public void onPlaybackStateChanged(int state) {
                                if (generation != previewGeneration) return;
                                if (state == Player.STATE_READY) status.setText("Live panorama: swipe to look around");
                                else if (state == Player.STATE_BUFFERING) status.setText("Buffering live panorama...");
                            }
                            @Override public void onPlayerError(PlaybackException error) {
                                if (generation != previewGeneration) return;
                                status.setText("Preview error: " + error.getErrorCodeName() + " — " + error.getMessage());
                                mainHandler.post(() -> {
                                    if (generation == previewGeneration) stopPreview();
                                });
                            }
                        });
                        RtspMediaSource.Factory source = new RtspMediaSource.Factory()
                                .setForceUseRtpTcp(true);
                        player.setMediaSource(source.createMediaSource(MediaItem.fromUri(url)));
                        status.setText("Connecting to " + url + "...");
                        player.prepare();
                        player.play();
                    } catch (Exception ex) {
                        stopPreview();
                        status.setText("Preview unavailable: " + ex.getMessage());
                    }
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    if (generation != previewGeneration) return;
                    stopPreview();
                    status.setText("Could not enable preview: " + ex.getMessage());
                });
            }
        });
    }

    /** Immediately release the Android player. Return true if camera viewfinder was started. */
    private boolean stopLocalPreview() {
        boolean active = previewStarting || player != null;
        previewGeneration++;
        previewStarting = false;
        if (previewButton != null) previewButton.setText("Start live panorama preview");
        if (player != null) {
            if (playerView != null) playerView.setPlayer(null);
            player.release();
            player = null;
        }
        return active;
    }

    /** Stop RTSP at the camera, not just in ExoPlayer. */
    private void stopPreview() {
        if (!stopLocalPreview()) return;
        if (status != null) status.setText("Releasing camera viewfinder...");
        cameraWorker.execute(() -> {
            try {
                PreviewActivator.stop();
                runOnUiThread(() -> { if (status != null && !inGallery)
                    status.setText("Preview stopped; camera released"); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (status != null && !inGallery)
                    status.setText("Camera release failed: " + e.getMessage()); });
            }
        });
    }

    private void openGallery(String folderUrl) {
        inGallery = true;
        LinearLayout gallery = screen("Camera gallery");
        Button back = button("Back to camera controls");
        gallery.addView(back);
        back.setOnClickListener(v -> showControls());
        TextView info = label("Loading photos from the camera...", 14);
        info.setTextColor(MUTED);
        gallery.addView(info);
        LinearLayout folders = new LinearLayout(this);
        folders.setOrientation(LinearLayout.VERTICAL);
        gallery.addView(folders);
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        gallery.addView(grid);
        worker.execute(() -> {
            try {
                List<String> links = listDirectory(folderUrl);
                List<String> images = new ArrayList<>();
                List<String> subfolders = new ArrayList<>();
                List<String> videos = new ArrayList<>();
                for (String url : links) {
                    if (url.endsWith("/")) subfolders.add(url);
                    else if (isImage(url)) images.add(url);
                    else if (isVideo(url)) videos.add(url);
                }
                runOnUiThread(() -> {
                    info.setText(images.size() + " photos, " + videos.size() + " videos in this folder. Tap a folder to browse more.");
                    for (String path : subfolders) {
                        Button b = button("Folder: " + filename(path));
                        folders.addView(b);
                        b.setOnClickListener(v -> openGallery(path));
                    }
                    if (images.isEmpty() && subfolders.isEmpty() && videos.isEmpty()) info.setText("No photos found in this folder. Browse other camera folders or verify an SD card is inserted.");
                    for (String url : images) addThumbnail(grid, url);
                    for (String url : videos) {
                        Button videoButton = button("Play video: " + filename(url));
                        folders.addView(videoButton);
                        videoButton.setOnClickListener(v -> openVideo(url));
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> info.setText("Could not load camera gallery: " + e.getMessage()));
            }
        });
    }

    private String filename(String url) {
        String name = url.endsWith("/") ? url.substring(0, url.length()-1) : url;
        int idx = name.lastIndexOf('/');
        return name.substring(idx+1);
    }

    private boolean isImage(String s) {
        String lower = s.toLowerCase(Locale.US);
        return lower.matches(".*\\.(jpg|jpeg|png|webp)(\\?.*)?$");
    }

    private boolean isVideo(String s) {
        String lower = s.toLowerCase(Locale.US);
        return lower.matches(".*\\.(mp4|mov|insv)(\\?.*)?$");
    }

    private List<String> listDirectory(String folderUrl) throws Exception {
        String html = readText(folderUrl);
        Matcher matcher = Pattern.compile("(?i)href\\s*=\\s*[\"']([^\"']+)[\"']").matcher(html);
        List<String> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        URI base = URI.create(folderUrl);
        while (matcher.find()) {
            String href = matcher.group(1);
            if (href.startsWith("?") || href.startsWith("#") || href.equals("../") || href.startsWith("javascript:")) continue;
            URI resolved;
            try { resolved = base.resolve(href.replace("&amp;", "&")); } catch (Exception e) { continue; }
            if (!"192.168.42.1".equals(resolved.getHost())) continue;
            String path = resolved.getPath();
            if (path == null || !path.startsWith("/DCIM/") || path.equals(base.getPath())) continue;
            String value = resolved.toString();
            if (seen.add(value)) results.add(value);
        }
        return results;
    }

    private String readText(String address) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(address).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(8000);
        try (InputStream input = c.getInputStream()) {
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = input.read(buf)) != -1 && data.size() < 1024 * 1024) data.write(buf, 0, n);
            return data.toString("UTF-8");
        } finally { c.disconnect(); }
    }

    private Bitmap loadBitmap(String url, int sampleSize) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(4000);
        c.setReadTimeout(12000);
        try (InputStream input = c.getInputStream()) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sampleSize;
            return BitmapFactory.decodeStream(input, null, opts);
        } finally { c.disconnect(); }
    }

    private void addThumbnail(GridLayout grid, String url) {
        FrameLayout tile = new FrameLayout(this);
        GridLayout.LayoutParams params = new GridLayout.LayoutParams();
        params.width = getResources().getDisplayMetrics().widthPixels / 2 - dp(28);
        params.height = dp(142);
        params.setMargins(dp(3), dp(3), dp(3), dp(3));
        grid.addView(tile, params);
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackgroundColor(Color.rgb(37, 47, 60));
        tile.addView(image, new FrameLayout.LayoutParams(-1, -1));
        TextView caption = label(filename(url), 10);
        caption.setMaxLines(1);
        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        caption.setBackgroundColor(0xB0000000);
        FrameLayout.LayoutParams cap = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        tile.addView(caption, cap);
        tile.setOnClickListener(v -> openImage(url));
        worker.execute(() -> {
            try {
                Bitmap bitmap = loadBitmap(url, 8);
                if (bitmap == null) throw new IOException("Unable to decode photo");
                runOnUiThread(() -> image.setImageBitmap(bitmap));
            } catch (Exception e) {
                runOnUiThread(() -> caption.setText(filename(url) + " (preview unavailable)"));
            }
        });
    }

    private void openVideo(String url) {
        PlayerView view = new PlayerView(this);
        view.setUseController(true);
        ExoPlayer videoPlayer = new ExoPlayer.Builder(this).build();
        view.setPlayer(videoPlayer);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(filename(url))
            .setView(view)
            .setPositiveButton("Close", null)
            .setNeutralButton("Download to phone", (d, which) -> downloadToPhone(url))
            .create();
        dialog.setOnDismissListener(d -> {
            view.setPlayer(null);
            videoPlayer.release();
        });
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, dp(350));
        }
        videoPlayer.setMediaItem(MediaItem.fromUri(url));
        videoPlayer.prepare();
        videoPlayer.play();
    }

    private void openImage(String url) {
        ImageView full = new ImageView(this);
        full.setBackgroundColor(Color.BLACK);
        full.setAdjustViewBounds(true);
        full.setScaleType(ImageView.ScaleType.FIT_CENTER);
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle(filename(url))
            .setView(full)
            .setPositiveButton("Close", null)
            .setNeutralButton("Download to phone", (d, which) -> downloadToPhone(url))
            .create();
        dialog.show();
        worker.execute(() -> {
            try {
                Bitmap image = loadBitmap(url, 2);
                if (image == null) throw new IOException("Unsupported photo format");
                runOnUiThread(() -> { if (dialog.isShowing()) full.setImageBitmap(image); });
            } catch (Exception e) {
                runOnUiThread(() -> { if (dialog.isShowing()) dialog.setTitle("Photo error: " + e.getMessage()); });
            }
        });
    }

    /** Save the original camera file byte-for-byte, not a screenshot or compressed thumbnail. */
    private void notifyDownload(String message) {
        runOnUiThread(() -> {
            if (status != null) status.setText(message);
            android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
        });
    }

    private void downloadToPhone(String address) {
        try {
            URI uri = URI.create(address);
            if (!"http".equalsIgnoreCase(uri.getScheme()) || !HOST.equals(uri.getHost()) ||
                uri.getPath() == null || !uri.getPath().startsWith("/DCIM/")) {
                throw new IOException("Unexpected camera file address");
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                pendingDownloadUrl = address;
                Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                save.addCategory(Intent.CATEGORY_OPENABLE);
                save.setType(mimeType(filename(address)));
                save.putExtra(Intent.EXTRA_TITLE, safeFilename(address));
                startActivityForResult(save, SAVE_FILE_REQUEST);
            } else {
                status.setText("Downloading " + safeFilename(address) + "...");
                worker.execute(() -> saveToDownloads(address));
            }
        } catch (Exception ex) {
            notifyDownload("Download unavailable: " + ex.getMessage());
        }
    }

    private String safeFilename(String address) {
        String path = URI.create(address).getPath();
        String name = path.substring(path.lastIndexOf('/') + 1);
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private String mimeType(String filename) {
        String n = filename.toLowerCase(Locale.US);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mov")) return "video/quicktime";
        return "application/octet-stream";
    }

    private void saveToDownloads(String address) {
        Uri item = null;
        try {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, safeFilename(address));
            values.put(MediaStore.MediaColumns.MIME_TYPE, mimeType(safeFilename(address)));
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/YI360Remote");
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
            item = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (item == null) throw new IOException("Could not create file in Downloads");
            try (OutputStream output = resolver.openOutputStream(item)) {
                if (output == null) throw new IOException("Could not open destination file");
                copyCameraFile(address, output);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            resolver.update(item, ready, null, null);
            notifyDownload("Saved to Downloads/YI360Remote: " + safeFilename(address));
        } catch (Exception ex) {
            if (item != null) getContentResolver().delete(item, null, null);
            notifyDownload("Download failed: " + ex.getMessage());
        }
    }

    private void copyCameraFile(String address, OutputStream output) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(30000);
        try {
            if (connection.getResponseCode() != 200)
                throw new IOException("Camera HTTP " + connection.getResponseCode());
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[65536];
                int n;
                while ((n = input.read(buffer)) != -1) output.write(buffer, 0, n);
                output.flush();
            }
        } finally { connection.disconnect(); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SAVE_FILE_REQUEST) return;
        String url = pendingDownloadUrl;
        pendingDownloadUrl = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null || url == null) return;
        Uri destination = data.getData();
        status.setText("Downloading " + safeFilename(url) + "...");
        worker.execute(() -> {
            try (OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
                if (output == null) throw new IOException("Could not open selected file");
                copyCameraFile(url, output);
                notifyDownload("Saved to phone: " + safeFilename(url));
            } catch (Exception e) {
                notifyDownload("Download failed: " + e.getMessage());
            }
        });
    }

    private void send(int command, String label) {
        // If preview is running, closing the player alone does NOT free the camera.
        final boolean mustStopViewfinder = stopLocalPreview();
        status.setText(mustStopViewfinder ? "Stopping viewfinder before " + label.toLowerCase(Locale.US) + "..." : label + "...");
        cameraWorker.execute(() -> {
            String result;
            try {
                if (mustStopViewfinder) {
                    // This runs after any in-flight start request, and before capture.
                    PreviewActivator.stop();
                }
                // Use the same robust JSON framing as preview activation (camera may omit newline).
                PreviewActivator.command(command);
                result = label + " accepted";
                if (command == 513 || command == 514) {
                    runOnUiThread(() -> {
                        recording = command == 513;
                        if (recordButton != null) recordButton.setText(recording ? "STOP VIDEO" : "START VIDEO");
                    });
                }
            } catch (Exception e) {
                result = "Camera error: " + e.getMessage();
            }
            String finalResult = result;
            runOnUiThread(() -> { if (status != null) status.setText(finalResult); });
        });
    }

    private void write(OutputStream out, JSONObject message) throws Exception {
        out.write((message.toString() + "\n").getBytes("UTF-8"));
        out.flush();
    }

    private JSONObject readFor(InputStream in, int messageId) throws Exception {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        long until = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < until) {
            int ch = in.read();
            if (ch < 0) throw new EOFException("Camera disconnected");
            if (ch == '\n') {
                if (line.size() > 0) {
                    JSONObject response = new JSONObject(line.toString("UTF-8").trim());
                    if (response.optInt("msg_id", -1) == messageId) return response;
                }
                line.reset();
            } else if (line.size() < 16384) line.write(ch);
        }
        throw new IOException("No response for command " + messageId);
    }

    @Override public void onBackPressed() {
        if (inGallery) { showControls(); return; }
        super.onBackPressed();
    }

    @Override protected void onStop() {
        stopPreview();
        super.onStop();
    }

    @Override protected void onDestroy() {
        stopPreview();
        cameraWorker.shutdown(); // Allow queued STOP_VF / STOP_SESSION to finish.
        worker.shutdownNow();
        super.onDestroy();
    }
}
