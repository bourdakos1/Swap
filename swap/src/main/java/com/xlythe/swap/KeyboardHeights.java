package com.xlythe.swap;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Point;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.UiThread;
import androidx.annotation.VisibleForTesting;
import androidx.annotation.WorkerThread;
import androidx.core.os.UserManagerCompat;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * The keyboard's height above the navigation bar, by display size, from the last time it was open
 * on a display that size. The display's size changes with its orientation and when a foldable
 * folds, as the keyboard's height does, but not when a split screen is resized.
 *
 * <p>The heights are also kept in a preferences file of the library's own, so the first panel in a
 * new process takes the keyboard's place even before the keyboard has opened. The file is written
 * only when the keyboard comes to rest at a height it didn't have before, not on every frame.
 *
 * <p>The file is opened, read and written only on a worker thread: even opening it touches the disk,
 * which an app's StrictMode policy may forbid on the UI thread. A panel that opens before the file
 * has loaded takes a typical keyboard's height, as it would without the file.
 */
@UiThread
final class KeyboardHeights {
    /** The preferences file the heights are kept in, named for the library. */
    @VisibleForTesting
    static final String PREFERENCES = "com.xlythe.swap";

    /** How long the worker thread waits for more work before it ends. */
    private static final long WORKER_KEEP_ALIVE_SECONDS = 5;

    /** Opens, reads and writes the preferences file, one task at a time and in order. */
    private static final Executor WORKER = newWorker();

    /** The heights measured in this process, by display size. */
    private static final Map<Point, Integer> sHeights = new HashMap<>();

    /** Where the preferences file is read and written. The worker, except in tests. */
    private static Executor sExecutor = WORKER;

    /** The preferences file once it's in memory, or null until then. Set on the worker thread. */
    @Nullable
    private static volatile SharedPreferences sPreferences;

    /** True once the preferences file has been sent for, so it's loaded once. */
    private static boolean sLoading;

    private KeyboardHeights() {}

    /** Starts loading the preferences file, so it's in memory before a panel needs a height. */
    static void preload(View view) {
        if (sLoading || !canRead(view)) return;
        sLoading = true;
        Context context = view.getContext().getApplicationContext();
        sExecutor.execute(() -> sPreferences = load(context));
    }

    /**
     * Returns the keyboard's last height on a display this size, or 0 if none is known yet.
     *
     * @param min the least height a panel can take
     * @param max the greatest height a panel can take in this window
     */
    static int get(View view, Point display, int min, int max) {
        Integer height = sHeights.get(display);
        if (height != null) return height;
        // Only a file that's already in memory is read here, so the UI thread never waits on the disk.
        SharedPreferences preferences = sPreferences;
        if (preferences == null) return 0;
        // An earlier process may have had other limits, such as before the display's density was
        // changed, so a height outside today's is ignored rather than stretched to fit.
        int saved = preferences.getInt(key(display), 0);
        return saved >= min && saved <= max ? saved : 0;
    }

    /** Remembers the keyboard's height at rest on a display this size. */
    static void put(View view, Point display, int height) {
        Integer old = sHeights.put(display, height);
        if (old != null && old == height) return;
        preload(view);
        if (!sLoading) return;
        String key = key(display);
        // Runs after the load, which went to the same thread first.
        sExecutor.execute(() -> save(key, height));
    }

    /** Forgets the heights measured in this process, as a new process starts without them. */
    @VisibleForTesting
    static void forget() {
        sHeights.clear();
        sPreferences = null;
        sLoading = false;
    }

    /** Reads and writes the preferences file with {@code executor}, or the worker thread if null. */
    @VisibleForTesting
    static void setExecutor(@Nullable Executor executor) {
        sExecutor = executor != null ? executor : WORKER;
    }

    /** Returns the preference that holds the height on a display this size. */
    @VisibleForTesting
    static String key(Point display) {
        return display.x + "x" + display.y;
    }

    /** Returns true if the preferences file can be read for {@code view}. */
    private static boolean canRead(View view) {
        // A layout preview has no storage, and the app's storage can't be read until the user has
        // unlocked the device after it started.
        return !view.isInEditMode() && UserManagerCompat.isUserUnlocked(view.getContext());
    }

    /** Opens the preferences file and waits until it's in memory. */
    @WorkerThread
    private static SharedPreferences load(Context context) {
        SharedPreferences preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
        // Blocks until the file has loaded, so the UI thread finds it in memory.
        preferences.getAll();
        return preferences;
    }

    /** Saves the keyboard's height under {@code key}, unless the file already has it. */
    @WorkerThread
    private static void save(String key, int height) {
        SharedPreferences preferences = sPreferences;
        if (preferences == null || preferences.getInt(key, 0) == height) return;
        preferences.edit().putInt(key, height).apply();
    }

    /** Returns a single worker thread that ends after a few idle seconds. */
    private static Executor newWorker() {
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1,
                WORKER_KEEP_ALIVE_SECONDS, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                runnable -> {
                    Thread thread = new Thread(runnable, "Swap keyboard heights");
                    thread.setDaemon(true);
                    return thread;
                });
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }
}
