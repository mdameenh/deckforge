package com.deckforge.deck;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;

import androidx.activity.ComponentActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.tasks.components.containers.Category;
import com.google.mediapipe.tasks.components.containers.Landmark;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.core.Delegate;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Camera and hand tracking. It knows nothing about what the PC does with the data.
 * One instance per switching on: start() once, stop() once.
 */
final class HandTracker {
    interface Listener {
        /** Called on the tracking thread for every analysed frame. */
        void onFrame(JSONObject message);
        void onStatus(String status);
    }

    private final ComponentActivity activity;
    private final Listener listener;
    private final boolean useCpu;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean stopped;

    // Main thread only.
    private ProcessCameraProvider provider;
    private ImageAnalysis analysis;

    // Tracking thread only (the GPU delegate requires one thread).
    private HandLandmarker landmarker;
    private String delegate = "CPU";
    private long lastTimestamp, windowStart;
    private int frames, sequence;

    HandTracker(ComponentActivity activity, boolean useCpu, Listener listener) {
        this.activity = activity;
        this.useCpu = useCpu;
        this.listener = listener;
    }

    void start() {
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    if (!useCpu) {
                        try {
                            landmarker = build(Delegate.GPU);
                            delegate = "GPU";
                        } catch (RuntimeException e) {
                            Log.w("DeckForge", "GPU tracking failed", e);
                        }
                    }
                    if (landmarker == null) landmarker = build(Delegate.CPU);
                } catch (RuntimeException e) {
                    listener.onStatus("Tracker failed: " + e.getMessage());
                }
            }
        });
        final ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(activity);
        future.addListener(new Runnable() {
            @Override public void run() {
                if (stopped) return;
                try {
                    analysis = new ImageAnalysis.Builder()
                            .setResolutionSelector(new ResolutionSelector.Builder()
                                    .setResolutionStrategy(new ResolutionStrategy(new Size(640, 480),
                                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                                    .build())
                            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .build();
                    analysis.setAnalyzer(worker, new ImageAnalysis.Analyzer() {
                        @Override public void analyze(ImageProxy image) {
                            process(image);
                        }
                    });
                    provider = future.get();
                    provider.bindToLifecycle(activity, CameraSelector.DEFAULT_FRONT_CAMERA, analysis);
                } catch (Exception e) {
                    listener.onStatus("Camera failed: " + e.getMessage());
                }
            }
        }, activity.getMainExecutor());
    }

    /** Releases the camera. */
    void stop() {
        stopped = true;
        if (analysis != null) analysis.clearAnalyzer();
        if (provider != null && analysis != null) provider.unbind(analysis);
        worker.execute(new Runnable() {
            @Override public void run() {
                if (landmarker != null) landmarker.close();
                landmarker = null;
            }
        });
        worker.shutdown();
    }

    private HandLandmarker build(Delegate with) {
        return HandLandmarker.createFromOptions(activity,
                HandLandmarker.HandLandmarkerOptions.builder()
                        .setBaseOptions(BaseOptions.builder()
                                .setModelAssetPath("hand_landmarker.task")
                                .setDelegate(with)
                                .build())
                        .setRunningMode(RunningMode.VIDEO)
                        .setNumHands(2)
                        .build());
    }

    private void process(ImageProxy image) {
        try {
            if (stopped || landmarker == null) return;
            Bitmap raw = image.toBitmap();
            Matrix m = new Matrix();
            m.postRotate(image.getImageInfo().getRotationDegrees());
            m.postScale(-1, 1); // mirrored, as MediaPipe's left/right labels expect
            Bitmap frame = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
            lastTimestamp = Math.max(SystemClock.uptimeMillis(), lastTimestamp + 1);
            HandLandmarkerResult result =
                    landmarker.detectForVideo(new BitmapImageBuilder(frame).build(), lastTimestamp);
            listener.onFrame(message(result, frame.getWidth(), frame.getHeight()));
            frames++;
            long now = SystemClock.elapsedRealtime();
            if (now - windowStart >= 1000) {
                if (windowStart > 0) {
                    listener.onStatus(delegate + " " + Math.round(frames * 1000f / (now - windowStart)) + " fps, "
                            + result.landmarks().size() + " hand(s)");
                }
                windowStart = now;
                frames = 0;
            }
        } catch (JSONException e) {
            Log.w("DeckForge", "bad landmark value", e);
        } finally {
            image.close();
        }
    }

    // Seen on a real phone: MediaPipe's labels came out the wrong way round with this camera path.
    private static String swapped(String side) {
        return side.equals("Left") ? "Right" : "Left";
    }

    private static double rounded(float value) {
        return Math.round(value * 10000) / 10000.0;
    }

    private static JSONArray point(float x, float y, float z) throws JSONException {
        return new JSONArray().put(rounded(x)).put(rounded(y)).put(rounded(z));
    }

    private JSONObject message(HandLandmarkerResult result, int width, int height) throws JSONException {
        JSONArray hands = new JSONArray();
        for (int i = 0; i < result.landmarks().size(); i++) {
            Category side = result.handedness().get(i).get(0);
            JSONArray inImage = new JSONArray();
            for (NormalizedLandmark p : result.landmarks().get(i)) inImage.put(point(p.x(), p.y(), p.z()));
            JSONArray inWorld = new JSONArray();
            for (Landmark p : result.worldLandmarks().get(i)) inWorld.put(point(p.x(), p.y(), p.z()));
            hands.put(new JSONObject().put("side", swapped(side.categoryName())).put("score", rounded(side.score()))
                    .put("image", inImage).put("world", inWorld));
        }
        return new JSONObject().put("type", "hands").put("seq", ++sequence).put("t", lastTimestamp)
                .put("image", new JSONObject().put("width", width).put("height", height).put("mirrored", true))
                .put("hands", hands);
    }
}
