package vn.local.tubepocket.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/** Measures the video art from its real card width so it keeps a widescreen ratio. */
public final class ThumbnailFrame extends FrameLayout {
    public ThumbnailFrame(Context context, AttributeSet attrs) { super(context, attrs); }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int target = Math.round(width * 9f / 16f);
        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(target, MeasureSpec.EXACTLY));
    }
}