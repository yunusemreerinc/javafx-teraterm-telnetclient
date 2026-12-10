package org.example.terminal;

import java.util.Arrays;
import java.util.function.Consumer;

/** Stateful ANSI/VT100 screen parser, including fragmented escape sequences. */
public final class TerminalBuffer {
    public static final class Cell {
        public char character = ' ';
        public int foreground = 7, background = 0;
        public boolean bold;
    }
    private Cell[][] cells, primary;
    private final Cell[][] history;
    private final Cell emptyHistoryCell = new Cell();
    private int historyStart, historySize, scrollOffset;
    private long historyLines, selectionEpoch;
    private int columns, rows, x, y, savedX, savedY, top, bottom;
    private int foreground = 7, background = 0;
    private boolean bold, wrapPending;
    public boolean cursorVisible = true, applicationCursor;
    private int state;
    private final StringBuilder sequence = new StringBuilder();
    private Consumer<String> response = s -> {};
    public void onResponse(Consumer<String> handler) { response = handler; }
    public TerminalBuffer(int columns, int rows) { this(columns, rows, 10_000); }
    public TerminalBuffer(int columns, int rows, int scrollbackLimit) {
        if (scrollbackLimit < 0) throw new IllegalArgumentException("Scrollback limit must not be negative");
        history = new Cell[scrollbackLimit][];
        resize(columns, rows);
    }
    public int columns() { return columns; }
    public int rows() { return rows; }
    public int cursorX() { return x; }
    public int cursorY() { return y; }
    public Cell cell(int row, int column) { return cells[row][column]; }
    public int scrollbackSize() { return primary == null ? historySize : 0; }
    public int scrollOffset() { return scrollOffset; }
    public void scrollToOffset(int offset) { scrollOffset = Math.max(0, Math.min(scrollbackSize(), offset)); }
    public void scrollLines(int lines) { scrollToOffset(scrollOffset + lines); }
    public void scrollToBottom() { scrollOffset = 0; }
    public long firstRetainedLine() { return historyLines - scrollbackSize(); }
    public long lastRetainedLine() { return historyLines + rows - 1; }
    public long viewportFirstLine() { return historyLines - scrollOffset; }
    public long selectionEpoch() { return selectionEpoch; }
    private Cell[] retainedLine(long line) {
        if (line < firstRetainedLine() || line > lastRetainedLine()) throw new IndexOutOfBoundsException("Line is no longer retained");
        if (line < historyLines) return history[(historyStart + (int)(line - firstRetainedLine())) % history.length];
        return cells[(int)(line - historyLines)];
    }
    public int lineColumns(long line) { return retainedLine(line).length; }
    public Cell retainedCell(long line, int column) {
        Cell[] data = retainedLine(line);
        return column >= 0 && column < data.length ? data[column] : emptyHistoryCell;
    }
    public Cell viewportCell(int row, int column) {
        int index = historySize - scrollOffset + row;
        if (primary == null && index < historySize) {
            Cell[] line = history[(historyStart + index) % history.length];
            return column < line.length ? line[column] : emptyHistoryCell;
        }
        return cells[row - scrollOffset][column];
    }
    private void rememberLine(Cell[] line) {
        historyLines++;
        if (history.length == 0) return;
        if (historySize < history.length) history[(historyStart + historySize++) % history.length] = line;
        else { history[historyStart] = line; historyStart = (historyStart + 1) % history.length; }
        // Keep the same lines visible while new output arrives, until they expire.
        if (scrollOffset > 0) scrollOffset = Math.min(historySize, scrollOffset + 1);
    }
    private void clearScrollback() {
        selectionEpoch++;
        Arrays.fill(history, null); historyStart = historySize = scrollOffset = 0;
    }
    private Cell[] blankRow() {
        Cell[] row = new Cell[columns];
        for (int i = 0; i < columns; i++) { row[i] = new Cell(); row[i].background = background; }
        return row;
    }
    public void resize(int width, int height) {
        width = Math.max(2, width); height = Math.max(2, height);
        Cell[][] old = cells, oldPrimary = primary;
        int removed = old == null ? 0 : Math.max(0, y - height + 1);
        if (old != null && oldPrimary == null) for (int r = 0; r < removed; r++) rememberLine(old[r]);
        columns = width; rows = height;
        cells = new Cell[rows][];
        for (int r = 0; r < rows; r++) {
            cells[r] = blankRow();
            if (old != null && r + removed < old.length) System.arraycopy(old[r + removed], 0, cells[r], 0, Math.min(columns, old[r + removed].length));
        }
        if (oldPrimary != null) {
            primary = new Cell[rows][];
            for (int r = 0; r < rows; r++) { primary[r] = blankRow(); if (r < oldPrimary.length) System.arraycopy(oldPrimary[r], 0, primary[r], 0, Math.min(columns, oldPrimary[r].length)); }
        }
        top = 0; bottom = rows - 1;
        x = Math.min(x, columns - 1); y = Math.min(y - removed, rows - 1); wrapPending = false;
    }
    public void reset() {
        clearScrollback();
        historyLines = 0;
        foreground = 7; background = 0; bold = false; state = 0;
        primary = null; applicationCursor = false; cursorVisible = true;
        x = y = 0; top = 0; bottom = rows - 1; wrapPending = false;
        for (int r = 0; r < rows; r++) cells[r] = blankRow();
    }
    public void accept(String text) { for (int i = 0; i < text.length(); i++) accept(text.charAt(i)); }
    private void accept(char c) {
        if (state == 3) { if (c == 7) state = 0; else if (c == 27) state = 4; return; }
        if (state == 4) { state = c == '\\' ? 0 : 3; return; }
        if (state == 5) { state = 0; return; }
        if (state == 1) {
            state = 0;
            if (c == '[') { state = 2; sequence.setLength(0); }
            else if (c == ']' || c == 'P') state = 3;
            else if (c == '(' || c == ')') state = 5;
            else if (c == '7') { savedX = x; savedY = y; }
            else if (c == '8') { x = savedX; y = savedY; clamp(); }
            else if (c == 'D') lineFeed();
            else if (c == 'E') { x = 0; lineFeed(); }
            else if (c == 'M') { if (y == top) scrollDown(); else y = Math.max(0, y - 1); }
            else if (c == 'c') reset();
            return;
        }
        if (state == 2) {
            if (c >= '@' && c <= '~') { execute(c, sequence.toString()); state = 0; }
            else if (sequence.length() < 256) sequence.append(c); else state = 0;
            return;
        }
        if (c == 27) { state = 1; return; }
        if (c == '\r') { x = 0; wrapPending = false; return; }
        if (c == '\n' || c == 11 || c == 12) { lineFeed(); return; }
        if (c == '\b') { x = Math.max(0, x - 1); wrapPending = false; return; }
        if (c == '\t') { x = Math.min(columns - 1, (x / 8 + 1) * 8); wrapPending = false; return; }
        if (c < 32 || c == 127) return;
        if (wrapPending) { x = 0; lineFeed(); }
        Cell cell = cells[y][x]; cell.character = c; cell.foreground = foreground;
        cell.background = background; cell.bold = bold;
        if (x == columns - 1) wrapPending = true; else x++;
    }
    private void clamp() { x = Math.max(0, Math.min(columns - 1, x)); y = Math.max(0, Math.min(rows - 1, y)); wrapPending = false; }
    private void lineFeed() { wrapPending = false; if (y == bottom) scrollUp(); else y = Math.min(rows - 1, y + 1); }
    private void scrollUp() {
        if (primary == null && top == 0 && bottom == rows - 1) rememberLine(cells[0]);
        else selectionEpoch++;
        for (int r = top; r < bottom; r++) cells[r] = cells[r + 1]; cells[bottom] = blankRow();
    }
    private void scrollDown() { selectionEpoch++; for (int r = bottom; r > top; r--) cells[r] = cells[r - 1]; cells[top] = blankRow(); }
    private void erase(int row, int start, int end) { for (int c = start; c <= end; c++) { cells[row][c] = new Cell(); cells[row][c].background = background; } }
    private int value(int[] args, int index, int fallback) { return index >= args.length || args[index] == 0 ? fallback : args[index]; }
    private void execute(char command, String raw) {
        boolean privateMode = raw.startsWith("?");
        String clean = privateMode ? raw.substring(1) : raw;
        int[] args;
        try { args = Arrays.stream(clean.split(";", -1)).mapToInt(s -> s.isEmpty() ? 0 : Math.min(10000, Integer.parseInt(s))).toArray(); }
        catch (NumberFormatException e) { return; }
        int n = value(args, 0, 1);
        boolean pending = wrapPending;
        switch (command) {
            case 'A': y -= n; break;
            case 'B': y += n; break;
            case 'C': x += n; break;
            case 'D': x -= n; break;
            case 'E': y += n; x = 0; break;
            case 'F': y -= n; x = 0; break;
            case 'G': x = n - 1; break;
            case 'd': y = n - 1; break;
            case 'H': case 'f': y = n - 1; x = value(args, 1, 1) - 1; break;
            case 'J':
                selectionEpoch++;
                if (args[0] == 3) clearScrollback();
                if (args[0] == 2 || args[0] == 3) for (int r = 0; r < rows; r++) cells[r] = blankRow();
                else if (args[0] == 0) { erase(y, x, columns - 1); for (int r = y + 1; r < rows; r++) cells[r] = blankRow(); }
                else if (args[0] == 1) { for (int r = 0; r < y; r++) cells[r] = blankRow(); erase(y, 0, x); }
                break;
            case 'K': erase(y, args[0] == 0 ? x : 0, args[0] == 1 ? x : columns - 1); break;
            case 'P':
                int count = Math.min(n, columns - x);
                System.arraycopy(cells[y], x + count, cells[y], x, columns - x - count);
                erase(y, columns - count, columns - 1);
                break;
            case 'X': erase(y, x, Math.min(columns - 1, x + n - 1)); break;
            case 'm':
                for (int i = 0; i < args.length; i++) {
                    int a = args[i];
                    if (a == 0) { foreground = 7; background = 0; bold = false; }
                    else if (a == 1) bold = true;
                    else if (a == 22) bold = false;
                    else if (a >= 30 && a <= 37) foreground = a - 30;
                    else if (a >= 40 && a <= 47) background = a - 40;
                    else if (a >= 90 && a <= 97) foreground = a - 90 + 8;
                    else if (a >= 100 && a <= 107) background = a - 100 + 8;
                    else if (a == 39) foreground = 7;
                    else if (a == 49) background = 0;
                    else if ((a == 38 || a == 48) && i + 2 < args.length && args[i + 1] == 5) {
                        int color = Math.max(0, Math.min(255, args[i + 2])); if (a == 38) foreground = color; else background = color; i += 2;
                    }
                } break;
            case 's': savedX = x; savedY = y; break;
            case 'u': x = savedX; y = savedY; break;
            case 'n': if (!privateMode && args[0] == 5) response.accept("\033[0n"); else if (!privateMode && args[0] == 6) response.accept("\033[" + (y + 1) + ";" + (x + 1) + "R"); break;
            case 'c': response.accept("\033[?1;2c"); break;
            case 'r':
                int newTop = n - 1, newBottom = value(args, 1, rows) - 1;
                if (newTop >= 0 && newTop < newBottom && newBottom < rows) { top = newTop; bottom = newBottom; x = y = 0; }
                break;
            case 'S': for (int i = 0; i < Math.min(n, rows); i++) scrollUp(); break;
            case 'T': for (int i = 0; i < Math.min(n, rows); i++) scrollDown(); break;
            case 'h': case 'l':
                if (privateMode) for (int mode : args) {
                    boolean on = command == 'h';
                    if (mode == 25) cursorVisible = on;
                    else if (mode == 1) applicationCursor = on;
                    else if (mode == 1049) {
                        if (on && primary == null) { selectionEpoch++; scrollToBottom(); primary = cells; savedX = x; savedY = y; cells = new Cell[rows][]; for (int r = 0; r < rows; r++) cells[r] = blankRow(); x = y = 0; }
                        else if (!on && primary != null) { selectionEpoch++; cells = primary; primary = null; x = savedX; y = savedY; scrollToBottom(); }
                    }
                } break;
            default: break;
        }
        clamp();
        if (command == 'm' || command == 'n' || command == 'c' || command == 'K' || command == 'J') wrapPending = pending;
    }
    public String screenText() {
        StringBuilder text = new StringBuilder();
        for (Cell[] row : cells) { int end = row.length; while (end > 0 && row[end - 1].character == ' ') end--; for (int c = 0; c < end; c++) text.append(row[c].character); text.append('\n'); }
        return text.toString();
    }
    public String viewportText() {
        StringBuilder text = new StringBuilder();
        for (int r = 0; r < rows; r++) {
            int end = columns; while (end > 0 && viewportCell(r, end - 1).character == ' ') end--;
            for (int c = 0; c < end; c++) text.append(viewportCell(r, c).character);
            text.append('\n');
        }
        return text.toString();
    }
}
