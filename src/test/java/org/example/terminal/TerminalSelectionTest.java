package org.example.terminal;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerminalSelectionTest {
    @Test void characterSelectionSupportsForwardAndReverseDragging() {
        TerminalBuffer t = new TerminalBuffer(20, 3); t.accept("hello world");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(0, 1, TerminalSelection.Mode.CHARACTER); assertFalse(s.hasSelection());
        s.extend(0, 5); assertEquals("ello", s.text());
        assertTrue(s.contains(0, 1)); assertFalse(s.contains(0, 5));
        s.begin(0, 5, TerminalSelection.Mode.CHARACTER); s.extend(0, 1);
        assertEquals("ello", s.text());
    }
    @Test void characterSelectionPreservesExplicitlySelectedSpaces() {
        TerminalBuffer t = new TerminalBuffer(6, 2); t.accept("word");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(0, 2, TerminalSelection.Mode.CHARACTER); s.extend(0, 6);
        assertEquals("rd  ", s.text());
    }
    @Test void selectionSpansHistoryAndLiveScreen() {
        TerminalBuffer t = new TerminalBuffer(8, 2, 5); t.accept("first\r\nsecond\r\nthird");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(t.firstRetainedLine(), 2, TerminalSelection.Mode.CHARACTER);
        s.extend(t.lastRetainedLine(), 3);
        assertEquals("rst\nsecond\nthi", s.text());
    }
    @Test void doubleClickSelectsWordsAndDraggingExtendsByWholeWords() {
        TerminalBuffer t = new TerminalBuffer(30, 2); t.accept("hello alpha_beta world");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(0, 10, TerminalSelection.Mode.WORD); assertEquals("alpha_beta", s.text());
        s.extend(0, 20); assertEquals("alpha_beta world", s.text());
        s.extend(0, 1); assertEquals("hello alpha_beta", s.text());
    }
    @Test void wordSelectionDistinguishesPunctuationAndWhitespace() {
        TerminalBuffer t = new TerminalBuffer(20, 2); t.accept("one...  two");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(0, 4, TerminalSelection.Mode.WORD); assertEquals("...", s.text());
        s.begin(0, 6, TerminalSelection.Mode.WORD); assertEquals("  ", s.text());
    }
    @Test void tripleClickAndDraggingSelectWholeLinesInEitherDirection() {
        TerminalBuffer t = new TerminalBuffer(10, 3); t.accept("one\r\ntwo\r\nthree");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(1, 2, TerminalSelection.Mode.LINE); assertEquals("two\n", s.text());
        s.extend(2, 1); assertEquals("two\nthree\n", s.text());
        s.extend(0, 1); assertEquals("one\ntwo\n", s.text());
    }
    @Test void rectangularSelectionKeepsColumnsAndSpacesInBothDirections() {
        TerminalBuffer t = new TerminalBuffer(8, 3); t.accept("abcde\r\n12345\r\nX");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(0, 1, TerminalSelection.Mode.RECTANGULAR); s.extend(2, 4);
        assertEquals("bcd\n234\n   ", s.text());
        assertTrue(s.contains(1, 3)); assertFalse(s.contains(1, 4));
        s.begin(2, 4, TerminalSelection.Mode.RECTANGULAR); s.extend(0, 1);
        assertEquals("bcd\n234\n   ", s.text());
    }
    @Test void selectionKeepsItsTextAndLineAnchorsAsNewOutputArrives() {
        TerminalBuffer t = new TerminalBuffer(8, 2, 5); t.accept("one\r\ntwo");
        TerminalSelection s = new TerminalSelection(t);
        s.begin(0, 0, TerminalSelection.Mode.WORD); t.accept("\r\nthree\r\nfour");
        assertEquals("one", s.text()); assertTrue(s.contains(0, 1));
        t.scrollToOffset(2); assertTrue(s.contains(t.viewportFirstLine(), 1));
    }
    @Test void expirationClearsSelectionInsteadOfHighlightingRecycledRows() {
        TerminalBuffer t = new TerminalBuffer(8, 2, 1); t.accept("one\r\ntwo");
        TerminalSelection s = new TerminalSelection(t); s.begin(0, 0, TerminalSelection.Mode.WORD);
        t.accept("\r\nthree"); assertTrue(s.hasSelection());
        t.accept("\r\nfour"); assertFalse(s.hasSelection()); assertEquals("", s.text());
    }
    @Test void resetHistoryEraseAndScreenSwitchClearSelection() {
        TerminalBuffer t = new TerminalBuffer(8, 2, 5); t.accept("one\r\ntwo\r\nthree");
        TerminalSelection s = new TerminalSelection(t); s.selectAll();
        t.accept("\033[3J"); assertFalse(s.hasSelection());
        t.accept("\033[Hshell"); s.begin(t.lastRetainedLine() - 1, 0, TerminalSelection.Mode.WORD);
        t.accept("\033[?1049h"); assertFalse(s.hasSelection());
        t.accept("app"); s.selectAll(); t.accept("\033[?1049l"); assertFalse(s.hasSelection());
        s.selectAll(); t.reset(); assertFalse(s.hasSelection());
    }
    @Test void selectAllIncludesHistoryAndOriginalWidthsAndIsNotExtendedByNewOutput() {
        TerminalBuffer t = new TerminalBuffer(6, 2, 5); t.accept("abcdef\r\nB\r\nC"); t.resize(3, 2);
        TerminalSelection s = new TerminalSelection(t); s.selectAll();
        assertEquals("abcdef\nB\nC\n", s.text());
        t.accept("\r\nD"); assertEquals("abcdef\nB\nC\n", s.text());
        s.clear(); assertFalse(s.hasSelection());
    }
    @Test void stableLineIdsSurviveHeightShrinkAndZeroHistoryExpiresSelections() {
        TerminalBuffer t = new TerminalBuffer(8, 3, 5); t.accept("one\r\ntwo\r\nthree");
        TerminalSelection s = new TerminalSelection(t); s.begin(0, 0, TerminalSelection.Mode.WORD);
        t.resize(8, 2); assertEquals("one", s.text());
        TerminalBuffer noHistory = new TerminalBuffer(8, 2, 0); noHistory.accept("one\r\ntwo");
        TerminalSelection discarded = new TerminalSelection(noHistory); discarded.begin(0, 0, TerminalSelection.Mode.WORD);
        noHistory.accept("\r\nthree"); assertFalse(discarded.hasSelection());
    }
}
