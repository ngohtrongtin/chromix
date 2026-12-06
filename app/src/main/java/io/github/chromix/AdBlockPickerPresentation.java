package io.github.chromix;

/** Tracks page acknowledgements separately from the user's choice to fold the controls. */
final class AdBlockPickerPresentation {
    boolean expanded;
    boolean dockTop;
    private String state = "";
    private long selectionId = -1;

    /** Returns true only when a new selection should move the window away from its target. */
    boolean accept(String next, long selection, double anchorY, boolean error) {
        boolean changed = !next.equals(state);
        boolean newSelection = "selected".equals(next) && (changed || selection != selectionId);
        if (newSelection) {
            expanded = true;
            if (Double.isFinite(anchorY)) dockTop = anchorY > .5;
        } else if (changed && ("selecting".equals(next) || "preview".equals(next) || "saving".equals(next))) {
            expanded = false;
        }
        if (error) expanded = true;
        state = next; selectionId = selection;
        return newSelection;
    }
}
