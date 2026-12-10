package org.example.terminal;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerminalScrollbackTest {
    @Test void retainsLinesThatScrollOffTheScreen() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 5);
        t.accept("A\r\nB\r\nC");
        assertEquals(1, t.scrollbackSize()); assertEquals("B\nC\n", t.viewportText());
        t.scrollLines(1); assertEquals("A\nB\n", t.viewportText());
        assertEquals("B\nC\n", t.screenText());
        t.scrollToBottom(); assertEquals("B\nC\n", t.viewportText());
    }
    @Test void boundedHistoryDropsOldestLinesInOrder() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 2);
        t.accept("A\r\nB\r\nC\r\nD\r\nE");
        assertEquals(2, t.scrollbackSize()); t.scrollLines(999);
        assertEquals(2, t.scrollOffset()); assertEquals("B\nC\n", t.viewportText());
        t.scrollLines(-999); assertEquals("D\nE\n", t.viewportText());
    }
    @Test void incomingLinesKeepHistoryViewportAnchored() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 5);
        t.accept("A\r\nB\r\nC"); t.scrollLines(1); t.accept("\r\nD");
        assertEquals(2, t.scrollOffset()); assertEquals("A\nB\n", t.viewportText());
        assertEquals("C\nD\n", t.screenText());
    }
    @Test void historyExpirationKeepsViewportWithinRetainedLines() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 2);
        t.accept("A\r\nB\r\nC\r\nD"); t.scrollLines(2); t.accept("\r\nE");
        assertEquals(2, t.scrollOffset()); assertEquals("B\nC\n", t.viewportText());
    }
    @Test void liveViewportFollowsIncomingLines() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 5);
        t.accept("A\r\nB\r\nC\r\nD");
        assertEquals(0, t.scrollOffset()); assertEquals("C\nD\n", t.viewportText());
    }
    @Test void historyPreservesColorsAndIsNotModifiedByLaterEditing() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 5);
        t.accept("\033[31;1mA\033[0m\r\nB\r\nC\033[2J"); t.scrollLines(1);
        assertEquals('A', t.viewportCell(0, 0).character);
        assertEquals(1, t.viewportCell(0, 0).foreground); assertTrue(t.viewportCell(0, 0).bold);
    }
    @Test void partialScrollingRegionsDoNotAddHistory() {
        TerminalBuffer t = new TerminalBuffer(4, 3, 5);
        t.accept("A\r\nB\r\nC\033[2;3r\033[3;1H\r\nD");
        assertEquals(0, t.scrollbackSize()); assertEquals('A', t.cell(0, 0).character);
    }
    @Test void alternateScreenDoesNotExposeOrPollutePrimaryHistory() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 5);
        t.accept("A\r\nB\r\nC"); t.scrollLines(1);
        t.accept("\033[?1049hX\r\nY\r\nZ");
        assertEquals(0, t.scrollbackSize()); t.scrollLines(99);
        assertEquals("Y\nZ\n", t.viewportText()); t.accept("\033[?1049l");
        assertEquals(1, t.scrollbackSize()); assertEquals("B\nC\n", t.viewportText());
        t.scrollLines(1); assertEquals("A\nB\n", t.viewportText());
    }
    @Test void screenEraseKeepsHistoryButExplicitHistoryEraseAndResetClearIt() {
        TerminalBuffer t = new TerminalBuffer(4, 2, 5);
        t.accept("A\r\nB\r\nC\033[2J"); assertEquals(1, t.scrollbackSize());
        t.scrollLines(1); t.accept("\033[3J");
        assertEquals(0, t.scrollbackSize()); assertEquals(0, t.scrollOffset());
        t.accept("\033[HA\r\nB\r\nC"); t.reset();
        assertEquals(0, t.scrollbackSize()); assertEquals("\n\n", t.viewportText());
    }
    @Test void resizingPadsOrClipsHistoryWithoutLosingOriginalLineWidth() {
        TerminalBuffer t = new TerminalBuffer(6, 2, 5);
        t.accept("abcdef\r\nB\r\nC"); t.resize(3, 2); t.scrollLines(1);
        assertEquals("abc\nB\n", t.viewportText()); t.resize(8, 2);
        assertEquals("abcdef\nB\n", t.viewportText()); assertEquals(' ', t.viewportCell(0, 7).character);
    }
    @Test void shrinkingHeightMovesDisplacedLinesIntoHistoryAndKeepsCursorVisible() {
        TerminalBuffer t = new TerminalBuffer(4, 3, 5);
        t.accept("A\r\nB\r\nC"); t.resize(4, 2);
        assertEquals("B\nC\n", t.screenText()); assertEquals(1, t.cursorY()); assertEquals(1, t.scrollbackSize());
        t.scrollLines(1); assertEquals("A\nB\n", t.viewportText());
    }
    @Test void zeroCapacityAndWrappedLinesRemainSafe() {
        TerminalBuffer disabled = new TerminalBuffer(4, 2, 0);
        disabled.accept("abcdefghijkl"); disabled.scrollLines(99);
        assertEquals(0, disabled.scrollbackSize()); assertEquals("efgh\nijkl\n", disabled.viewportText());
        TerminalBuffer enabled = new TerminalBuffer(4, 2, 5);
        enabled.accept("abcdefghijkl"); enabled.scrollLines(1); assertEquals("abcd\nefgh\n", enabled.viewportText());
    }
}
