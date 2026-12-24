package butter.droid.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;
import butter.droid.R;

/** Scroll view that moves the first child of its content at a slower rate. */
public class ObservableParallaxScrollView extends ScrollView {
    public enum Direction { UP, DOWN }

    public interface Listener {
        void onScroll(int scrollY, Direction direction);
    }

    private Listener listener;
    private float factor = 1f;
    private boolean overScrollEnabled = true;

    public ObservableParallaxScrollView(Context context) {
        this(context, null);
    }

    public ObservableParallaxScrollView(Context context, AttributeSet attrs) {
        this(context, attrs, android.R.attr.scrollViewStyle);
    }

    public ObservableParallaxScrollView(Context context, AttributeSet attrs, int defStyle) {
        super(context, attrs, defStyle);
        TypedArray values = context.obtainStyledAttributes(attrs, R.styleable.ParallaxScrollView, defStyle, 0);
        factor = Math.max(1f, values.getFloat(R.styleable.ParallaxScrollView_parallax_factor, 1f));
        values.recycle();
    }

    @Override
    protected void onScrollChanged(int left, int top, int oldLeft, int oldTop) {
        super.onScrollChanged(left, top, oldLeft, oldTop);
        View content = getChildAt(0);
        if (content instanceof ViewGroup && ((ViewGroup) content).getChildCount() > 0) {
            View header = ((ViewGroup) content).getChildAt(0);
            header.setTranslationY(top * (1f - 1f / factor));
        }
        if (listener != null && top != oldTop) {
            listener.onScroll(top, top > oldTop ? Direction.DOWN : Direction.UP);
        }
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setOverScrollEnabled(boolean enabled) {
        overScrollEnabled = enabled;
        setOverScrollMode(enabled ? OVER_SCROLL_IF_CONTENT_SCROLLS : OVER_SCROLL_NEVER);
    }

    public boolean isOverScrollEnabled() {
        return overScrollEnabled;
    }
}
