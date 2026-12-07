package com.xlythe.swap;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Point;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.UiThread;
import androidx.annotation.VisibleForTesting;
import androidx.core.os.UserManagerCompat;

import java.util.HashMap;
import java.util.Map;

/**
 * The keyboard's height above the navigation bar, by display size, from the last time it was open
 * on a display that size. The display's size changes with its orientation and when a foldable
 * folds, as the keyboard's height does, but not when a split screen is resized.
 *
 * <p>The heights are also kept in a preferences file of the library's own, so the first panel in a
 * new process takes the keyboard's place even before the keyboard has opened. The file is written
 * only when the keyboard comes to rest at a height it didn't have before, not on every frame.
 */
@UiThread
final class KeyboardHeights {
    /** The preferences file the heights are kept in, named for the library. */
    @VisibleForTesting
    static final String PREFERENCES = "com.xlythe.swap";

    /** The heights measured in this process, by display size. */
    private static final Map<Point, Integer> sHeights = new HashMap<>();

    private KeyboardHeights() {}

    /** Starts reading the preferences file, so it's in memory before a panel needs a height. */
    static void preload(View view) {
        preferences(view);
    }

    /**
     * Returns the keyboard's last height on a display this size, or 0 if none is known.
     *
     * @param min the least height a panel can take
     * @param max the greatest height a panel can take in this window
     */
    static int get(View view, Point display, int min, int max) {
        Integer height = sHeights.get(display);
        if (height != null) return height;
        SharedPreferences preferences = preferences(view);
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
        SharedPreferences preferences = preferences(view);
        if (preferences == null || preferences.getInt(key(display), 0) == height) return;
        preferences.edit().putInt(key(display), height).apply();
    }

    /** Forgets the heights measured in this process, as a new process starts without them. */
    @VisibleForTesting
    static void forget() {
        sHeights.clear();
    }

    /** Returns the preference that holds the height on a display this size. */
    @VisibleForTesting
    static String key(Point display) {
        return display.x + "x" + display.y;
    }

    /** Returns the preferences file, or null where it can't be read. */
    @Nullable
    private static SharedPreferences preferences(View view) {
        // A layout preview has no storage, and the app's storage can't be read until the user has
        // unlocked the device after it started.
        Context context = view.getContext();
        if (view.isInEditMode() || !UserManagerCompat.isUserUnlocked(context)) return null;
        return context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}
