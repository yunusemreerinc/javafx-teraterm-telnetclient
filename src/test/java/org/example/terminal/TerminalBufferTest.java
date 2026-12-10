package org.example.terminal;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TerminalBufferTest {
    @Test void echoedBackspaceSpaceBackspaceErasesLastCharacter() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("abc"); t.accept("\b"); t.accept(" \b");
        assertTrue(t.screenText().startsWith("ab\n"));
        assertEquals(2, t.cursorX());
    }
    @Test void backspaceOnlyMovesCursorAndStopsAtLeftEdge() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("abc\b");
        assertEquals('c', t.cell(0, 2).character);
        t.accept("\b\b\b\b");
        assertEquals(0, t.cursorX());
        assertEquals(0, t.cursorY());
    }
    @Test void echoedDeleteCharacterShiftsRemainingTextAndClearsTail() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("abcde\033[3D\033["); t.accept("P");
        assertTrue(t.screenText().startsWith("abde\n"));
        assertEquals(2, t.cursorX());
        t.accept("\033[999P");
        assertTrue(t.screenText().startsWith("ab\n"));
    }
    @Test void eraseCharactersDoesNotShiftText() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("abcde\033[3D\033[2X");
        assertTrue(t.screenText().startsWith("ab  e\n"));
        assertEquals(2, t.cursorX());
    }
    @Test void colorsPreservePendingWrapAndReportsCursorPosition() {
        TerminalBuffer t = new TerminalBuffer(4, 3);
        StringBuilder reply = new StringBuilder(); t.onResponse(reply::append);
        t.accept("abcd\033[31mE\033[6n");
        assertEquals('E', t.cell(1, 0).character);
        assertEquals("\033[2;2R", reply.toString());
    }
    @Test void resizingAlternateScreenStillRestoresPrimary() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("shell\033[?1049happ"); t.resize(12, 4); t.accept("\033[?1049l");
        assertTrue(t.screenText().startsWith("shell\n"));
    }
    @Test void parsesFragmentedSequencesAndColors() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("hello\033["); t.accept("2;3H\033[31mX");
        assertEquals('X', t.cell(1, 2).character);
        assertEquals(1, t.cell(1, 2).foreground);
        assertEquals('h', t.cell(0, 0).character);
    }
    @Test void carriageReturnAndEraseReplaceProgressLine() {
        TerminalBuffer t = new TerminalBuffer(20, 3);
        t.accept("Downloading 99%\rDone\033[K");
        assertTrue(t.screenText().startsWith("Done\n"));
    }
    @Test void delayedWrapAndScrolling() {
        TerminalBuffer t = new TerminalBuffer(4, 2);
        t.accept("abcd"); assertEquals(0, t.cursorY());
        t.accept("efghI");
        assertTrue(t.screenText().startsWith("efgh\nI\n"));
    }
    @Test void alternateScreenRestoresPrimaryScreen() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("shell\033[?1049happ\033[?1049l!");
        assertTrue(t.screenText().startsWith("shell!\n"));
    }
    @Test void ignoresOscAcrossChunksAndClampsCursor() {
        TerminalBuffer t = new TerminalBuffer(10, 3);
        t.accept("\033]0;title"); t.accept("\033\\text\033[999;999HX");
        assertEquals('X', t.cell(2, 9).character);
        assertTrue(t.screenText().startsWith("text\n"));
    }
    @Test void scrollRegionPreservesHeader() {
        TerminalBuffer t = new TerminalBuffer(10, 4);
        t.accept("header\033[2;4r\033[4;1Hbottom\r\nnext");
        assertEquals('h', t.cell(0, 0).character);
        assertEquals('b', t.cell(2, 0).character);
        assertEquals('n', t.cell(3, 0).character);
    }
}
