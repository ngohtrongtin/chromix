package io.github.chromix.adblock;

import org.junit.Test;
import static org.junit.Assert.*;

public class AdBlockPickerPresentationTest {
    @Test public void selectionOpensOppositeSideButDuplicateEventsRespectManualCollapse() {
        AdBlockPickerPresentation state = new AdBlockPickerPresentation();
        assertFalse(state.accept("selecting", 0, Double.NaN, false));
        assertFalse(state.expanded);
        assertTrue(state.accept("selected", 1, .8, false));
        assertTrue(state.expanded); assertTrue(state.dockTop);
        state.expanded = false;
        assertFalse(state.accept("selected", 1, .8, false));
        assertFalse(state.expanded);
        assertTrue(state.accept("selected", 2, .1, false));
        assertTrue(state.expanded); assertFalse(state.dockTop);
    }

    @Test public void previewFoldsAndItsDuplicatesDoNotUndoManualExpansion() {
        AdBlockPickerPresentation state = new AdBlockPickerPresentation();
        state.accept("selected", 1, .2, false);
        assertFalse(state.accept("preview", 1, .2, false));
        assertFalse(state.expanded);
        state.expanded = true;
        state.accept("preview", 1, .2, false);
        assertTrue(state.expanded);
        state.accept("saving", 1, .2, false);
        assertFalse(state.expanded);
        state.accept("preview", 1, .2, true);
        assertTrue(state.expanded);
    }

    @Test public void unpreviewRestoresEditorAndReselectFreesThePage() {
        AdBlockPickerPresentation state = new AdBlockPickerPresentation();
        state.accept("selected", 1, .9, false);
        state.accept("preview", 1, .9, false);
        state.accept("selected", 1, .9, false);
        assertTrue(state.expanded); assertTrue(state.dockTop);
        state.accept("selecting", 1, Double.NaN, false);
        assertFalse(state.expanded);
        state.accept("selected", 2, Double.NaN, false);
        assertTrue(state.expanded); assertTrue(state.dockTop);
    }
}
