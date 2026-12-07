package io.github.chromix.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Native command buttons wrap at their measured width, retaining script order. */
final class ScriptCommandLayout extends ViewGroup {
    private final int gap;

    ScriptCommandLayout(Context context) {
        super(context);
        gap = Math.round(8 * getResources().getDisplayMetrics().density);
    }

    @Override protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int horizontal = getPaddingLeft() + getPaddingRight();
        int limit = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE
                : Math.max(0, MeasureSpec.getSize(widthSpec) - horizontal);
        int width = 0, height = 0, rowWidth = 0, rowHeight = 0, state = 0;
        boolean hasChild = false;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            measureChild(child, widthSpec, heightSpec);
            int childWidth = child.getMeasuredWidth(), childHeight = child.getMeasuredHeight();
            state = combineMeasuredStates(state, child.getMeasuredState());
            if (hasChild && rowWidth + gap + childWidth > limit) {
                width = Math.max(width, rowWidth); height += rowHeight + gap;
                rowWidth = 0; rowHeight = 0; hasChild = false;
            }
            rowWidth += (hasChild ? gap : 0) + childWidth;
            rowHeight = Math.max(rowHeight, childHeight); hasChild = true;
        }
        width = Math.max(width, rowWidth) + horizontal;
        height += rowHeight + getPaddingTop() + getPaddingBottom();
        setMeasuredDimension(resolveSizeAndState(Math.max(width, getSuggestedMinimumWidth()), widthSpec, state),
                resolveSizeAndState(Math.max(height, getSuggestedMinimumHeight()), heightSpec,
                        state << MEASURED_HEIGHT_STATE_SHIFT));
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int limit = Math.max(0, right - left - getPaddingLeft() - getPaddingRight());
        int first = 0, rowTop = getPaddingTop(), rowWidth = 0, rowHeight = 0;
        boolean hasChild = false;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int childWidth = child.getMeasuredWidth(), childHeight = child.getMeasuredHeight();
            if (hasChild && rowWidth + gap + childWidth > limit) {
                layoutRow(first, i, rowTop, rowHeight);
                first = i; rowTop += rowHeight + gap; rowWidth = 0; rowHeight = 0; hasChild = false;
            }
            rowWidth += (hasChild ? gap : 0) + childWidth;
            rowHeight = Math.max(rowHeight, childHeight); hasChild = true;
        }
        layoutRow(first, getChildCount(), rowTop, rowHeight);
    }

    private void layoutRow(int first, int end, int top, int height) {
        boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
        int edge = rtl ? getWidth() - getPaddingRight() : getPaddingLeft();
        for (int i = first; i < end; i++) {
            View child = getChildAt(i);
            if (child.getVisibility() == GONE) continue;
            int width = child.getMeasuredWidth(), childHeight = child.getMeasuredHeight();
            int x = rtl ? edge - width : edge, y = top + (height - childHeight) / 2;
            child.layout(x, y, x + width, y + childHeight);
            edge += (rtl ? -1 : 1) * (width + gap);
        }
    }
}
