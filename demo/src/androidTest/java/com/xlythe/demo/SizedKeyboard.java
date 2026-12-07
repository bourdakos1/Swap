package com.xlythe.demo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.UiThread;

/**
 * A keyboard of any height, docked along the bottom of the screen or floating above it, for checking
 * the demo on emulators, which can't install other keyboards. It's in the test APK, not the demo.
 *
 * <pre>
 * adb install demo-debug-androidTest.apk
 * adb shell ime enable com.xlythe.swap.demo.test/com.xlythe.demo.SizedKeyboard
 * adb shell ime set com.xlythe.swap.demo.test/com.xlythe.demo.SizedKeyboard
 * adb shell am broadcast -a com.xlythe.demo.SIZED_KEYBOARD --ei height_dp 80 --ez floating false
 * </pre>
 *
 * <p>A broadcast while the keyboard is open changes it in place, as Gboard changes height when it
 * opens its emoji or clipboard view.
 */
public class SizedKeyboard extends InputMethodService {
    /** Sets the keyboard's height, with {@link #EXTRA_HEIGHT_DP}, and whether it floats, with {@link #EXTRA_FLOATING}. */
    private static final String ACTION_RESIZE = "com.xlythe.demo.SIZED_KEYBOARD";

    /** The keyboard's height in dp. */
    private static final String EXTRA_HEIGHT_DP = "height_dp";

    /** True for a keyboard that floats above the bottom of the screen. */
    private static final String EXTRA_FLOATING = "floating";

    /** How far a floating keyboard sits above the bottom of the screen, in dp. */
    private static final int FLOAT_LIFT_DP = 160;

    /** The keyboard's height in dp. */
    private int mHeightDp = 260;

    /** True if the keyboard floats above the bottom of the screen, leaving the app's window alone. */
    private boolean mFloating;

    /** Holds the keyboard, and the space under it when it floats. Null until the input view is made. */
    private FrameLayout mInputView;

    /** The keyboard itself: a plain panel. Null until the input view is made. */
    private View mKeyboard;

    /** Takes a new height or float setting. */
    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            mHeightDp = intent.getIntExtra(EXTRA_HEIGHT_DP, mHeightDp);
            mFloating = intent.getBooleanExtra(EXTRA_FLOATING, mFloating);
            applySize();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        IntentFilter filter = new IntentFilter(ACTION_RESIZE);
        // Exported, so adb's shell can send it.
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(mReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(mReceiver, filter);
        }
    }

    @Override
    public void onDestroy() {
        unregisterReceiver(mReceiver);
        super.onDestroy();
    }

    @Override
    public View onCreateInputView() {
        mInputView = new FrameLayout(this);
        mKeyboard = new View(this);
        mKeyboard.setBackgroundColor(Color.rgb(0x37, 0x47, 0x4F));
        mInputView.addView(mKeyboard);
        applySize();
        return mInputView;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        // In landscape a keyboard takes the whole screen by default, which hides the app.
        return false;
    }

    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (!mFloating || mKeyboard == null) return;
        // A floating keyboard covers none of the app's window, as Gboard's does: its content starts
        // at the bottom of its own window, and only the keyboard takes touches.
        int bottom = getWindow().getWindow().getDecorView().getHeight();
        outInsets.contentTopInsets = bottom;
        outInsets.visibleTopInsets = bottom;
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
        int[] location = new int[2];
        mKeyboard.getLocationInWindow(location);
        outInsets.touchableRegion.set(location[0], location[1],
                location[0] + mKeyboard.getWidth(), location[1] + mKeyboard.getHeight());
    }

    @UiThread
    private void applySize() {
        if (mInputView == null) return;
        float density = getResources().getDisplayMetrics().density;
        int height = Math.round(mHeightDp * density);
        FrameLayout.LayoutParams params;
        if (mFloating) {
            int width = getResources().getDisplayMetrics().widthPixels * 2 / 3;
            params = new FrameLayout.LayoutParams(width, height, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            mInputView.setMinimumHeight(height + Math.round(FLOAT_LIFT_DP * density));
        } else {
            params = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, height);
            mInputView.setMinimumHeight(0);
        }
        mKeyboard.setLayoutParams(params);
    }
}
