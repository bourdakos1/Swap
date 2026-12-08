package com.xlythe.swap;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.UiThread;
import androidx.annotation.VisibleForTesting;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsAnimationCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An EditText that shares the space below it with the keyboard. {@link #showFragment} opens a panel
 * in the keyboard's place, at the keyboard's height, so moving between the keyboard and a panel
 * never moves the views above them.
 *
 * <p>The panel lives in a container at the bottom of the layout, {@code R.id.container} unless
 * {@link #setContainer} names another. SwapEditText sizes that container to fill whatever lies
 * between the bottom of the layout and the top of the keyboard, the panel or the navigation bar. An
 * app that already pads its layout for any of those gets no more room than it needs, so the
 * keyboard is never counted twice, whether or not the app draws edge to edge.
 *
 * <p>A panel opened while the keyboard is closed takes the keyboard's last height on this display
 * in this orientation, or a typical keyboard's. A panel is never shorter than 200dp, so a short
 * keyboard, such as a voice input bar, can't make one too small to use, and never taller than 60%
 * of the window, so a short window keeps room for the views above it.
 */
public class SwapEditText extends AppCompatEditText {
    /**
     * The keyboard's height above the navigation bar, by display size, from the last time it was
     * open on a display that size. The display's size changes with its orientation and when a
     * foldable folds, as the keyboard's height does, but not when a split screen is resized.
     */
    private static final Map<Point, Integer> sKeyboardHeights = new HashMap<>();

    /** How many frames in a row may be laid out again to resize the container before one is drawn. */
    private static final int MAX_ADJUSTMENTS = 2;

    /** A panel's least height, in dp. A keyboard shorter than this doesn't set a panel's height. */
    private static final int MIN_PANEL_HEIGHT_DP = 200;

    /** A panel's greatest height, as a fraction of the window's. It wins over the least height. */
    private static final float MAX_PANEL_FRACTION = 0.6f;

    /**
     * A panel's height when no keyboard's height is known, as a fraction of the window's, when that
     * is less than a typical keyboard's.
     */
    private static final float TYPICAL_PANEL_FRACTION = 0.4f;

    /**
     * How long a panel waits for the keyboard the field asked for to start covering it before it
     * closes anyway: before Android 11, counted from when the window last changed, and with a
     * hardware keyboard, from the request.
     */
    private static final long KEYBOARD_WAIT_MS = 500;

    /**
     * Before Android 11, how long before the window hears that it lost the focus the keyboard may
     * close and still count as closed by the app leaving. Leaving closes the keyboard: on the API 19
     * emulator SwapEditText saw that close from 160 ms before the focus loss to 1340 ms after it, and
     * before the state was saved in all of 12 runs. API 21, 23 and 29 didn't see it at all. A close
     * after the focus loss always counts, and this covers the worst close before it. The cost: a
     * keyboard the user closed this long before leaving comes back.
     */
    private static final long KEYBOARD_CLOSED_BY_LEAVING_MS = 200;

    /** The activity whose fragments fill the panel. */
    private FragmentActivity mContext;

    /** The container the panel opens in, at the bottom of the layout. Null until it is found. */
    @Nullable
    private View mAttachView;

    /** True while a panel's fragment is in the container. */
    private boolean mPanelOpen;

    /**
     * The fragment last opened in the panel, from when it's asked for until the transaction that
     * adds it has run, or null. Until then the container doesn't have it.
     */
    @Nullable
    private Fragment mPendingPanel;

    /**
     * True from when the field is tapped until the messages already waiting on the main thread have
     * run. A button's click is one of those, posted as the finger lifted, while the field takes a
     * tap at once, so when the app is busy, a tap on a button and then on the field can reach the
     * field before the button's click runs.
     */
    private boolean mTappedSinceQueued;

    /** The open panel's height above the navigation bar, or 0 until the window has a size. */
    private int mPanelHeight;

    /**
     * The window's insets as drawn partway through a keyboard animation, or null when none is
     * running.
     */
    @Nullable
    private WindowInsetsCompat mAnimatingInsets;

    /** How many keyboard animations are running. */
    private int mKeyboardAnimations;

    /** Insets that stand in for the window's, for tests. */
    @Nullable
    private WindowInsetsCompat mTestInsets;

    /** A visible frame that stands in for the window's, for tests. */
    @Nullable
    private Rect mTestFrame;

    /** Frames laid out again in a row to resize the container. See {@link #MAX_ADJUSTMENTS}. */
    private int mAdjustments;

    /** True from when the container's height changes until a frame has laid it out. */
    private boolean mContainerResizing;

    /**
     * The rectangle the field last asked to show on screen while the container was resizing, in the
     * field's coordinates, or null. It's asked for again once the container is laid out.
     */
    @Nullable
    private Rect mDeferredRectangle;

    /** True if {@link #mDeferredRectangle} was asked to be shown at once rather than scrolled to. */
    private boolean mDeferredRectangleImmediate;

    /** True while {@link #clearFocus} runs, so this field doesn't take the focus straight back. */
    private boolean mClearingFocus;

    /**
     * True from when the field asks for the keyboard over an open panel until the panel closes, or
     * until something newer, such as another panel, is asked for. Only then may the keyboard close
     * the panel.
     */
    private boolean mWaitingForKeyboard;

    /** Counts the times the field has asked for the keyboard over a panel, so late answers are ignored. */
    private int mKeyboardRequests;

    /**
     * True from when a panel opens in place of a keyboard that's open or on its way until that
     * keyboard has gone. Until then an open keyboard may be that one, not the one the field asks for
     * over the panel, so it doesn't close the panel.
     */
    private boolean mKeyboardLeaving;

    /** True once the keyboard that's leaving has been seen. See {@link #mKeyboardLeaving}. */
    private boolean mLeavingKeyboardSeen;

    /**
     * When the field last asked for the keyboard with no panel open, in uptime milliseconds, or 0
     * once the keyboard has been seen.
     */
    private long mKeyboardAskedAt;

    /** True if the keyboard was open along the bottom of the window when the field was last drawn. */
    private boolean mKeyboardShown;

    /** When the keyboard was last seen to close, in uptime milliseconds, or 0 if it hasn't been. */
    private long mKeyboardClosedAt;

    /** When the window lost the focus, in uptime milliseconds, or 0 while it has the focus. */
    private long mWindowFocusLostAt;

    /** True if the keyboard was open before the activity was recreated, until it's asked for again. */
    private boolean mRestoreKeyboard;

    /**
     * True from when the field's state is restored after its activity is recreated until its window
     * first has the focus.
     */
    private boolean mRecreated;

    /**
     * True if the keyboard was open before the activity was recreated, until it's back or isn't
     * coming. Until then the container keeps the keyboard's place, since what the window hears about
     * the keyboard meanwhile doesn't say where it will be. See {@link #update}.
     */
    private boolean mKeyboardReturning;

    /**
     * The height the container keeps for the keyboard while it's coming back above the navigation
     * bar, or 0 until the window has a size.
     */
    private int mReturningKeyboardHeight;

    /** The window's height the last time the container was sized. */
    private int mLastWindowHeight;

    /** The width of the window's visible frame the last time the field followed it, or 0. */
    private int mLastFrameWidth;

    /** The root view's width the last time the field followed the window's frame. */
    private int mLastRootWidth;

    /**
     * When the window's frame was first seen to have changed width while the views in it hadn't, in
     * uptime milliseconds, or 0 if it hasn't. See {@link #isFrameAheadOfViews}.
     */
    private long mFrameChangedAt;

    /** The keyboard's top edge the last time the container was sized. */
    private int mLastKeyboardTop;

    /** The keyboard's height above the navigation bar the last time the container was sized. */
    private int mLastKeyboardHeight;

    /**
     * The keyboard's height above the navigation bar that the container held when the running
     * keyboard animations began.
     */
    private int mKeyboardHeightBeforeAnimation;

    /** Told when the panel closes, and when the keyboard is asked for. */
    @Nullable
    private OnFragmentHiddenListener mListener;

    /** Closes an open panel on back, ahead of the activity's own handling. */
    private final OnBackPressedCallback mBackCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            hideKeyboard();
        }
    };

    /** Ends {@link #mTappedSinceQueued}, once what was waiting before the tap has run. */
    private final Runnable mTapQueued = () -> mTappedSinceQueued = false;

    /** Resizes the container after each layout, before the frame is drawn. */
    private final ViewTreeObserver.OnPreDrawListener mPreDrawListener = () -> {
        if (!update()) {
            mAdjustments = 0;
            mContainerResizing = false;
            showDeferredRectangle();
            return true;
        }
        // The container's height changed after this frame was laid out, so the frame would show the
        // views above it in the wrong place; it is laid out again instead. A layout that doesn't
        // keep the container at the bottom never settles, so after a couple of tries it's drawn.
        return ++mAdjustments > MAX_ADJUSTMENTS;
    };

    /**
     * Closes a panel the keyboard has opened over, once the keyboard covers it, or once a floating
     * keyboard, which covers none of it, has opened.
     */
    private final Runnable mClosePanelUnderKeyboard = () -> {
        if (mPanelOpen && mWaitingForKeyboard && !mKeyboardLeaving
                && (getKeyboardHeight() > 0 || isKeyboardFloating())) {
            hideFragment();
        }
    };

    /**
     * Stops waiting to see the keyboard a panel replaced go, as when Android shows the keyboard the
     * field asks for without closing that one first.
     */
    private final Runnable mForgetLeavingKeyboard = () -> {
        mKeyboardLeaving = false;
        update();
    };

    /**
     * Closes a panel when the keyboard the field asked for hasn't come, as with a hardware keyboard,
     * or hasn't covered it, as with a floating keyboard before Android 11.
     */
    private final Runnable mClosePanelWithoutKeyboard = () -> {
        if (mPanelOpen && mWaitingForKeyboard && mKeyboardAnimations == 0 && getKeyboardHeight() == 0) {
            hideFragment();
        }
    };

    /**
     * Stops keeping the keyboard's place after the activity was recreated, unless a keyboard
     * animation is running, whose end does that instead. A keyboard that hasn't started to open by
     * then isn't coming, as with a hardware keyboard.
     */
    private final Runnable mStopKeyboardReturning = () -> {
        if (mKeyboardAnimations == 0) {
            stopKeyboardReturning();
        }
    };

    /**
     * Sizes the container for the window's frame, after a wait in which the views didn't catch up
     * with it. See {@link #isFrameAheadOfViews}.
     */
    private final Runnable mUpdate = this::update;

    public SwapEditText(Context context) {
        super(context);
        initKeyboard(context);
    }

    public SwapEditText(Context context, AttributeSet attrs) {
        super(context, attrs);
        initKeyboard(context);
    }

    public SwapEditText(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        initKeyboard(context);
    }

    private void initKeyboard(Context context) {
        if (context instanceof FragmentActivity) {
            mContext = (FragmentActivity) context;
        } else {
            throw new RuntimeException(context + " must extend FragmentActivity");
        }
        // The container makes the room for the keyboard. A window resized for it as well would make
        // that room twice, and a resize can't keep a panel in place under a closing keyboard. From
        // Android 11 the keyboard's insets reach every window. Before that, only a window that's
        // resized or panned for the keyboard sees it in its visible frame, so it's panned; the
        // container lifts the field above the keyboard before each frame is drawn, which leaves the
        // system nothing to pan.
        Window window = mContext.getWindow();
        int mode = window.getAttributes().softInputMode;
        int adjust = Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                : WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;
        window.setSoftInputMode((mode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST) | adjust);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (mAttachView == null) {
            View container = mContext.findViewById(R.id.container);
            if (container != null) {
                attach(container);
            }
        }
        getViewTreeObserver().addOnPreDrawListener(mPreDrawListener);
        mContext.getOnBackPressedDispatcher().addCallback(mContext, mBackCallback);
        if (mAttachView != null && !mPanelOpen
                && mContext.getSupportFragmentManager().findFragmentById(mAttachView.getId()) != null) {
            // The activity was recreated with a panel open, by a rotation or a fold, and its fragment
            // is back in the container. It stays open, at this window's height for one, which is
            // known once the window is laid out.
            mPanelOpen = true;
            mPanelHeight = 0;
        }
        mBackCallback.setEnabled(mPanelOpen);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(mPreDrawListener);
        mBackCallback.remove();
        removeCallbacks(mClosePanelUnderKeyboard);
        removeCallbacks(mClosePanelWithoutKeyboard);
        removeCallbacks(mTapQueued);
        removeCallbacks(mForgetLeavingKeyboard);
        removeCallbacks(mStopKeyboardReturning);
        removeCallbacks(mUpdate);
        mTappedSinceQueued = false;
        mContainerResizing = false;
        mDeferredRectangle = null;
        super.onDetachedFromWindow();
    }

    @Override
    public boolean requestRectangleOnScreen(Rect rectangle, boolean immediate) {
        if (mContainerResizing && Build.VERSION.SDK_INT < 30) {
            // A panned window pans to show the rectangle, as it does for the cursor when the
            // keyboard opens, often in the frame where the container makes room for the keyboard.
            // That frame hasn't laid out the container's new height, so the field is still below the
            // keyboard, and a pan for that place would lift it a second time. Android doesn't take
            // a pan back while the cursor can be seen, so the rectangle waits for the layout.
            mDeferredRectangle = new Rect(rectangle);
            mDeferredRectangleImmediate = immediate;
            return false;
        }
        return super.requestRectangleOnScreen(rectangle, immediate);
    }

    /** Shows the rectangle the field asked to show while the container was resizing, if any. */
    @UiThread
    private void showDeferredRectangle() {
        Rect rectangle = mDeferredRectangle;
        if (rectangle == null) return;
        mDeferredRectangle = null;
        super.requestRectangleOnScreen(rectangle, mDeferredRectangleImmediate);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_UP && isEnabled()) {
            mTappedSinceQueued = true;
            // Posted before the tap is handled, so it runs ahead of a click on the field itself.
            removeCallbacks(mTapQueued);
            post(mTapQueued);
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        // A keyboard or panel taller than the room above it leaves nothing for a field that its
        // parent shrinks to make room, as a weighted LinearLayout does. Android takes the focus,
        // and with it the keyboard, from a focused field laid out with no height, even while the
        // keyboard is still on its way, so a focused field, or one above an open panel, keeps a
        // line's height and what's below it runs past the bottom of its parent instead.
        int line = getLineHeight() + getCompoundPaddingTop() + getCompoundPaddingBottom();
        if (mAttachView != null && (mPanelOpen || isFocused()) && getMeasuredHeight() < line) {
            setMeasuredDimension(getMeasuredWidthAndState(), line);
        }
    }

    @Override
    public boolean onKeyPreIme(int keyCode, KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
            clearFocus();
            hideFragment();
        }
        return super.onKeyPreIme(keyCode, event);
    }

    @Override
    protected void onFocusChanged(boolean focused, int direction, Rect previouslyFocusedRect) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect);
        if (focused) {
            showKeyboard();
        } else {
            stopWaitingForKeyboard();
            stopKeyboardReturning();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        mWindowFocusLostAt = hasWindowFocus ? 0 : SystemClock.uptimeMillis();
        if (hasWindowFocus) {
            mRecreated = false;
        }
        if (hasWindowFocus && mKeyboardReturning) {
            if (isFocused()) {
                waitForReturningKeyboard();
            } else {
                stopKeyboardReturning();
            }
        }
        if (hasWindowFocus && mRestoreKeyboard) {
            mRestoreKeyboard = false;
            // Android ignores a request for the keyboard made before the window has the focus, as the
            // one made when the activity restored this field's focus was, and some versions don't
            // bring the keyboard back on their own. The window hands the field to the keyboard after
            // this call, so the request waits for that.
            post(() -> {
                if (isFocused() && !mPanelOpen) {
                    showKeyboard();
                    if (mKeyboardReturning) {
                        // The wait for the keyboard counts from the request, which a busy main
                        // thread may run well after the window has the focus.
                        waitForReturningKeyboard();
                    }
                }
            });
        }
    }

    @Override
    public Parcelable onSaveInstanceState() {
        SavedState state = new SavedState(super.onSaveInstanceState());
        // A keyboard still coming back from the last recreation counts as open, and so does one that
        // closed as the window lost the focus, as it does when the app leaves the screen. That can be
        // before the activity saves its state.
        state.mKeyboardOpen = isFocused() && !mPanelOpen
                && (mKeyboardShown || mKeyboardReturning || isKeyboardClosedByLeaving());
        return state;
    }

    @Override
    public void onRestoreInstanceState(Parcelable state) {
        if (!(state instanceof SavedState)) {
            super.onRestoreInstanceState(state);
            return;
        }
        SavedState saved = (SavedState) state;
        super.onRestoreInstanceState(saved.getSuperState());
        mRestoreKeyboard = saved.mKeyboardOpen;
        mKeyboardReturning = saved.mKeyboardOpen;
        mReturningKeyboardHeight = 0;
        mRecreated = true;
    }

    /**
     * Opens {@code fragment} in the keyboard's place, at the keyboard's height. If the field was
     * tapped after whatever asked for the panel, as when a quick finger taps a button and then the
     * field while the app is busy, the keyboard wins: the panel doesn't open, and the listener is
     * told so.
     */
    @UiThread
    public void showFragment(Fragment fragment) {
        if (mAttachView == null) return;
        if (mTappedSinceQueued) {
            // The field was tapped after whatever asked for this panel, so the keyboard it asked
            // for wins.
            if (mListener != null) {
                mListener.onFragmentHidden();
            }
            return;
        }

        mPanelHeight = getPanelHeight(getKeyboardHeight());
        mPanelOpen = true;
        mBackCallback.setEnabled(true);
        stopWaitingForKeyboard();
        // A keyboard that's open, or that the field asked for a moment ago, is sent away now.
        // Android may still show it first, even after the field has asked for the keyboard again.
        mKeyboardLeaving = isKeyboardSeen() || (mKeyboardAskedAt != 0
                && SystemClock.uptimeMillis() - mKeyboardAskedAt < KEYBOARD_WAIT_MS);
        mLeavingKeyboardSeen = false;
        removeCallbacks(mForgetLeavingKeyboard);
        clearFocus();

        mPendingPanel = fragment;
        mContext.getSupportFragmentManager().beginTransaction()
                .replace(mAttachView.getId(), fragment)
                .runOnCommit(() -> {
                    if (mPendingPanel == fragment) {
                        mPendingPanel = null;
                    }
                })
                .commitAllowingStateLoss();
        update();
    }

    /**
     * Opens the keyboard. An open panel stays under it until the keyboard covers it, so the views
     * above don't move in between.
     */
    @UiThread
    public void showKeyboard() {
        if (mListener != null) {
            mListener.onFragmentHidden();
        }
        InputMethodManager imm = (InputMethodManager) mContext.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (!mPanelOpen) {
            mKeyboardAskedAt = SystemClock.uptimeMillis();
            imm.showSoftInput(this, 0);
            return;
        }
        // If no keyboard comes, the panel closes anyway: at once when the keyboard says it won't
        // show, as with a hardware keyboard, or when it opens floating, which only Android 11 and up
        // report. Before that, a floating keyboard leaves the window as it was, so the panel closes
        // after a wait in which nothing has moved. With a hardware keyboard attached, the keyboard
        // may say it's showing and then show nothing, so the panel waits there too.
        mWaitingForKeyboard = true;
        mKeyboardRequests++;
        if (Build.VERSION.SDK_INT < 30 || hasHardwareKeyboard()) {
            waitForKeyboard();
        }
        if (mKeyboardLeaving) {
            removeCallbacks(mForgetLeavingKeyboard);
            postDelayed(mForgetLeavingKeyboard, KEYBOARD_WAIT_MS);
        }
        imm.showSoftInput(this, 0, new ShowKeyboardResult(this));
    }

    private void hideFragment() {
        if (mListener != null) {
            mListener.onFragmentHidden();
        }
        stopWaitingForKeyboard();
        if (mAttachView != null) {
            FragmentManager fragments = mContext.getSupportFragmentManager();
            // A panel asked for a moment ago may not be in the container yet. The transaction adding
            // it runs before this one, which removes it then.
            Fragment panel = mPendingPanel != null
                    ? mPendingPanel : fragments.findFragmentById(mAttachView.getId());
            mPendingPanel = null;
            if (panel != null) {
                fragments.beginTransaction().remove(panel).commitAllowingStateLoss();
            }
        }
        mPanelOpen = false;
        mBackCallback.setEnabled(false);
        update();
    }

    /** Closes the keyboard and the panel. */
    @UiThread
    public void hideKeyboard() {
        clearFocus();
        hideFragment();
    }

    /** Opens panels in the view with this id, at the bottom of the layout, in place of {@code R.id.container}. */
    @UiThread
    public void setContainer(int id) {
        View container = mContext.findViewById(id);
        if (container != null) {
            attach(container);
        }
    }

    /** Returns true if a panel is open. */
    @UiThread
    public boolean getFragmentVisibility() {
        return mPanelOpen;
    }

    /**
     * Returns true if the keyboard is open along the bottom of the window. A floating keyboard,
     * which covers none of it, doesn't count.
     */
    @UiThread
    public boolean getKeyboardVisibility() {
        return getKeyboardHeight() > 0;
    }

    @UiThread
    public void setOnFragmentHiddenListener(OnFragmentHiddenListener listener) {
        mListener = listener;
    }

    @Override
    public void clearFocus() {
        InputMethodManager mgr = (InputMethodManager) mContext.getSystemService(Context.INPUT_METHOD_SERVICE);
        mgr.hideSoftInputFromWindow(getWindowToken(), 0);
        // Clearing focus hands it to the first focusable view, which is this one in a layout with no
        // other, and focusing it would open the keyboard again over the panel.
        mClearingFocus = true;
        try {
            super.clearFocus();
        } finally {
            mClearingFocus = false;
        }
    }

    @Override
    public boolean requestFocus(int direction, Rect previouslyFocusedRect) {
        if (mClearingFocus) return false;
        // Before Android 9, a window gives its first focusable view the focus as it opens. A panel
        // reopened after the activity was recreated would close for a keyboard that this focus
        // asks for and doesn't get, since the window doesn't have the focus yet.
        if (mPanelOpen && !hasWindowFocus()) return false;
        return super.requestFocus(direction, previouslyFocusedRect);
    }

    /** Forgets the keyboard heights remembered by display size. */
    @VisibleForTesting
    static void forgetKeyboardHeights() {
        sKeyboardHeights.clear();
    }

    /** Uses {@code insets} in place of the window's, or the window's again if null. */
    @VisibleForTesting
    void setWindowInsetsForTest(@Nullable WindowInsetsCompat insets) {
        mTestInsets = insets;
        update();
    }

    /** Uses {@code frame} in place of the window's visible frame, or the window's again if null. */
    @VisibleForTesting
    void setWindowFrameForTest(@Nullable Rect frame) {
        mTestFrame = frame;
        update();
    }

    /**
     * Takes the keyboard's answer to {@link #showKeyboard}, one of {@link InputMethodManager}'s
     * {@code RESULT_} codes.
     */
    @UiThread
    @VisibleForTesting
    void onShowKeyboardResult(int result) {
        if (mWaitingForKeyboard && (result == InputMethodManager.RESULT_HIDDEN
                || result == InputMethodManager.RESULT_UNCHANGED_HIDDEN)) {
            // No keyboard is coming, so there's nothing to hold the panel's place for.
            removeCallbacks(mClosePanelWithoutKeyboard);
            post(mClosePanelWithoutKeyboard);
        }
    }

    /** Starts, or starts over, the wait for the keyboard the field asked for. */
    private void waitForKeyboard() {
        removeCallbacks(mClosePanelWithoutKeyboard);
        postDelayed(mClosePanelWithoutKeyboard, KEYBOARD_WAIT_MS);
    }

    /** Starts, or starts over, the wait for the keyboard to start coming back after a recreation. */
    private void waitForReturningKeyboard() {
        removeCallbacks(mStopKeyboardReturning);
        postDelayed(mStopKeyboardReturning, KEYBOARD_WAIT_MS);
    }

    /** Stops keeping the keyboard's place after a recreation, and lets the container follow it. */
    private void stopKeyboardReturning() {
        removeCallbacks(mStopKeyboardReturning);
        if (mKeyboardReturning) {
            mKeyboardReturning = false;
            update();
        }
    }

    private void stopWaitingForKeyboard() {
        mWaitingForKeyboard = false;
        removeCallbacks(mClosePanelUnderKeyboard);
        removeCallbacks(mClosePanelWithoutKeyboard);
    }

    private void attach(View container) {
        if (Build.VERSION.SDK_INT >= 30 && mAttachView != null) {
            ViewCompat.setWindowInsetsAnimationCallback(mAttachView, null);
        }
        // The old container's animations won't report their ends.
        mKeyboardAnimations = 0;
        mAnimatingInsets = null;
        mAttachView = container;
        container.getLayoutParams().height = 0;
        container.setVisibility(View.VISIBLE);
        container.requestLayout();
        if (Build.VERSION.SDK_INT >= 30) {
            // Follows the keyboard frame by frame as it opens and closes. Older versions report only
            // where the keyboard ends up.
            ViewCompat.setWindowInsetsAnimationCallback(container, new KeyboardAnimationCallback());
        }
    }

    /**
     * Sizes the container for the keyboard, the panel and the navigation bar as they are now.
     * Returns true if its size changed.
     */
    private boolean update() {
        View container = mAttachView;
        // Not ViewCompat.isLaidOut: before API 19 it's false for a view of zero height, which an
        // empty container is.
        if (container == null || !ViewCompat.isAttachedToWindow(container)) return false;
        View root = getRootView();
        int rootHeight = root.getHeight();
        if (rootHeight == 0) return false;
        if (isFrameAheadOfViews(root)) return false;

        WindowInsetsCompat insets = getWindowInsets();
        int bottom = getContainerBottom(container, root, rootHeight);
        int idle = getIdleBottom(insets, rootHeight);
        int keyboardTop = getKeyboardTop(insets, rootHeight, idle);
        if (mKeyboardAnimations > 0 && mKeyboardHeightBeforeAnimation > 0
                && mKeyboardHeightBeforeAnimation == getKeyboardHeight()) {
            // The keyboard is animating to where the container already holds room for it. After a
            // recreation, Android reports the keyboard open and then slides it in from nothing, and
            // following that would drop the views above to the bottom and lift them again.
            keyboardTop = idle - mKeyboardHeightBeforeAnimation;
        }
        mLastKeyboardHeight = idle - keyboardTop;

        if (rootHeight != mLastWindowHeight || keyboardTop != mLastKeyboardTop) {
            if (mLastWindowHeight != 0 && rootHeight != mLastWindowHeight) {
                // The window was resized, as a split screen is, so an open panel's height, or the
                // height kept for a keyboard coming back, is chosen again for its new size.
                mPanelHeight = 0;
                mReturningKeyboardHeight = 0;
            }
            mLastWindowHeight = rootHeight;
            mLastKeyboardTop = keyboardTop;
            if (mKeyboardReturning && hasWindowFocus()) {
                // The keyboard is still on the move, perhaps closing before it opens again on a
                // slow device, so it gets as long again to start opening.
                waitForReturningKeyboard();
            }
            if (mWaitingForKeyboard && Build.VERSION.SDK_INT < 30) {
                // Something moved, perhaps a keyboard that's slow to start, so the wait starts over.
                waitForKeyboard();
            }
        }

        boolean seen = keyboardTop < idle || mKeyboardAnimations > 0 || isKeyboardFloating();
        if (seen) {
            mKeyboardAskedAt = 0;
        }
        if (mKeyboardLeaving) {
            if (seen) {
                mLeavingKeyboardSeen = true;
            } else if (mLeavingKeyboardSeen) {
                // The keyboard the panel replaced has gone. The one the field asked for since
                // couldn't start before then, so the wait for it starts over.
                mKeyboardLeaving = false;
                removeCallbacks(mForgetLeavingKeyboard);
                if (mWaitingForKeyboard && (Build.VERSION.SDK_INT < 30 || hasHardwareKeyboard())) {
                    waitForKeyboard();
                }
            }
        }

        if (keyboardTop < idle && mKeyboardAnimations == 0) {
            // The keyboard is open, and not partway through opening or closing.
            int keyboard = idle - keyboardTop;
            if (keyboard >= dp(MIN_PANEL_HEIGHT_DP) && hasWindowFocus()) {
                // A shorter keyboard says nothing about the room a panel needs. A window without the
                // focus doesn't have the keyboard, and may be told of one left from before the
                // activity was recreated.
                sKeyboardHeights.put(getDisplaySize(), keyboard);
            }
            if (mPanelOpen && mKeyboardLeaving && keyboard > mPanelHeight) {
                // The panel opened before the keyboard it replaced had shown, so it didn't know the
                // keyboard's height. It takes it now, so the field doesn't follow that keyboard up
                // and back down.
                mPanelHeight = getPanelHeight(keyboard);
            }
            if (mPanelOpen && mWaitingForKeyboard) {
                if (mTestInsets != null || Build.VERSION.SDK_INT >= 30) {
                    mClosePanelUnderKeyboard.run();
                } else {
                    // Older versions report the keyboard's place as it starts to slide in, so the
                    // panel stays under it until it has.
                    removeCallbacks(mClosePanelUnderKeyboard);
                    postDelayed(mClosePanelUnderKeyboard,
                            getResources().getInteger(android.R.integer.config_mediumAnimTime));
                }
            }
        } else if (mPanelOpen && mWaitingForKeyboard && isKeyboardFloating()) {
            // A floating keyboard covers none of the panel, so there's nothing to hold its place for.
            removeCallbacks(mClosePanelUnderKeyboard);
            post(mClosePanelUnderKeyboard);
        }

        if (mKeyboardShown && keyboardTop >= idle) {
            mKeyboardClosedAt = SystemClock.uptimeMillis();
        }
        mKeyboardShown = keyboardTop < idle;
        if (mPanelOpen && mPanelHeight == 0) {
            mPanelHeight = getPanelHeight(0);
        }
        int target = mPanelOpen ? Math.min(idle - mPanelHeight, keyboardTop) : keyboardTop;
        if (mRecreated && !mKeyboardReturning && !mPanelOpen && isFocused() && !hasWindowFocus()
                && keyboardTop < idle) {
            // Android hides the keyboard as a rotation starts, sometimes before the field saves its
            // state, and then brings it back for the new window, which it tells of the keyboard
            // before giving it the focus. So the keyboard is coming back after all.
            mKeyboardReturning = true;
            mRestoreKeyboard = true;
        }
        if (mKeyboardReturning) {
            // After a recreation, the new window is told of the keyboard where it was in the old
            // one, even in the other orientation, until a moment after it has the focus. Then the
            // keyboard closes and slides in again. The container keeps the keyboard's place through
            // all of that.
            if (mReturningKeyboardHeight == 0) {
                mReturningKeyboardHeight = getPanelHeight(0);
            }
            int held = idle - mReturningKeyboardHeight;
            if (hasWindowFocus() && mKeyboardAnimations > 0) {
                // A keyboard taller than the place kept for it gets room as it slides in.
                target = Math.min(held, target);
            } else if (hasWindowFocus() && keyboardTop < idle
                    && mTestInsets == null && Build.VERSION.SDK_INT < 30) {
                // Older versions report the keyboard where it will be as it starts to slide in, and
                // don't close it first.
                mKeyboardReturning = false;
                removeCallbacks(mStopKeyboardReturning);
            } else {
                target = held;
            }
        }
        int height = spacerHeight(bottom, target);
        // The part of the container behind the navigation bar, which a panel keeps clear of.
        int behindBars = Math.max(0, bottom - idle);

        ViewGroup.LayoutParams params = container.getLayoutParams();
        if (params.height == height && container.getPaddingBottom() == behindBars) {
            return false;
        }
        params.height = height;
        setBottomPadding(container, behindBars);
        container.requestLayout();
        mContainerResizing = true;
        return true;
    }

    /**
     * Returns true if the window's frame has changed width but the views in it haven't yet. When the
     * display turns or folds, the window is told of its frame and the keyboard on the new display
     * before its views are laid out for it, or before its activity is recreated for it. Following
     * that would move the views for nothing, save the keyboard as closed, and remember its height
     * for the wrong display, so nothing changes until the views catch up. Views that keep their
     * width, as a fixed-size window's may, catch up after a moment.
     */
    private boolean isFrameAheadOfViews(View root) {
        int frameWidth = getWindowFrame().width();
        int rootWidth = root.getWidth();
        if (mLastFrameWidth != 0 && frameWidth != mLastFrameWidth && rootWidth == mLastRootWidth) {
            long now = SystemClock.uptimeMillis();
            if (mFrameChangedAt == 0) {
                mFrameChangedAt = now;
                postDelayed(mUpdate, KEYBOARD_WAIT_MS);
            }
            if (now - mFrameChangedAt < KEYBOARD_WAIT_MS) return true;
        }
        mFrameChangedAt = 0;
        mLastFrameWidth = frameWidth;
        mLastRootWidth = rootWidth;
        return false;
    }

    /** Returns the window's visible frame on the screen. */
    private Rect getWindowFrame() {
        Rect frame = new Rect();
        if (mTestFrame != null) {
            frame.set(mTestFrame);
        } else {
            getRootView().getWindowVisibleDisplayFrame(frame);
        }
        return frame;
    }

    /**
     * Returns where the container's bottom edge is in the window as laid out, or where it would be if
     * the views above it fit.
     */
    private static int getContainerBottom(View container, View root, int rootHeight) {
        int[] location = new int[2];
        // A panned window is drawn higher than it's laid out, and a view's location in the window
        // includes the pan, as the root view's does. Measuring from the root view leaves it out.
        root.getLocationInWindow(location);
        int pan = location[1];
        container.getLocationInWindow(location);
        int bottom = location[1] - pan + container.getHeight();
        // When the views above can't shrink enough, the container overflows its parent, and making
        // it taller would push its bottom further down and ask for taller still. Its bottom is
        // taken from its parent instead, which doesn't move with it.
        if (container.getParent() instanceof View) {
            View parent = (View) container.getParent();
            parent.getLocationInWindow(location);
            int margin = container.getLayoutParams() instanceof ViewGroup.MarginLayoutParams
                    ? ((ViewGroup.MarginLayoutParams) container.getLayoutParams()).bottomMargin : 0;
            bottom = Math.min(bottom,
                    location[1] - pan + parent.getHeight() - parent.getPaddingBottom() - margin);
        }
        return Math.min(bottom, rootHeight);
    }

    /** Sets a view's bottom padding, keeping its start and end padding in either layout direction. */
    private static void setBottomPadding(View view, int bottom) {
        if (Build.VERSION.SDK_INT >= 17) {
            view.setPaddingRelative(view.getPaddingStart(), view.getPaddingTop(), view.getPaddingEnd(), bottom);
        } else {
            view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(), bottom);
        }
    }

    /**
     * Returns the container's height: the distance from its bottom edge up to where the views above
     * it should end, or zero if the layout already ends there or above.
     */
    @VisibleForTesting
    static int spacerHeight(int containerBottom, int target) {
        return Math.max(0, containerBottom - target);
    }

    /**
     * Returns a panel's height above the navigation bar.
     *
     * @param keyboard     the open keyboard's height, or 0 if it's closed
     * @param remembered   the keyboard's last height on this display, or 0 if none is known
     * @param typical      a typical keyboard's height
     * @param min          the least height, which a shorter keyboard doesn't set
     * @param windowHeight the window's height
     */
    @VisibleForTesting
    static int panelHeight(int keyboard, int remembered, int typical, int min, int windowHeight) {
        int height;
        if (keyboard >= min) {
            height = keyboard;
        } else if (remembered >= min) {
            height = remembered;
        } else {
            height = Math.min(typical, (int) (windowHeight * TYPICAL_PANEL_FRACTION));
        }
        return Math.min(Math.max(height, min), (int) (windowHeight * MAX_PANEL_FRACTION));
    }

    /**
     * Returns the keyboard's top edge in the window as laid out.
     *
     * @param visibleBottom the bottom of the window's visible frame, on the screen
     * @param rootScreenY   the root view's top on the screen
     * @param rootWindowY   the root view's top in the window
     * @param idle          where the window's content ends when the keyboard is closed
     */
    @VisibleForTesting
    static int keyboardTop(int visibleBottom, int rootScreenY, int rootWindowY, int idle) {
        // A panned window is drawn higher than it's laid out, and both of the root view's locations
        // include the pan, so their difference is where the window's top is on the screen.
        return Math.min(idle, visibleBottom - (rootScreenY - rootWindowY));
    }

    /** Returns the keyboard's height above the navigation bar once it's done moving, or 0 if it's closed. */
    private int getKeyboardHeight() {
        int rootHeight = getRootView().getHeight();
        if (rootHeight == 0) return 0;
        WindowInsetsCompat insets = getSettledInsets();
        int idle = getIdleBottom(insets, rootHeight);
        return idle - getKeyboardTop(insets, rootHeight, idle);
    }

    /**
     * Returns true if the keyboard is open but covers none of the window above the navigation bar, as
     * a floating keyboard does. Only Android 11 and up say so, and Android 11 reports a floating
     * keyboard's inset as the navigation bar's height rather than none.
     */
    private boolean isKeyboardFloating() {
        // Before then, the support library makes up the keyboard's inset from the window's, so it
        // can't be told from the navigation bar's.
        if (Build.VERSION.SDK_INT < 30) return false;
        WindowInsetsCompat insets = getSettledInsets();
        return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())
                && insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
                        <= getNavigationBarHeight(insets);
    }

    /**
     * Returns true if, before Android 11, the window has lost the focus and the keyboard closed as it
     * did. The keyboard may close a moment before the window hears that it lost the focus, or after.
     * From Android 11 the keyboard is read from the window's insets, which still show it when the
     * state is saved, so it's saved as it is.
     */
    private boolean isKeyboardClosedByLeaving() {
        return Build.VERSION.SDK_INT < 30 && mWindowFocusLostAt != 0 && mKeyboardClosedAt != 0
                && mKeyboardClosedAt >= mWindowFocusLostAt - KEYBOARD_CLOSED_BY_LEAVING_MS;
    }

    /** Returns true if the keyboard is open, opening or closing, docked or floating. */
    private boolean isKeyboardSeen() {
        return getKeyboardHeight() > 0 || mKeyboardAnimations > 0 || isKeyboardFloating();
    }

    /** Returns the height for a panel opening now, given the keyboard's height if it's open, or 0. */
    private int getPanelHeight(int keyboard) {
        Integer remembered = sKeyboardHeights.get(getDisplaySize());
        return panelHeight(keyboard, remembered != null ? remembered : 0,
                getResources().getDimensionPixelSize(R.dimen.keyboard_height),
                dp(MIN_PANEL_HEIGHT_DP), getRootView().getHeight());
    }

    /** Returns true if a hardware keyboard is attached and open. */
    private boolean hasHardwareKeyboard() {
        Configuration config = getResources().getConfiguration();
        return config.keyboard != Configuration.KEYBOARD_NOKEYS
                && config.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO;
    }

    /** Returns the display's size, which turns with it, unlike a split screen window's. */
    private static Point getDisplaySize() {
        DisplayMetrics metrics = Resources.getSystem().getDisplayMetrics();
        return new Point(metrics.widthPixels, metrics.heightPixels);
    }

    private int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    /** Returns the window's insets as drawn, partway through any keyboard animation. */
    @Nullable
    private WindowInsetsCompat getWindowInsets() {
        if (mAnimatingInsets != null) return mAnimatingInsets;
        return getSettledInsets();
    }

    /** Returns the window's insets as they'll be once any keyboard animation ends. */
    @Nullable
    private WindowInsetsCompat getSettledInsets() {
        if (mTestInsets != null) return mTestInsets;
        return ViewCompat.getRootWindowInsets(this);
    }

    /** Returns the height of the navigation bar along the bottom of the window. */
    private static int getNavigationBarHeight(@Nullable WindowInsetsCompat insets) {
        if (insets == null) return 0;
        return insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
    }

    /**
     * Returns where the window's content ends when the keyboard is closed: the root view's height
     * less the part of it behind a navigation bar along the bottom of the screen.
     */
    private int getIdleBottom(@Nullable WindowInsetsCompat insets, int rootHeight) {
        if (insets != null || Build.VERSION.SDK_INT >= 23) {
            return rootHeight - getNavigationBarHeight(insets);
        }
        // Before Android 6 a window's insets can't be read, but the display's size leaves out a
        // navigation bar along the bottom of the screen, so any of the window below that is behind
        // the bar. A bar along a side, or none, leaves the display's full height. Display#getSize is
        // deprecated from Android 11, in favour of window metrics that don't exist before then.
        View root = getRootView();
        Display display = ViewCompat.getDisplay(root);
        if (display == null) return rootHeight;
        if (Build.VERSION.SDK_INT >= 16
                && (root.getWindowSystemUiVisibility() & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) != 0) {
            return rootHeight;
        }
        Point size = new Point();
        display.getSize(size);
        int[] location = new int[2];
        root.getLocationOnScreen(location);
        int screenY = location[1];
        root.getLocationInWindow(location);
        return idleBottom(size.y, screenY, location[1], rootHeight);
    }

    /**
     * Returns where the window's content ends above a navigation bar along the bottom of the screen.
     *
     * @param barTop      the navigation bar's top edge on the screen, or the screen's bottom edge
     * @param rootScreenY the root view's top on the screen
     * @param rootWindowY the root view's top in the window
     * @param rootHeight  the root view's height
     */
    @VisibleForTesting
    static int idleBottom(int barTop, int rootScreenY, int rootWindowY, int rootHeight) {
        // A panned window is drawn higher than it's laid out, and both of the root view's locations
        // include the pan, so their difference is where the window's top is on the screen.
        return Math.max(0, Math.min(rootHeight, barTop - (rootScreenY - rootWindowY)));
    }

    /**
     * Returns the keyboard's top edge in the window as laid out, or {@code idle} when it's closed.
     *
     * @param idle where the window's content ends when the keyboard is closed
     */
    private int getKeyboardTop(@Nullable WindowInsetsCompat insets, int rootHeight, int idle) {
        if (mTestInsets != null || Build.VERSION.SDK_INT >= 30) {
            if (insets == null) return idle;
            int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
            return Math.min(idle, rootHeight - ime);
        }
        // Before Android 11, a window gets the keyboard's insets only if it's resized for the
        // keyboard. A panned window's visible frame still ends at the keyboard.
        View root = getRootView();
        Rect frame = getWindowFrame();
        int[] location = new int[2];
        root.getLocationOnScreen(location);
        int screenY = location[1];
        root.getLocationInWindow(location);
        return keyboardTop(frame.bottom, screenY, location[1], idle);
    }

    /** Resizes the container in step with the keyboard as it opens and closes. */
    private class KeyboardAnimationCallback extends WindowInsetsAnimationCompat.Callback {
        KeyboardAnimationCallback() {
            super(DISPATCH_MODE_CONTINUE_ON_SUBTREE);
        }

        @Override
        public void onPrepare(@NonNull WindowInsetsAnimationCompat animation) {
            if (isKeyboard(animation)) {
                if (mKeyboardAnimations++ == 0) {
                    // The window is laid out for where the keyboard ends up before the animation's
                    // first frame, so until that frame the views stay where they are now. Otherwise
                    // a panel would close under a keyboard that hasn't arrived, and the views above
                    // would drop to the bottom and then ride up with it.
                    mAnimatingInsets = getSettledInsets();
                    mKeyboardHeightBeforeAnimation = mLastKeyboardHeight;
                }
            }
        }

        @NonNull
        @Override
        public WindowInsetsCompat onProgress(@NonNull WindowInsetsCompat insets,
                                             @NonNull List<WindowInsetsAnimationCompat> runningAnimations) {
            if (mKeyboardAnimations > 0) {
                mAnimatingInsets = insets;
                update();
            }
            return insets;
        }

        @Override
        public void onEnd(@NonNull WindowInsetsAnimationCompat animation) {
            if (isKeyboard(animation) && mKeyboardAnimations > 0 && --mKeyboardAnimations == 0) {
                mAnimatingInsets = null;
                if (mKeyboardReturning && hasWindowFocus()) {
                    if (getKeyboardHeight() > 0) {
                        stopKeyboardReturning();
                    } else {
                        // The keyboard closed, as it may before it opens again, so it gets as long
                        // again to start opening.
                        waitForReturningKeyboard();
                    }
                }
                update();
            }
        }

        private boolean isKeyboard(WindowInsetsAnimationCompat animation) {
            return (animation.getTypeMask() & WindowInsetsCompat.Type.ime()) != 0;
        }
    }

    /**
     * Passes the keyboard's answer to {@link #showKeyboard} on. It holds the field weakly, since the
     * keyboard's process may hold it for a while.
     */
    @VisibleForTesting
    static class ShowKeyboardResult extends ResultReceiver {
        /** The field that asked for the keyboard. */
        private final WeakReference<SwapEditText> mField;

        /** Which of the field's requests this answers. See {@link SwapEditText#mKeyboardRequests}. */
        private final int mRequest;

        ShowKeyboardResult(SwapEditText field) {
            super(new Handler(Looper.getMainLooper()));
            mField = new WeakReference<>(field);
            mRequest = field.mKeyboardRequests;
        }

        @Override
        protected void onReceiveResult(int resultCode, Bundle resultData) {
            SwapEditText field = mField.get();
            // An answer to an older request says nothing about the keyboard asked for since.
            if (field != null && field.mKeyboardRequests == mRequest) {
                field.onShowKeyboardResult(resultCode);
            }
        }
    }

    /** What the field restores after its activity is recreated, besides its text. */
    static class SavedState extends View.BaseSavedState {
        /** True if the keyboard was open for this field. */
        boolean mKeyboardOpen;

        SavedState(Parcelable superState) {
            super(superState);
        }

        SavedState(Parcel source) {
            super(source);
            mKeyboardOpen = source.readInt() != 0;
        }

        /**
         * Reads the state with {@code loader}, so a super state from a class the framework's loader
         * can't see, such as a subclass's, restores too.
         */
        @RequiresApi(24)
        SavedState(Parcel source, @Nullable ClassLoader loader) {
            super(source, loader);
            mKeyboardOpen = source.readInt() != 0;
        }

        @Override
        public void writeToParcel(Parcel out, int flags) {
            super.writeToParcel(out, flags);
            out.writeInt(mKeyboardOpen ? 1 : 0);
        }

        /** Reads the state back from a parcel, with the caller's class loader where there is one. */
        public static final Parcelable.Creator<SavedState> CREATOR = new Parcelable.ClassLoaderCreator<SavedState>() {
            @Override
            public SavedState createFromParcel(Parcel source, @Nullable ClassLoader loader) {
                // Before API 24, BaseSavedState can't take a class loader.
                return Build.VERSION.SDK_INT >= 24 ? new SavedState(source, loader) : new SavedState(source);
            }

            @Override
            public SavedState createFromParcel(Parcel source) {
                return createFromParcel(source, null);
            }

            @Override
            public SavedState[] newArray(int size) {
                return new SavedState[size];
            }
        };
    }

    public interface OnFragmentHiddenListener {
        void onFragmentHidden();
    }
}
