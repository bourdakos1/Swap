package com.xlythe.swap;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

/**
 * A conversation screen: a list, the text field, and the panel's container at the bottom. Its
 * layout's bottom padding stands in for an app that pads its layout for the system's insets.
 */
public class SwapTestActivity extends FragmentActivity {
    /** The bottom padding the layout gets, in pixels. */
    static final String EXTRA_BOTTOM_PADDING = "bottom_padding";

    /**
     * The text field's id, the same each time the activity is created, so the field's state comes
     * back after a recreation as it does for a field inflated from a layout.
     */
    static final int EDIT_TEXT_ID = 0x00c0ffee;

    /** The text field under test. */
    SwapEditText editText;

    /** The container the panel opens in. */
    View container;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, 0, 0, getIntent().getIntExtra(EXTRA_BOTTOM_PADDING, 0));
        root.addView(new View(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        editText = new SwapEditText(this);
        editText.setId(EDIT_TEXT_ID);
        root.addView(editText, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container = new FrameLayout(this);
        container.setId(R.id.container);
        root.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
    }

    /** A panel's content. */
    public static class PanelFragment extends Fragment {}
}
