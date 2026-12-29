package com.marketdesk.pos;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;

final class ScanFeedback {
    static final int CHIME = 0, BEEP = 1;
    static final String[] NAMES = {"Chime", "Beep", "Soft Tick", "Double Beep", "Glass Pop", "Register Ding", "Digital Ping"};
    private static final int[] SAMPLES = {R.raw.scan_chime, R.raw.scan_beep, R.raw.scan_soft_tick,
            R.raw.scan_double_beep, R.raw.scan_glass_pop, R.raw.scan_register_ding, R.raw.scan_digital_ping};
    private static final int[] ids = new int[SAMPLES.length];
    private static final boolean[] loaded = new boolean[SAMPLES.length];
    private static SoundPool pool;
    private static int pendingPreview = -1;

    private ScanFeedback() {}

    static synchronized void preload(Context context) {
        if (pool != null) return;
        try {
            AudioAttributes audio = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            pool = new SoundPool.Builder().setMaxStreams(1).setAudioAttributes(audio).build();
            pool.setOnLoadCompleteListener(ScanFeedback::sampleLoaded);
            for (int i = 0; i < SAMPLES.length; i++) {
                ids[i] = pool.load(context.getApplicationContext(), SAMPLES[i], 1);
            }
        } catch (RuntimeException error) {
            if (pool != null) pool.release();
            pool = null;
            java.util.Arrays.fill(loaded, false);
        }
    }

    static int tone(int value) { return value >= 0 && value < SAMPLES.length ? value : CHIME; }

    private static synchronized void sampleLoaded(SoundPool source, int id, int status) {
        if (source != pool || status != 0) return;
        for (int i = 0; i < ids.length; i++) {
            if (id == ids[i]) {
                loaded[i] = true;
                if (pendingPreview == i) {
                    pendingPreview = -1;
                    playLoaded(i);
                }
            }
        }
    }

    static synchronized void preview(Context context, int value) {
        preload(context);
        int index = tone(value);
        pendingPreview = -1;
        if (pool == null) { play(context, index); return; }
        if (loaded[index]) playLoaded(index);
        else pendingPreview = index;
    }

    private static boolean playLoaded(int index) {
        return pool != null && loaded[index] && pool.play(ids[index], .9f, .9f, 1, 0, 1f) != 0;
    }

    static synchronized void play(Context context, int value) {
        preload(context);
        int index = tone(value);
        if (playLoaded(index)) return;
        // An immediate first scan can arrive before the packaged sample has finished loading.
        ToneGenerator fallback = null;
        try {
            fallback = new ToneGenerator(AudioManager.STREAM_MUSIC, 80);
            fallback.startTone(ToneGenerator.TONE_PROP_BEEP, 135);
            new Handler(Looper.getMainLooper()).postDelayed(fallback::release, 220);
        } catch (RuntimeException ignored) {
            if (fallback != null) fallback.release();
        }
    }
}
