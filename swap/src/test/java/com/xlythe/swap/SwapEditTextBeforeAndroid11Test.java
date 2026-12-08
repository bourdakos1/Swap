package com.xlythe.swap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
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
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.Duration;

/**
 * Before Android 11 the window is panned for the keyboard, and a floating keyboard doesn't say that
 * it's open, so a panel waits for the keyboard the text field asked for, and closes once nothing
 * has moved for a while. As the app leaves the screen, the window can see the keyboard close before
 * the activity saves its state.
 */
@RunWith(RobolectricTestRunner.class)
@Config(minSdk = 28, maxSdk = 29, qualifiers = "w411dp-h914dp-mdpi")
public class SwapEditTextBeforeAndroid11Test {
    // A three-button navigation bar's height, at mdpi.
    private static final int NAVIGATION_BAR = 48;

    // A keyboard's height, at mdpi, above the navigation bar.
    private static final int KEYBOARD = 300;

    @Before
    public void setUp() {
        // Each test starts as a new process on a device where the keyboard hasn't opened yet. The
        // preferences file is read and written at once, in place of on the worker thread.
        KeyboardHeights.setExecutor(Runnable::run);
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

    @Test
    public void theFieldIsShownWhereTheContainerPutsIt() {
        // The window pans to show the cursor, which asks to be shown as the keyboard opens, often
        // in the frame where the container grows for the keyboard. Shown from where the field was
        // before the container grew, the field would be lifted once by the container and again by
        // the pan.
        SwapTestActivity activity = start();
        activity.editText.requestFocus();
        settleFor(1000);
        activity.fieldBottomsWhenShown.clear();

        activity.editText.setWindowInsetsForTest(insets(NAVIGATION_BAR, NAVIGATION_BAR + KEYBOARD));
        activity.editText.requestRectangleOnScreen(new Rect(0, 0, 1, activity.editText.getHeight()));
        settleFor(1000);

        int keyboardTop = windowHeight(activity) - NAVIGATION_BAR - KEYBOARD;
        assertEquals(keyboardTop, bottomOf(activity.editText));
        assertFalse(activity.fieldBottomsWhenShown.isEmpty());
        for (int bottom : activity.fieldBottomsWhenShown) {
            assertEquals(keyboardTop, bottom);
        }
    }

    @Test
    public void aKeyboardThatClosesAsTheAppLeavesIsSavedAsOpen() {
        // The keyboard closes a moment before the window hears that it lost the focus: up to 160 ms
        // before it on the API 19 emulator.
        ActivityController<SwapTestActivity> controller = startController();
        SwapTestActivity activity = controller.get();
        openKeyboard(activity);

        activity.editText.setWindowInsetsForTest(insets(NAVIGATION_BAR));
        settleFor(160);
        controller.windowFocusChanged(false);
        settleFor(16);

        assertTrue(saved(activity).mKeyboardOpen);
    }

    @Test
    public void aKeyboardThatClosesAfterTheAppLeftIsSavedAsOpen() {
        ActivityController<SwapTestActivity> controller = startController();
        SwapTestActivity activity = controller.get();
        openKeyboard(activity);

        controller.windowFocusChanged(false);
        settleFor(1340);
        activity.editText.setWindowInsetsForTest(insets(NAVIGATION_BAR));
        settleFor(100);

        assertTrue(saved(activity).mKeyboardOpen);
    }

    @Test
    public void aKeyboardClosedBeforeTheAppLeftIsSavedAsClosed() {
        // Closed by the keyboard's own button, say, which leaves the field focused.
        ActivityController<SwapTestActivity> controller = startController();
        SwapTestActivity activity = controller.get();
        openKeyboard(activity);

        activity.editText.setWindowInsetsForTest(insets(NAVIGATION_BAR));
        settleFor(300);
        controller.windowFocusChanged(false);
        settleFor(16);

        assertTrue(activity.editText.isFocused());
        assertFalse(saved(activity).mKeyboardOpen);
    }

    private static void openKeyboard(SwapTestActivity activity) {
        activity.editText.requestFocus();
        activity.editText.setWindowInsetsForTest(insets(NAVIGATION_BAR, NAVIGATION_BAR + KEYBOARD));
        settleFor(1000);
        assertTrue(activity.editText.getKeyboardVisibility());
    }

    private static SwapEditText.SavedState saved(SwapTestActivity activity) {
        return (SwapEditText.SavedState) activity.editText.onSaveInstanceState();
    }

    private static SwapTestActivity startWithPanel() {
        SwapTestActivity activity = start();
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settleFor(1000);
        return activity;
    }

    private static SwapTestActivity start() {
        return startController().get();
    }

    private static ActivityController<SwapTestActivity> startController() {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), SwapTestActivity.class);
        // With the window focused, as it is when someone taps the field.
        ActivityController<SwapTestActivity> controller =
                Robolectric.buildActivity(SwapTestActivity.class, intent).setup().windowFocusChanged(true);
        controller.get().editText.setWindowInsetsForTest(insets(NAVIGATION_BAR));
        settleFor(1000);
        return controller;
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
        return insets(navigationBar, 0);
    }

    private static WindowInsetsCompat insets(int navigationBar, int keyboard) {
        return new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navigationBar))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0)
                .build();
    }
}
