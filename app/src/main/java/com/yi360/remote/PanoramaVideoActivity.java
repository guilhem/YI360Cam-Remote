package com.yi360.remote;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Full-height 360 video player. Media3 renders equirectangular video as touch-controlled panorama. */
public class PanoramaVideoActivity extends Activity {
    private PlayerView view;
    private ExoPlayer player;
    private String url;
    private TextView status;
    private final ExecutorService download = Executors.newSingleThreadExecutor();
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        url = getIntent().getStringExtra("camera_url");
        if (url == null) { finish(); return; }
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff101820); setContentView(root);
        status = new TextView(this); status.setTextColor(Color.WHITE); status.setTextSize(14);
        status.setPadding(12, 12, 12, 12); status.setText("Loading 360 video: " + MediaTransfer.name(url));
        root.addView(status);
        view = (PlayerView)getLayoutInflater().inflate(R.layout.preview_player, root, false);
        view.setUseController(true); view.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS);
        view.setKeepScreenOn(true);
        root.addView(view, new LinearLayout.LayoutParams(-1, 0, 1));
        TextView hint = new TextView(this); hint.setTextColor(Color.LTGRAY);
        hint.setText("Drag to look around • Use playback bar to pause and seek");
        hint.setPadding(12, 12, 12, 12); root.addView(hint);
        Button save = new Button(this); save.setText("Save original video to DCIM/Yi360"); root.addView(save);
        save.setOnClickListener(v -> download.execute(() -> {
            try {
                boolean result = MediaTransfer.save(this, url, null);
                runOnUiThread(() -> Toast.makeText(this, result ? "Saved in DCIM/Yi360" : "Already downloaded", Toast.LENGTH_LONG).show());
            } catch (Exception ex) { runOnUiThread(() -> Toast.makeText(this, "Download failed: " + ex.getMessage(), Toast.LENGTH_LONG).show()); }
        }));
        Button back = new Button(this); back.setText("Back to gallery"); root.addView(back); back.setOnClickListener(v -> finish());
        try {
            MediaTransfer.validate(url);
            player = new ExoPlayer.Builder(this).build(); view.setPlayer(player);
            player.addListener(new Player.Listener() {
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_READY) status.setText("360 video • " + MediaTransfer.name(url));
                }
                @Override public void onPlayerError(PlaybackException error) {
                    status.setText("Video playback error: " + error.getErrorCodeName() + " • " + error.getMessage());
                }
            });
            player.setMediaItem(MediaItem.fromUri(url)); player.prepare(); player.play();
        } catch (Exception ex) { status.setText("Could not open video: " + ex.getMessage()); }
    }
    @Override protected void onStop() {
        if (player != null) { view.setPlayer(null); player.release(); player = null; }
        super.onStop();
    }
    @Override protected void onDestroy() { download.shutdown(); super.onDestroy(); }
}
