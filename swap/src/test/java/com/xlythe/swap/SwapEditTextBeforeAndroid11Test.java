package com.xlythe.swap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.os.Looper;
import android.view.View;

import androidx.core.graphics.Insets;
import androidx.core.view.WindowInsetsCompat;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Duration;

/**
 * Before Android 11 a floating keyboard doesn't say that it's open, so a panel waits for the
 * keyboard the text field asked for, and closes once nothing has moved for a while.
 */
@RunWith(RobolectricTestRunner.class)
@Config(minSdk = 28, maxSdk = 29, qualifiers = "w411dp-h914dp-mdpi")
public class SwapEditTextBeforeAndroid11Test {
    // A three-button navigation bar's height, at mdpi.
    private static final int NAVIGATION_BAR = 48;

    @Before
    public void setUp() {
        // Each test starts as a new process on a device where the keyboard hasn't opened yet.
        KeyboardHeights.forget();
        RuntimeEnvironment.getApplication()
                .getSharedPreferences(KeyboardHeights.PREFERENCES, Context.MODE_PRIVATE)
                .edit().clear().apply();
    }

    @Test
    public void aPanelNoKeyboardCoversClosesAfterAWait() {
        SwapTestActivity activity = startWithPanel();

        activity.editText.requestFocus();
        settleFor(400);
        assertTrue(activity.editText.getFragmentVisibility());
        settleFor(200);

        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void theWaitStartsOverWhenTheWindowMoves() {
        // As it does for a keyboard that's slow to start.
        SwapTestActivity activity = startWithPanel();

        activity.editText.requestFocus();
        settleFor(400);
        activity.editText.setWindowInsetsForTest(insets(0));
        settleFor(400);
        assertTrue(activity.editText.getFragmentVisibility());
        settleFor(200);

        assertFalse(activity.editText.getFragmentVisibility());
    }

    private static SwapTestActivity startWithPanel() {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), SwapTestActivity.class);
        // With the window focused, as it is when someone taps the field.
        SwapTestActivity activity = Robolectric.buildActivity(SwapTestActivity.class, intent)
                .setup().windowFocusChanged(true).get();
        activity.editText.setWindowInsetsForTest(insets(NAVIGATION_BAR));
        settleFor(1000);
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settleFor(1000);
        return activity;
    }

    /** Runs the layout passes and anything posted for the next {@code millis} milliseconds. */
    private static void settleFor(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private static int windowHeight(SwapTestActivity activity) {
        return activity.editText.getRootView().getHeight();
    }

    private static int bottomOf(View view) {
        int[] location = new int[2];
        view.getLocationInWindow(location);
        return location[1] + view.getHeight();
    }

    private static WindowInsetsCompat insets(int navigationBar) {
        return new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigationBar))
                .build();
    }
}
