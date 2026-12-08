package com.xlythe.swap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;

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
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowInputMethodManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The text field sits on the keyboard, on a panel in the keyboard's place, or on the navigation bar,
 * whether the app pads its layout for those or leaves the bottom of the window to the container.
 */
@RunWith(RobolectricTestRunner.class)
@Config(minSdk = 30, qualifiers = "w411dp-h914dp-mdpi")
public class SwapEditTextTest {
    // A three-button navigation bar's height, at mdpi.
    private static final int NAVIGATION_BAR = 48;

    // The keyboard's inset from the bottom of the window, navigation bar included.
    private static final int KEYBOARD = 400;

    // A panel's least height, at mdpi.
    private static final int MIN_PANEL = 200;

    @Before
    public void setUp() {
        // Each test starts as a new process on a device where the keyboard hasn't opened yet. The
        // preferences file is read and written at once, in place of on the worker thread.
        KeyboardHeights.setExecutor(Runnable::run);
        KeyboardHeights.forget();
        preferences().edit().clear().apply();
    }

    @Test
    public void aLayoutThatLeavesTheBottomToTheContainerSitsOnTheNavigationBar() {
        SwapTestActivity activity = start(0);

        show(activity, insets(0));

        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void aLayoutThatLeavesTheBottomToTheContainerSitsOnTheKeyboard() {
        SwapTestActivity activity = start(0);

        show(activity, insets(KEYBOARD));

        // Not a navigation bar lower, under the keyboard's top edge.
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
    }

    @Test
    public void aLayoutPaddedForTheNavigationBarSitsOnTheKeyboard() {
        SwapTestActivity activity = start(NAVIGATION_BAR);

        show(activity, insets(KEYBOARD));

        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
    }

    @Test
    public void aLayoutPaddedForTheKeyboardGetsNoRoomForItAgain() {
        SwapTestActivity activity = start(KEYBOARD);

        show(activity, insets(KEYBOARD));

        // Not a keyboard's height higher, floating over blank space.
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
        assertEquals(0, activity.container.getHeight());
    }

    @Test
    public void aPanelTakesTheKeyboardsPlaceWithoutMovingTheTextField() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));

        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
        // The panel's content keeps clear of the navigation bar.
        assertEquals(NAVIGATION_BAR, activity.container.getPaddingBottom());
    }

    @Test
    public void beforeTheKeyboardHasOpenedAPanelTakesATypicalKeyboardsHeight() {
        SwapTestActivity activity = start(0);
        show(activity, insets(0));

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        int typical = activity.getResources().getDimensionPixelSize(R.dimen.keyboard_height);
        assertEquals(windowHeight(activity) - NAVIGATION_BAR - typical, bottomOf(activity.editText));
    }

    @Test
    public void theKeyboardOpeningOverAPanelClosesItOnceItCoversIt() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));

        activity.editText.requestFocus();
        activity.editText.onShowKeyboardResult(InputMethodManager.RESULT_SHOWN);
        settle();
        // Until the keyboard is up, the panel holds the text field where it is.
        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));

        show(activity, insets(KEYBOARD));

        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
    }

    @Test
    public void whenTheKeyboardClosesOnItsOwnTheTextFieldFollowsItDown() {
        // As with predictive back, which closes the keyboard without a key event the field sees.
        SwapTestActivity activity = start(0);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));

        show(activity, insets(0));

        assertTrue(activity.editText.hasFocus());
        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void openingAPanelTakesTheFocusFromTheOnlyFocusableField() {
        SwapTestActivity activity = start(0);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        // Taking the focus back would reopen the keyboard over the panel.
        assertFalse(activity.editText.hasFocus());
        assertTrue(activity.editText.getFragmentVisibility());
    }

    @Test
    public void backClosesAnOpenPanel() {
        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        assertFalse(activity.getOnBackPressedDispatcher().hasEnabledCallbacks());

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();
        assertTrue(activity.getOnBackPressedDispatcher().hasEnabledCallbacks());

        activity.getOnBackPressedDispatcher().onBackPressed();
        settle();

        assertFalse(activity.editText.getFragmentVisibility());
        assertFalse(activity.isFinishing());
        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void aPanelStaysOpenWhenTheActivityIsRecreated() {
        ActivityController<SwapTestActivity> controller = controller(0);
        SwapTestActivity activity = controller.get();
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));

        controller.recreate();
        SwapTestActivity recreated = controller.get();
        show(recreated, insets(0));

        assertTrue(recreated.editText.getFragmentVisibility());
        // The keyboard's height in a window this size, from before the recreation.
        assertEquals(windowHeight(recreated) - KEYBOARD, bottomOf(recreated.editText));

        // Back closes it, and it leaves nothing behind in the container.
        recreated.getOnBackPressedDispatcher().onBackPressed();
        settle();
        assertFalse(recreated.editText.getFragmentVisibility());
        assertNull(recreated.getSupportFragmentManager().findFragmentById(R.id.container));
        assertFalse(recreated.isFinishing());
        controller.pause().stop().destroy();
    }

    @Test
    @Config(shadows = ShadowIgnoresUnfocusedWindows.class)
    public void theKeyboardOpenWhenTheActivityIsRecreatedOpensAgain() {
        ActivityController<SwapTestActivity> controller = controller(0);
        SwapTestActivity activity = controller.get();
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));
        // Only a request made after the recreation counts.
        imm(activity).hideSoftInputFromWindow(activity.editText.getWindowToken(), 0);

        controller.recreate();
        SwapTestActivity recreated = controller.get();
        assertTrue(recreated.editText.isFocused());
        settle();

        assertTrue(shadowOf(imm(recreated)).isSoftInputVisible());
        controller.pause().stop().destroy();
    }

    @Test
    public void theSavedStateComesBackThroughAParcelWithTheGivenClassLoader() {
        SwapTestActivity activity = start(0);
        activity.editText.setText("Saved text");
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));
        Parcelable saved = activity.editText.onSaveInstanceState();

        Parcel parcel = Parcel.obtain();
        parcel.writeParcelable(saved, 0);
        parcel.setDataPosition(0);
        RecordingClassLoader loader = new RecordingClassLoader(SwapEditText.class.getClassLoader());
        Parcelable read = parcel.readParcelable(loader);
        parcel.recycle();

        assertTrue(((SwapEditText.SavedState) read).mKeyboardOpen);
        // The TextView's own state, inside ours, was read with the same loader.
        assertTrue(loader.loaded.contains(TextView.class.getName() + "$SavedState"));
        activity.editText.setText("");
        activity.editText.onRestoreInstanceState(read);
        assertEquals("Saved text", activity.editText.getText().toString());
    }

    @Test
    public void aKeyboardThatClosesAsTheAppLeavesIsSavedAsItIs() {
        // The window's insets report the keyboard from Android 11, and they still show it when the
        // state is saved, so a keyboard they report closed was closed.
        ActivityController<SwapTestActivity> controller = controller(0);
        SwapTestActivity activity = controller.get();
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));

        activity.editText.setWindowInsetsForTest(insets(0));
        settleFor(16);
        controller.windowFocusChanged(false);
        settleFor(16);

        assertTrue(activity.editText.isFocused());
        assertFalse(((SwapEditText.SavedState) activity.editText.onSaveInstanceState()).mKeyboardOpen);
        controller.pause().stop().destroy();
    }

    @Test
    @Config(shadows = ShadowIgnoresUnfocusedWindows.class)
    public void theKeyboardClosedWhenTheActivityIsRecreatedStaysClosed() {
        // Closed by the keyboard's own button, say, which leaves the field focused.
        ActivityController<SwapTestActivity> controller = controller(0);
        SwapTestActivity activity = controller.get();
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));
        show(activity, insets(0));

        imm(activity).hideSoftInputFromWindow(activity.editText.getWindowToken(), 0);

        controller.recreate();
        SwapTestActivity recreated = controller.get();
        settle();

        assertFalse(shadowOf(imm(recreated)).isSoftInputVisible());
        controller.pause().stop().destroy();
    }

    @Test
    public void theKeyboardComingBackAfterARecreationLeavesTheFieldWhereItWas() {
        ActivityController<SwapTestActivity> controller = controller(0);
        controller.get().editText.requestFocus();
        show(controller.get(), insets(KEYBOARD));

        ActivityController<SwapTestActivity> recreated = recreateWithoutFocus(controller);
        SwapTestActivity activity = recreated.get();
        int held = windowHeight(activity) - KEYBOARD;
        // Before the new window has the focus, it's told of the keyboard where it was in the old
        // window, which may be anywhere in this one, then of none, then of the keyboard again.
        for (int keyboard : new int[] {windowHeight(activity) * 3 / 4, 0, KEYBOARD}) {
            show(activity, insets(keyboard));
            assertEquals(held, bottomOf(activity.editText));
        }

        // It's still told of the old keyboard for a moment after it has the focus. Then the
        // keyboard closes and slides in again.
        recreated.windowFocusChanged(true);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD + 100));
        settleFor(30);
        assertEquals(held, bottomOf(activity.editText));
        activity.editText.setWindowInsetsForTest(insets(0));
        settleFor(30);
        assertEquals(held, bottomOf(activity.editText));
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();
        container.dispatchWindowInsetsAnimationPrepare(animation);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        for (int inset = NAVIGATION_BAR; inset < KEYBOARD; inset += 100) {
            container.dispatchWindowInsetsAnimationProgress(
                    insets(inset).toWindowInsets(), Collections.singletonList(animation));
            settleFor(16);
            assertEquals(held, bottomOf(activity.editText));
        }
        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();

        assertEquals(held, bottomOf(activity.editText));
        assertTrue(activity.editText.getKeyboardVisibility());
        recreated.pause().stop().destroy();
    }

    @Test
    public void aKeyboardComingBackTallerAfterARecreationPushesTheFieldUpAsItSlidesIn() {
        ActivityController<SwapTestActivity> controller = controller(0);
        controller.get().editText.requestFocus();
        show(controller.get(), insets(KEYBOARD));
        ActivityController<SwapTestActivity> recreated = recreateWithoutFocus(controller);
        SwapTestActivity activity = recreated.get();
        show(activity, insets(0));
        recreated.windowFocusChanged(true);
        settleFor(30);
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();

        container.dispatchWindowInsetsAnimationPrepare(animation);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD + 100));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(KEYBOARD - 100).toWindowInsets(), Collections.singletonList(animation));
        settleFor(16);
        // Below the place kept for it, the keyboard leaves the field where it was...
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
        container.dispatchWindowInsetsAnimationProgress(
                insets(KEYBOARD + 50).toWindowInsets(), Collections.singletonList(animation));
        settleFor(16);
        // ...and above it, pushes it up.
        assertEquals(windowHeight(activity) - KEYBOARD - 50, bottomOf(activity.editText));
        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();

        assertEquals(windowHeight(activity) - KEYBOARD - 100, bottomOf(activity.editText));
        recreated.pause().stop().destroy();
    }

    @Test
    public void aKeyboardThatDoesntComeBackAfterARecreationLetsTheFieldDown() {
        // As with a hardware keyboard.
        ActivityController<SwapTestActivity> controller = controller(0);
        controller.get().editText.requestFocus();
        show(controller.get(), insets(KEYBOARD));

        ActivityController<SwapTestActivity> recreated = recreateWithoutFocus(controller);
        SwapTestActivity activity = recreated.get();
        show(activity, insets(0));
        recreated.windowFocusChanged(true);
        settleFor(400);
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
        settleFor(200);

        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
        recreated.pause().stop().destroy();
    }

    @Test
    public void onABusyDeviceAKeyboardStillMovingAfterARecreationIsWaitedFor() {
        ActivityController<SwapTestActivity> controller = controller(0);
        controller.get().editText.requestFocus();
        show(controller.get(), insets(KEYBOARD));

        ActivityController<SwapTestActivity> recreated = recreateWithoutFocus(controller);
        SwapTestActivity activity = recreated.get();
        int held = windowHeight(activity) - KEYBOARD;
        recreated.windowFocusChanged(true);
        // On a busy device, the new window is told of the old keyboard well after it has the focus,
        // and of the keyboard closing later still.
        settleFor(400);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        settleFor(300);
        activity.editText.setWindowInsetsForTest(insets(0));
        settleFor(300);
        assertEquals(held, bottomOf(activity.editText));

        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();
        container.dispatchWindowInsetsAnimationPrepare(animation);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(NAVIGATION_BAR + 100).toWindowInsets(), Collections.singletonList(animation));
        settleFor(16);
        assertEquals(held, bottomOf(activity.editText));
        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();

        assertEquals(held, bottomOf(activity.editText));
        recreated.pause().stop().destroy();
    }

    @Test
    public void aRecreationWhileTheKeyboardIsComingBackKeepsItComing() {
        // Two quick rotations, say.
        ActivityController<SwapTestActivity> controller = controller(0);
        controller.get().editText.requestFocus();
        show(controller.get(), insets(KEYBOARD));
        ActivityController<SwapTestActivity> first = recreateWithoutFocus(controller);
        show(first.get(), insets(0));

        ActivityController<SwapTestActivity> second = recreateWithoutFocus(first);
        SwapTestActivity activity = second.get();
        show(activity, insets(0));

        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
        second.pause().stop().destroy();
    }

    @Test
    public void aKeyboardHiddenBeforeTheFieldSavedItsStateStillComesBackWithoutMovingTheField() {
        ActivityController<SwapTestActivity> controller = controller(0);
        controller.get().editText.requestFocus();
        show(controller.get(), insets(KEYBOARD));
        // Android hides the keyboard as a rotation starts, sometimes before the field saves its
        // state...
        show(controller.get(), insets(0));

        ActivityController<SwapTestActivity> recreated = recreateWithoutFocus(controller);
        SwapTestActivity activity = recreated.get();
        int held = windowHeight(activity) - KEYBOARD;
        // ...and tells the new window of the keyboard before giving it the focus.
        show(activity, insets(KEYBOARD));
        assertEquals(held, bottomOf(activity.editText));
        show(activity, insets(0));
        assertEquals(held, bottomOf(activity.editText));

        recreated.windowFocusChanged(true);
        settleFor(30);
        assertEquals(held, bottomOf(activity.editText));
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();
        container.dispatchWindowInsetsAnimationPrepare(animation);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(NAVIGATION_BAR + 100).toWindowInsets(), Collections.singletonList(animation));
        settleFor(16);
        assertEquals(held, bottomOf(activity.editText));
        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();

        assertEquals(held, bottomOf(activity.editText));
        recreated.pause().stop().destroy();
    }

    @Test
    @Config(shadows = ShadowIgnoresUnfocusedWindows.class)
    public void theKeyboardOpenWhenTheDisplayTurnsOpensAgainThoughTheOldWindowHearsItClose() {
        ActivityController<SwapTestActivity> controller = controller(0);
        SwapTestActivity activity = controller.get();
        Rect frame = new Rect(0, 0, 411, 914);
        activity.editText.setWindowFrameForTest(frame);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));
        int bottom = bottomOf(activity.editText);
        // Only a request made after the recreation counts.
        imm(activity).hideSoftInputFromWindow(activity.editText.getWindowToken(), 0);

        // As the display turns, the old window's frame turns before its views do, and the keyboard
        // is measured against the turned frame, which leaves it nowhere.
        activity.editText.setWindowFrameForTest(new Rect(0, 0, frame.height(), frame.width()));
        activity.editText.setWindowInsetsForTest(insets(0));
        settleFor(30);
        assertEquals(bottom, bottomOf(activity.editText));

        ActivityController<SwapTestActivity> recreated = recreateWithoutFocus(controller);
        recreated.windowFocusChanged(true);
        settle();

        assertTrue(shadowOf(imm(recreated.get())).isSoftInputVisible());
        recreated.pause().stop().destroy();
    }

    @Test
    public void aWindowWhoseViewsKeepTheirWidthAsItsFrameTurnsFollowsTheFrameAfterAMoment() {
        SwapTestActivity activity = start(0);
        Rect frame = new Rect(0, 0, 411, 914);
        activity.editText.setWindowFrameForTest(frame);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));
        int open = bottomOf(activity.editText);

        activity.editText.setWindowFrameForTest(new Rect(0, 0, frame.height(), frame.width()));
        activity.editText.setWindowInsetsForTest(insets(0));
        settleFor(100);
        assertEquals(open, bottomOf(activity.editText));
        settle();

        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void aKeyboardTallerThanTheLayoutCanAllowStillSettles() {
        SwapTestActivity activity = start(0);
        int tooTall = windowHeight(activity) - 10;

        show(activity, insets(tooTall));
        int height = activity.container.getHeight();
        settle();

        // The container stops at the bottom of the window instead of growing every frame.
        assertEquals(height, activity.container.getHeight());
        assertEquals(tooTall, activity.container.getLayoutParams().height);
    }

    @Test
    public void aPanelHoldsTheTextFieldUntilTheKeyboardCoversIt() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));
        int held = windowHeight(activity) - KEYBOARD;
        // The container gets the keyboard's animation, as it does in a window drawn edge to edge.
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();

        activity.editText.requestFocus();
        container.dispatchWindowInsetsAnimationPrepare(animation);
        // The window is told where the keyboard ends up before the animation's first frame.
        show(activity, insets(KEYBOARD));
        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));

        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(NAVIGATION_BAR + 100).toWindowInsets(), Collections.singletonList(animation));
        settle();
        // The keyboard is still coming up behind the panel.
        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));

        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();
        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void aPanelOpenedAgainAsTheKeyboardComesUpHoldsTheTextField() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));
        int held = windowHeight(activity) - KEYBOARD;
        // The container gets the keyboard's animation, as it does in a window drawn edge to edge.
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();
        activity.editText.requestFocus();
        container.dispatchWindowInsetsAnimationPrepare(animation);
        show(activity, insets(KEYBOARD));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(NAVIGATION_BAR + 100).toWindowInsets(), Collections.singletonList(animation));
        settle();

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();
        assertEquals(held, bottomOf(activity.editText));
        // The keyboard turns back before it's all the way up.
        show(activity, insets(0));
        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();

        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    @Config(shadows = ShadowHideEndsTheKeyboardAnimation.class)
    public void aPanelAskedForAsTheKeyboardOpensStaysOpen() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));
        int held = windowHeight(activity) - KEYBOARD;
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();
        activity.editText.requestFocus();
        container.dispatchWindowInsetsAnimationPrepare(animation);
        show(activity, insets(KEYBOARD));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(NAVIGATION_BAR + 100).toWindowInsets(), Collections.singletonList(animation));
        settle();

        // The field hands the keyboard back while it still has the focus, and the keyboard's
        // animation ends then and there, with the window still laid out for the keyboard.
        ShadowHideEndsTheKeyboardAnimation.sOnHide = () -> container.dispatchWindowInsetsAnimationEnd(animation);
        try {
            activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        } finally {
            ShadowHideEndsTheKeyboardAnimation.sOnHide = null;
        }
        show(activity, insets(0));

        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void aLateAnswerToAnEarlierRequestForTheKeyboardIsIgnored() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));
        activity.editText.requestFocus();
        ResultReceiver earlier = new SwapEditText.ShowKeyboardResult(activity.editText);
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();
        activity.editText.requestFocus();

        earlier.send(InputMethodManager.RESULT_UNCHANGED_HIDDEN, null);
        settleFor(100);

        // The keyboard asked for since may still come, so the panel holds its place for it.
        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
    }

    @Test
    public void aPanelClosedBeforeItsFragmentIsAddedLeavesNothingBehind() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        // The field is tapped before the transaction adding the panel's fragment runs, with the
        // keyboard still up, and the next frame closes the panel under it.
        activity.editText.requestFocus();
        activity.editText.getViewTreeObserver().dispatchOnPreDraw();
        settle();

        assertFalse(activity.editText.getFragmentVisibility());
        assertNull(activity.getSupportFragmentManager().findFragmentById(R.id.container));
        assertTrue(activity.editText.isFocused());
    }

    @Test
    public void aKeyboardShownAfterAQuickPanelAndThenClosedLeavesThePanelForTheNextOne() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        show(activity, insets(0));
        activity.editText.clearFocus();
        settle();
        int held = windowHeight(activity) - KEYBOARD;

        // The field, a panel and the field again, all before the keyboard has opened.
        activity.editText.requestFocus();
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settleFor(30);
        activity.editText.requestFocus();
        settleFor(30);
        // Android opens the keyboard for the first tap, closes it for the panel, and opens it again
        // for the second tap.
        for (int keyboard : new int[] {KEYBOARD, 0}) {
            activity.editText.setWindowInsetsForTest(insets(keyboard));
            settleFor(30);
            assertTrue(activity.editText.getFragmentVisibility());
            assertEquals(held, bottomOf(activity.editText));
        }
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        settle();

        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void aQuickPanelTakesTheHeightOfAKeyboardThatShowsAfterIt() {
        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        activity.editText.clearFocus();
        settle();
        int held = windowHeight(activity) - KEYBOARD;

        // No keyboard has opened yet, so the panel takes the typical height, which is shorter than
        // this keyboard.
        activity.editText.requestFocus();
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settleFor(30);
        assertTrue(bottomOf(activity.editText) > held);
        activity.editText.requestFocus();
        settleFor(30);
        for (int keyboard : new int[] {KEYBOARD, 0}) {
            activity.editText.setWindowInsetsForTest(insets(keyboard));
            settleFor(30);
            assertTrue(activity.editText.getFragmentVisibility());
            assertEquals(held, bottomOf(activity.editText));
        }
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        settle();

        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void aKeyboardThatStaysOpenThroughAQuickPanelClosesItAfterAMoment() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        show(activity, insets(0));
        activity.editText.clearFocus();
        settle();
        int held = windowHeight(activity) - KEYBOARD;

        activity.editText.requestFocus();
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settleFor(30);
        activity.editText.requestFocus();
        settleFor(30);
        // Android opens the keyboard and keeps it open for the second tap.
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        settleFor(30);
        assertTrue(activity.editText.getFragmentVisibility());
        settle();

        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void withAHardwareKeyboardTheWaitForTheKeyboardStartsWhenTheOneAPanelReplacedHasGone() {
        SwapTestActivity activity = start(0);
        attachHardwareKeyboard(activity);
        show(activity, insets(KEYBOARD));
        show(activity, insets(0));
        activity.editText.clearFocus();
        settle();
        int held = windowHeight(activity) - KEYBOARD;

        activity.editText.requestFocus();
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settleFor(30);
        activity.editText.requestFocus();
        settleFor(300);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        settleFor(100);
        activity.editText.setWindowInsetsForTest(insets(0));
        // Past the wait from the field's request, but not from when the old keyboard went.
        settleFor(300);
        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        settle();

        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void aTapOnTheFieldBeforeAPanelsClickRunsKeepsTheKeyboard() {
        SwapTestActivity activity = start(0);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));

        // A finger lifts off a button, whose click waits its turn on the main thread, and then taps
        // the field, which a busy app handles before that click.
        new Handler(Looper.getMainLooper()).post(
                () -> activity.editText.showFragment(new SwapTestActivity.PanelFragment()));
        tap(activity.editText);
        settle();

        assertFalse(activity.editText.getFragmentVisibility());
        assertNull(activity.getSupportFragmentManager().findFragmentById(R.id.container));
        assertTrue(activity.editText.isFocused());
        assertTrue(shadowOf(imm(activity)).isSoftInputVisible());
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
    }

    @Test
    public void aButtonTappedRightAfterTheFieldStillOpensItsPanel() {
        SwapTestActivity activity = start(0);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));

        tap(activity.editText);
        new Handler(Looper.getMainLooper()).post(
                () -> activity.editText.showFragment(new SwapTestActivity.PanelFragment()));
        settle();

        assertTrue(activity.editText.getFragmentVisibility());
        assertFalse(activity.editText.isFocused());
    }

    @Test
    public void aKeyboardTallerThanTheRoomAboveItLeavesTheFieldALineAndTheFocus() {
        // A row above the field, and a field that its layout shrinks when there isn't room for it.
        int row = 200;
        SwapTestActivity activity = startWithRowAboveField(row);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));

        // A keyboard that leaves less room above it than the row needs, as a tall keyboard in a
        // short landscape window can.
        show(activity, insets(windowHeight(activity) - row / 2));

        assertTrue(activity.editText.isFocused());
        assertTrue(activity.editText.getHeight() >= activity.editText.getLineHeight());
    }

    @Test
    public void aPanelTallerThanTheRoomAboveItLeavesTheFieldALine() {
        // A panel of at most three fifths of the window leaves less room than this row needs.
        int row = 400;
        SwapTestActivity activity = startWithRowAboveField(row);
        show(activity, insets(windowHeight(activity) - 100));

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));

        assertTrue(activity.editText.getFragmentVisibility());
        assertTrue(activity.editText.getHeight() >= activity.editText.getLineHeight());
    }

    @Test
    public void aFocusedFieldSqueezedBeforeTheKeyboardOpensKeepsALineAndTheFocus() {
        // After a recreation, the field has the focus before the keyboard is back, and the views
        // above it can leave it no room in the meantime.
        SwapTestActivity activity = startWithRowAboveField(200);
        activity.editText.requestFocus();
        settle();

        View row = ((ViewGroup) activity.editText.getParent()).getChildAt(0);
        row.getLayoutParams().height = windowHeight(activity);
        row.requestLayout();
        settle();

        assertTrue(activity.editText.isFocused());
        assertTrue(activity.editText.getHeight() >= activity.editText.getLineHeight());
    }

    @Test
    public void aKeyboardReportedOpenAndThenAnimatedInFromNothingMovesTheFieldOnce() {
        SwapTestActivity activity = start(0);
        activity.editText.requestFocus();
        int held = windowHeight(activity) - KEYBOARD;
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();

        // After a recreation, the keyboard is reported open before it's drawn...
        show(activity, insets(KEYBOARD));
        assertEquals(held, bottomOf(activity.editText));

        // ...and then slides in from nothing.
        container.dispatchWindowInsetsAnimationPrepare(animation);
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(0).toWindowInsets(), Collections.singletonList(animation));
        settle();
        assertEquals(held, bottomOf(activity.editText));

        container.dispatchWindowInsetsAnimationProgress(
                insets(NAVIGATION_BAR + 100).toWindowInsets(), Collections.singletonList(animation));
        settle();
        assertEquals(held, bottomOf(activity.editText));

        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void aKeyboardThatShrinksWhileOpenIsFollowedDown() {
        SwapTestActivity activity = start(0);
        activity.editText.requestFocus();
        show(activity, insets(KEYBOARD));
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();

        container.dispatchWindowInsetsAnimationPrepare(animation);
        show(activity, insets(KEYBOARD - 100));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        container.dispatchWindowInsetsAnimationProgress(
                insets(KEYBOARD - 50).toWindowInsets(), Collections.singletonList(animation));
        settle();

        // Partway down, the field is partway down with it.
        assertEquals(windowHeight(activity) - KEYBOARD + 50, bottomOf(activity.editText));
        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();
        assertEquals(windowHeight(activity) - KEYBOARD + 100, bottomOf(activity.editText));
    }

    @Test
    public void aShortKeyboardGivesAPanelATypicalKeyboardsHeight() {
        // A voice input bar, say, which is too short to hold a panel.
        SwapTestActivity activity = start(0);
        show(activity, insets(NAVIGATION_BAR + 80));

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));

        int typical = activity.getResources().getDimensionPixelSize(R.dimen.keyboard_height);
        assertEquals(windowHeight(activity) - NAVIGATION_BAR - typical, bottomOf(activity.editText));
    }

    @Test
    public void aTallKeyboardGivesAPanelOfAtMostThreeFifthsOfTheWindow() {
        SwapTestActivity activity = start(0);
        int window = windowHeight(activity);
        show(activity, insets(NAVIGATION_BAR + window * 4 / 5));

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));

        assertEquals(window - NAVIGATION_BAR - (int) (window * 0.6f), bottomOf(activity.editText));
    }

    @Test
    public void aFloatingKeyboardClosesThePanelAtOnce() {
        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        activity.editText.requestFocus();
        activity.editText.setWindowInsetsForTest(floatingKeyboard());
        settleFor(100);

        // It covers none of the window's bottom, so the text field goes back to the navigation bar.
        assertFalse(activity.editText.getFragmentVisibility());
        assertFalse(activity.editText.getKeyboardVisibility());
        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void aFloatingKeyboardReportedAsTallAsTheNavigationBarClosesThePanelAtOnce() {
        // As Android 11 reports one.
        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        activity.editText.requestFocus();
        activity.editText.setWindowInsetsForTest(floatingKeyboard(NAVIGATION_BAR));
        settleFor(100);

        assertFalse(activity.editText.getFragmentVisibility());
        assertFalse(activity.editText.getKeyboardVisibility());
        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void aKeyboardThatWontShowClosesThePanelAtOnce() {
        // As with a hardware keyboard.
        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        activity.editText.requestFocus();
        activity.editText.onShowKeyboardResult(InputMethodManager.RESULT_UNCHANGED_HIDDEN);
        settleFor(100);

        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void withAHardwareKeyboardAKeyboardThatSaysItsShowingButNeverComesClosesThePanel() {
        SwapTestActivity activity = start(0);
        attachHardwareKeyboard(activity);
        show(activity, insets(0));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        activity.editText.requestFocus();
        activity.editText.onShowKeyboardResult(InputMethodManager.RESULT_SHOWN);
        settleFor(100);
        // The keyboard may still be on its way.
        assertTrue(activity.editText.getFragmentVisibility());

        settleFor(500);
        assertFalse(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - NAVIGATION_BAR, bottomOf(activity.editText));
    }

    @Test
    public void withAHardwareKeyboardAKeyboardThatComesStillTakesThePanelsPlace() {
        SwapTestActivity activity = start(0);
        attachHardwareKeyboard(activity);
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));
        int held = windowHeight(activity) - KEYBOARD;
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();

        activity.editText.requestFocus();
        activity.editText.onShowKeyboardResult(InputMethodManager.RESULT_SHOWN);
        settleFor(100);
        container.dispatchWindowInsetsAnimationPrepare(animation);
        activity.editText.setWindowInsetsForTest(insets(KEYBOARD));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        settleFor(600);
        // The keyboard is still coming up behind the panel, past the wait.
        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(held, bottomOf(activity.editText));

        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();
        assertFalse(activity.editText.getFragmentVisibility());
        assertTrue(activity.editText.getKeyboardVisibility());
        assertEquals(held, bottomOf(activity.editText));
    }

    @Test
    public void withoutAHardwareKeyboardAPanelWaitsForTheKeyboardThatSaysItsShowing() {
        SwapTestActivity activity = start(0);
        show(activity, insets(KEYBOARD));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        show(activity, insets(0));

        activity.editText.requestFocus();
        activity.editText.onShowKeyboardResult(InputMethodManager.RESULT_SHOWN);
        settleFor(2000);

        assertTrue(activity.editText.getFragmentVisibility());
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
    }

    @Test
    public void keyboardHeightsAreRememberedForEachOrientation() {
        ActivityController<SwapTestActivity> controller = controller(0);
        show(controller.get(), insets(KEYBOARD));
        show(controller.get(), insets(0));

        RuntimeEnvironment.setQualifiers("w914dp-h411dp");
        controller.recreate();
        SwapTestActivity landscape = controller.get();
        show(landscape, insets(0));
        landscape.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();
        // No keyboard has opened in landscape, and two fifths of this short window is less than the
        // least height.
        assertEquals(windowHeight(landscape) - NAVIGATION_BAR - MIN_PANEL, bottomOf(landscape.editText));

        RuntimeEnvironment.setQualifiers("w411dp-h914dp");
        controller.recreate();
        SwapTestActivity portrait = controller.get();
        show(portrait, insets(0));
        // The panel stayed open, and takes the keyboard's height from before the rotations.
        assertTrue(portrait.editText.getFragmentVisibility());
        assertEquals(windowHeight(portrait) - KEYBOARD, bottomOf(portrait.editText));
        controller.pause().stop().destroy();
    }

    @Test
    public void aNewProcessOpensItsFirstPanelAtTheRememberedHeight() {
        ActivityController<SwapTestActivity> controller = controller(0);
        show(controller.get(), insets(KEYBOARD));
        show(controller.get(), insets(0));
        controller.pause().stop().destroy();
        // A new process has nothing of this one's but what it saved.
        KeyboardHeights.forget();

        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        // The keyboard's height, not a typical keyboard's.
        assertEquals(windowHeight(activity) - KEYBOARD, bottomOf(activity.editText));
    }

    @Test
    public void aKeyboardHeightIsSavedOnceTheKeyboardComesToRestNotOnEveryFrame() {
        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        SharedPreferences preferences = preferences();
        String key = KeyboardHeights.key(displaySize());
        List<Integer> saved = new ArrayList<>();
        SharedPreferences.OnSharedPreferenceChangeListener listener =
                (changed, changedKey) -> saved.add(changed.getInt(changedKey, 0));
        preferences.registerOnSharedPreferenceChangeListener(listener);
        View container = activity.container;
        WindowInsetsAnimation animation = keyboardAnimation();

        activity.editText.requestFocus();
        container.dispatchWindowInsetsAnimationPrepare(animation);
        show(activity, insets(KEYBOARD));
        container.dispatchWindowInsetsAnimationStart(animation, keyboardBounds());
        for (int inset = NAVIGATION_BAR + 50; inset < KEYBOARD; inset += 50) {
            container.dispatchWindowInsetsAnimationProgress(
                    insets(inset).toWindowInsets(), Collections.singletonList(animation));
            settle();
        }
        // Nothing is saved while the keyboard moves.
        assertTrue(saved.isEmpty());

        container.dispatchWindowInsetsAnimationEnd(animation);
        settle();
        assertEquals(Collections.singletonList(KEYBOARD - NAVIGATION_BAR), saved);

        // The saved height changes behind the field's back, so a later frame that saved it again
        // would show.
        preferences.edit().putInt(key, MIN_PANEL).apply();
        saved.clear();
        show(activity, insets(KEYBOARD));
        activity.editText.setText("More text");
        settle();
        preferences.unregisterOnSharedPreferenceChangeListener(listener);
        assertTrue(saved.isEmpty());
    }

    @Test
    public void aSavedHeightOutsideAPanelsLimitsIsIgnored() {
        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        // Taller than three fifths of the window, as a height saved under other limits may be.
        preferences().edit()
                .putInt(KeyboardHeights.key(displaySize()), windowHeight(activity) * 3 / 4).apply();

        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        // A typical keyboard's height, not three fifths of the window.
        int typical = activity.getResources().getDimensionPixelSize(R.dimen.keyboard_height);
        assertEquals(windowHeight(activity) - NAVIGATION_BAR - typical, bottomOf(activity.editText));
    }

    @Test
    public void onlySavedHeightsWithinAPanelsLimitsAreRemembered() {
        SwapTestActivity activity = start(0);
        Point display = new Point(1000, 2000);
        String key = KeyboardHeights.key(display);

        // The least height is 200 and the greatest 600.
        preferences().edit().putInt(key, 199).apply();
        assertEquals(0, KeyboardHeights.get(activity.editText, display, 200, 600));
        preferences().edit().putInt(key, 200).apply();
        assertEquals(200, KeyboardHeights.get(activity.editText, display, 200, 600));
        preferences().edit().putInt(key, 600).apply();
        assertEquals(600, KeyboardHeights.get(activity.editText, display, 200, 600));
        preferences().edit().putInt(key, 601).apply();
        assertEquals(0, KeyboardHeights.get(activity.editText, display, 200, 600));
    }

    @Test
    public void aPanelOpenedBeforeTheSavedHeightsHaveLoadedTakesATypicalHeight() {
        // An earlier process saved the keyboard's height.
        preferences().edit()
                .putInt(KeyboardHeights.key(displaySize()), KEYBOARD - NAVIGATION_BAR).apply();
        List<Runnable> worker = new ArrayList<>();
        KeyboardHeights.setExecutor(worker::add);

        SwapTestActivity activity = start(0);
        show(activity, insets(0));
        // The field only sends for the file as it attaches; the UI thread doesn't open it.
        assertEquals(1, worker.size());
        activity.editText.showFragment(new SwapTestActivity.PanelFragment());
        settle();

        // A typical keyboard's height, as the file isn't in memory yet.
        int typical = activity.getResources().getDimensionPixelSize(R.dimen.keyboard_height);
        assertEquals(windowHeight(activity) - NAVIGATION_BAR - typical, bottomOf(activity.editText));

        // Once the worker has loaded it, the saved height is known.
        worker.remove(0).run();
        assertEquals(KEYBOARD - NAVIGATION_BAR, KeyboardHeights.get(activity.editText, displaySize(),
                MIN_PANEL, windowHeight(activity)));
    }

    @Test
    public void aHeightMeasuredBeforeTheFileHasLoadedIsSavedOnTheWorkerAfterTheLoad() {
        List<Runnable> worker = new ArrayList<>();
        KeyboardHeights.setExecutor(worker::add);
        SwapTestActivity activity = start(0);
        Point display = new Point(1000, 2000);

        KeyboardHeights.put(activity.editText, display, 300);

        // The load, then the save: nothing is written on the UI thread.
        assertEquals(2, worker.size());
        assertEquals(0, preferences().getInt(KeyboardHeights.key(display), 0));
        // This process knows the height already.
        assertEquals(300, KeyboardHeights.get(activity.editText, display, 200, 600));
        for (Runnable task : worker) task.run();
        assertEquals(300, preferences().getInt(KeyboardHeights.key(display), 0));
    }

    @Test
    public void theContainerKeepsItsStartAndEndPaddingInEitherDirection() {
        SwapTestActivity activity = start(0);
        activity.container.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        activity.container.setPaddingRelative(10, 0, 20, 0);

        show(activity, insets(KEYBOARD));
        assertEquals(NAVIGATION_BAR, activity.container.getPaddingBottom());
        activity.container.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        settle();

        assertEquals(10, activity.container.getPaddingLeft());
        assertEquals(20, activity.container.getPaddingRight());
    }

    @Test
    public void aPanelMatchesTheKeyboardWithinItsLimits() {
        // The keyboard, the remembered keyboard, a typical keyboard, the least height, the window.
        assertEquals(300, SwapEditText.panelHeight(300, 0, 260, 200, 1000));
        assertEquals(320, SwapEditText.panelHeight(0, 320, 260, 200, 1000));
        // A keyboard shorter than the least height doesn't count.
        assertEquals(320, SwapEditText.panelHeight(80, 320, 260, 200, 1000));
        assertEquals(260, SwapEditText.panelHeight(80, 0, 260, 200, 1000));
        // Two fifths of a short window is less than a typical keyboard, and less than the least height.
        assertEquals(200, SwapEditText.panelHeight(0, 0, 260, 200, 400));
        // At most three fifths of the window, which wins over the least height.
        assertEquals(600, SwapEditText.panelHeight(900, 0, 260, 200, 1000));
        assertEquals(180, SwapEditText.panelHeight(0, 0, 260, 200, 300));
    }

    @Test
    public void theKeyboardsTopIsMeasuredInTheWindowAsLaidOutNotAsPanned() {
        // A window that starts 50 px down the screen, below the status bar, with the keyboard's top
        // 660 px down the screen.
        assertEquals(610, SwapEditText.keyboardTop(660, 50, 0, 1134));
        // The same window panned up 297 px: both of the root view's locations move up as much.
        assertEquals(610, SwapEditText.keyboardTop(660, -247, -297, 1134));
        // With the keyboard closed, the visible frame ends at the navigation bar.
        assertEquals(1134, SwapEditText.keyboardTop(1184, 50, 0, 1134));
    }

    @Test
    public void onlyThePartOfTheWindowBelowTheNavigationBarsTopIsBehindIt() {
        // A 1280 px window drawn behind a navigation bar whose top is 1184 px down the screen.
        assertEquals(1184, SwapEditText.idleBottom(1184, 0, 0, 1280));
        // The same window panned up 443 px for the keyboard.
        assertEquals(1184, SwapEditText.idleBottom(1184, -443, -443, 1280));
        // A window below the status bar that ends at the bar's top.
        assertEquals(1134, SwapEditText.idleBottom(1184, 50, 0, 1134));
        // With the bar along a side of the screen, or no bar, the display's whole height is left.
        assertEquals(720, SwapEditText.idleBottom(720, 0, 0, 720));
        assertEquals(1280, SwapEditText.idleBottom(1280, 0, 0, 1280));
    }

    @Test
    public void theContainerFillsTheGapBetweenTheLayoutAndTheTarget() {
        assertEquals(837, SwapEditText.spacerHeight(1737, 900));
        assertEquals(0, SwapEditText.spacerHeight(900, 900));
        assertEquals(0, SwapEditText.spacerHeight(800, 900));
    }

    private static SwapTestActivity start(int bottomPadding) {
        return controller(bottomPadding).get();
    }

    private static ActivityController<SwapTestActivity> controller(int bottomPadding) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), SwapTestActivity.class)
                .putExtra(SwapTestActivity.EXTRA_BOTTOM_PADDING, bottomPadding);
        // With the window focused, as it is when someone taps the field.
        ActivityController<SwapTestActivity> controller =
                Robolectric.buildActivity(SwapTestActivity.class, intent).setup().windowFocusChanged(true);
        settle();
        return controller;
    }

    /**
     * Recreates the activity, as a rotation does, and leaves the new window without the focus until
     * the test gives it.
     */
    private static ActivityController<SwapTestActivity> recreateWithoutFocus(
            ActivityController<SwapTestActivity> controller) {
        Bundle state = new Bundle();
        controller.pause().stop().saveInstanceState(state).destroy();
        ActivityController<SwapTestActivity> recreated =
                Robolectric.buildActivity(SwapTestActivity.class, controller.getIntent()).setup(state);
        settle();
        return recreated;
    }

    /** Starts the activity with a row of {@code row} pixels above a field that shrinks to fit. */
    private static SwapTestActivity startWithRowAboveField(int row) {
        Intent intent = new Intent(RuntimeEnvironment.getApplication(), SwapTestActivity.class)
                .putExtra(SwapTestActivity.EXTRA_ROW_ABOVE_FIELD, row);
        SwapTestActivity activity =
                Robolectric.buildActivity(SwapTestActivity.class, intent).setup().windowFocusChanged(true).get();
        settle();
        return activity;
    }

    /** Returns the preferences file the library saves keyboard heights in. */
    private static SharedPreferences preferences() {
        return RuntimeEnvironment.getApplication()
                .getSharedPreferences(KeyboardHeights.PREFERENCES, Context.MODE_PRIVATE);
    }

    /** Returns the display's size, which the saved keyboard heights are keyed by. */
    private static Point displaySize() {
        DisplayMetrics metrics = Resources.getSystem().getDisplayMetrics();
        return new Point(metrics.widthPixels, metrics.heightPixels);
    }

    /** Attaches an open hardware keyboard, which Robolectric's qualifiers can't describe. */
    private static void attachHardwareKeyboard(SwapTestActivity activity) {
        Configuration config = activity.getResources().getConfiguration();
        config.keyboard = Configuration.KEYBOARD_QWERTY;
        config.hardKeyboardHidden = Configuration.HARDKEYBOARDHIDDEN_NO;
    }

    /** A class loader that remembers which classes it was asked for. */
    private static class RecordingClassLoader extends ClassLoader {
        /** The names of the classes asked for, in order. */
        final List<String> loaded = new ArrayList<>();

        RecordingClassLoader(ClassLoader parent) {
            super(parent);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            loaded.add(name);
            return super.loadClass(name, resolve);
        }
    }

    /** Taps {@code view}, as a finger does, without running what the tap posts. */
    private static void tap(View view) {
        long down = SystemClock.uptimeMillis();
        MotionEvent event = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, 10, 10, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
        event = MotionEvent.obtain(down, down + 50, MotionEvent.ACTION_UP, 10, 10, 0);
        view.dispatchTouchEvent(event);
        event.recycle();
    }

    private static void show(SwapTestActivity activity, WindowInsetsCompat insets) {
        activity.editText.setWindowInsetsForTest(insets);
        settle();
    }

    /** Runs the layout passes and anything posted for the next second. */
    private static void settle() {
        settleFor(1000);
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

    private static WindowInsetsAnimation keyboardAnimation() {
        return new WindowInsetsAnimation(WindowInsets.Type.ime(), null, 300);
    }

    private static WindowInsetsAnimation.Bounds keyboardBounds() {
        return new WindowInsetsAnimation.Bounds(
                Insets.NONE.toPlatformInsets(), Insets.of(0, 0, 0, KEYBOARD).toPlatformInsets());
    }

    /** A keyboard that's open, but floats over the window instead of covering its bottom. */
    private static WindowInsetsCompat floatingKeyboard() {
        return floatingKeyboard(0);
    }

    /**
     * A floating keyboard whose inset is {@code inset}: none, or on Android 11, the navigation bar's
     * height.
     */
    private static WindowInsetsCompat floatingKeyboard(int inset) {
        return new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, inset))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build();
    }

    private static InputMethodManager imm(SwapTestActivity activity) {
        return activity.getSystemService(InputMethodManager.class);
    }

    /** Ignores requests for the keyboard from a window without the focus, as Android does. */
    @Implements(InputMethodManager.class)
    public static class ShadowIgnoresUnfocusedWindows extends ShadowInputMethodManager {
        @Implementation
        @Override
        protected boolean showSoftInput(View view, int flags, ResultReceiver resultReceiver) {
            return view.hasWindowFocus() && super.showSoftInput(view, flags, resultReceiver);
        }
    }

    /**
     * Ends the keyboard's animation as the keyboard is hidden, as Android 11 and up do when it's
     * hidden partway through opening.
     */
    @Implements(InputMethodManager.class)
    public static class ShadowHideEndsTheKeyboardAnimation extends ShadowInputMethodManager {
        /** Runs as the keyboard is hidden, if set. */
        static Runnable sOnHide;

        @Implementation
        @Override
        protected boolean hideSoftInputFromWindow(IBinder windowToken, int flags) {
            if (sOnHide != null) {
                sOnHide.run();
            }
            return super.hideSoftInputFromWindow(windowToken, flags);
        }
    }

    private static WindowInsetsCompat insets(int keyboard) {
        return new WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, NAVIGATION_BAR))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
                .setVisible(WindowInsetsCompat.Type.ime(), keyboard > 0)
                .build();
    }
}
