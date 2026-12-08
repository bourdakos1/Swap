package com.xlythe.swap;

import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * A conversation screen: a list, the text field, and the panel's container at the bottom. Its
 * layout's bottom padding stands in for an app that pads its layout for the system's insets.
 */
public class SwapTestActivity extends FragmentActivity {
    /** The bottom padding the layout gets, in pixels. */
    static final String EXTRA_BOTTOM_PADDING = "bottom_padding";

    /**
     * The height, in pixels, of a row above the text field, as a row of suggested replies is. With
     * it, the field and the container share a composer at the bottom of the layout, and the field
     * is weighted to shrink when the composer runs out of room.
     */
    static final String EXTRA_ROW_ABOVE_FIELD = "row_above_field";

    /**
     * The text field's id, the same each time the activity is created, so the field's state comes
     * back after a recreation as it does for a field inflated from a layout.
     */
    static final int EDIT_TEXT_ID = 0x00c0ffee;

    /** The text field under test. */
    SwapEditText editText;

    /** The container the panel opens in. */
    View container;

    /** Where the text field's bottom edge was in the window each time it asked to be shown. */
    final List<Integer> fieldBottomsWhenShown = new ArrayList<>();

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this) {
            @Override
            public boolean requestChildRectangleOnScreen(View child, Rect rectangle, boolean immediate) {
                int[] location = new int[2];
                editText.getLocationInWindow(location);
                fieldBottomsWhenShown.add(location[1] + editText.getHeight());
                return super.requestChildRectangleOnScreen(child, rectangle, immediate);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, getIntent().getIntExtra(EXTRA_BOTTOM_PADDING, 0));
        root.addView(new View(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        editText = new SwapEditText(this);
        editText.setId(EDIT_TEXT_ID);
        container = new FrameLayout(this);
        container.setId(R.id.container);
        int row = getIntent().getIntExtra(EXTRA_ROW_ABOVE_FIELD, 0);
        if (row > 0) {
            LinearLayout composer = new LinearLayout(this);
            composer.setOrientation(LinearLayout.VERTICAL);
            composer.addView(new View(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, row));
            composer.addView(editText, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            composer.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(composer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            root.addView(editText, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        setContentView(root);
    }

    /** A panel's content. */
    public static class PanelFragment extends Fragment {}
}
