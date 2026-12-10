package org.example.terminal;

/** Selection uses stable line numbers so normal output cannot move its anchors. */
final class TerminalSelection {
    enum Mode { CHARACTER, WORD, LINE, RECTANGULAR }
    private static final class Position implements Comparable<Position> {
        final long line;
        final int column;
        Position(long line, int column) { this.line = line; this.column = column; }
        public int compareTo(Position other) {
            int rowOrder = Long.compare(line, other.line);
            return rowOrder != 0 ? rowOrder : Integer.compare(column, other.column);
        }
    }
    private final TerminalBuffer screen;
    private Position anchor, anchorEnd, start, end;
    private Mode mode;
    private long epoch;

    TerminalSelection(TerminalBuffer screen) { this.screen = screen; }

    void clear() { anchor = anchorEnd = start = end = null; }
    boolean isActive() {
        if (start != null && (epoch != screen.selectionEpoch() || start.line < screen.firstRetainedLine() || end.line > screen.lastRetainedLine())) clear();
        return start != null;
    }
    boolean hasSelection() {
        return isActive() && (mode == Mode.RECTANGULAR ? start.column != end.column : start.compareTo(end) != 0);
    }
    void begin(long line, int column, Mode mode) {
        this.mode = mode; epoch = screen.selectionEpoch();
        line = Math.max(screen.firstRetainedLine(), Math.min(screen.lastRetainedLine(), line));
        column = Math.max(0, column);
        anchor = new Position(line, mode == Mode.LINE ? 0 : mode == Mode.WORD ? wordStart(line, column) : column);
        anchorEnd = new Position(line, mode == Mode.LINE ? screen.lineColumns(line) : mode == Mode.WORD ? wordEnd(line, column) : column);
        start = anchor; end = anchorEnd;
    }
    void extend(long line, int column) {
        if (!isActive()) return;
        line = Math.max(screen.firstRetainedLine(), Math.min(screen.lastRetainedLine(), line)); column = Math.max(0, column);
        Position point = new Position(line, column);
        if (mode == Mode.RECTANGULAR) {
            start = new Position(Math.min(anchor.line, line), Math.min(anchor.column, column));
            end = new Position(Math.max(anchor.line, line), Math.max(anchor.column, column));
        } else if (mode == Mode.LINE) {
            long first = Math.min(anchor.line, line), last = Math.max(anchor.line, line);
            start = new Position(first, 0); end = new Position(last, screen.lineColumns(last));
        } else if (mode == Mode.WORD) {
            Position first = new Position(line, wordStart(line, column)), last = new Position(line, wordEnd(line, column));
            start = first.compareTo(anchor) < 0 ? first : anchor;
            end = last.compareTo(anchorEnd) > 0 ? last : anchorEnd;
        } else {
            start = anchor.compareTo(point) <= 0 ? anchor : point;
            end = anchor.compareTo(point) <= 0 ? point : anchor;
        }
    }
    void selectAll() {
        mode = Mode.LINE; epoch = screen.selectionEpoch();
        anchor = start = new Position(screen.firstRetainedLine(), 0);
        anchorEnd = end = new Position(screen.lastRetainedLine(), screen.lineColumns(screen.lastRetainedLine()));
    }
    boolean contains(long line, int column) {
        if (!hasSelection() || line < start.line || line > end.line) return false;
        if (mode == Mode.RECTANGULAR) return column >= start.column && column < end.column;
        return (line > start.line || column >= start.column) && (line < end.line || column < end.column);
    }
    String text() {
        if (!hasSelection()) return "";
        StringBuilder result = new StringBuilder();
        for (long line = start.line; line <= end.line; line++) {
            int from = mode == Mode.RECTANGULAR || line == start.line ? start.column : 0;
            int to = mode == Mode.RECTANGULAR || line == end.line ? end.column : screen.lineColumns(line);
            if (mode != Mode.RECTANGULAR) {
                to = Math.min(to, screen.lineColumns(line));
                if (mode == Mode.LINE || line < end.line) while (to > from && screen.retainedCell(line, to - 1).character == ' ') to--;
            }
            for (int c = from; c < to; c++) result.append(screen.retainedCell(line, c).character);
            if (line < end.line || mode == Mode.LINE) result.append('\n');
        }
        return result.toString();
    }
    private int kind(char c) { return Character.isWhitespace(c) ? 0 : Character.isLetterOrDigit(c) || c == '_' ? 1 : 2; }
    private int wordStart(long line, int column) {
        int c = Math.min(column, screen.lineColumns(line) - 1), kind = kind(screen.retainedCell(line, c).character);
        while (c > 0 && kind(screen.retainedCell(line, c - 1).character) == kind) c--;
        return c;
    }
    private int wordEnd(long line, int column) {
        int c = Math.min(column, screen.lineColumns(line) - 1), kind = kind(screen.retainedCell(line, c).character);
        while (c < screen.lineColumns(line) && kind(screen.retainedCell(line, c).character) == kind) c++;
        return c;
    }
}
