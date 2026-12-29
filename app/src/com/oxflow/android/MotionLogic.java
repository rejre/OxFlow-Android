package com.oxflow.android;

import java.util.List;

/** Pure motion decisions, kept Android-free so they can be unit tested. */
final class MotionLogic {
    private MotionLogic() {}

    /** App switch and the system animator scale must both allow motion. */
    static boolean effectiveMotion(boolean appOn, float animatorScale) {
        return appOn && animatorScale != 0f;
    }

    /** Percent text rolls only when the displayed integer actually changes. */
    static boolean shouldRollPercent(int shown, int target) {
        return shown >= 0 && target >= 0 && shown != target;
    }

    static int percentInt(float pct) {
        if (pct < 0) return -1;
        return Math.max(0, Math.min(100, Math.round(pct)));
    }

    /**
     * Target slot while dragging a row: neighbours yield once the dragged
     * row passes half of a neighbour's height (no momentum, no bounce).
     */
    static int dragTargetIndex(int start, float dy, int rowStep, int count) {
        if (count <= 0) return 0;
        if (rowStep <= 0) return clamp(start, 0, count - 1);
        int steps = Math.round(dy / rowStep);
        return clamp(start + steps, 0, count - 1);
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    /** Move one element, preserving the relative order of the rest. */
    static <T> void move(List<T> list, int from, int to) {
        if (list == null || from == to) return;
        if (from < 0 || from >= list.size() || to < 0 || to >= list.size()) return;
        T item = list.remove(from);
        list.add(to, item);
    }
}
