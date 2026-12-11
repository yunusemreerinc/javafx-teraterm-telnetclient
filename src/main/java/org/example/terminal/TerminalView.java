package org.example.terminal;

import javafx.scene.canvas.*;
import javafx.animation.AnimationTimer;
import javafx.geometry.Orientation;
import javafx.scene.control.*;
import javafx.scene.Cursor;
import javafx.scene.input.*;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.*;
import java.util.function.*;

public final class TerminalView extends Region {
    private final Canvas canvas = new Canvas();
    private final ScrollBar scrollBar = new ScrollBar();
    private final TerminalBuffer screen = new TerminalBuffer(80, 24);
    private final TerminalSelection selection = new TerminalSelection(screen);
    private final ContextMenu selectionMenu = new ContextMenu();
    private boolean draggingSelection;
    private double dragX, dragY;
    private TerminalSelection.Mode selectionMode = TerminalSelection.Mode.CHARACTER;
    private final AnimationTimer selectionScroll = new AnimationTimer() {
        private long lastScroll;
        @Override public void handle(long now) {
            if (!draggingSelection || now - lastScroll < 50_000_000L) return;
            double edge = dragY < PADDING ? dragY - PADDING : dragY > canvas.getHeight() - PADDING ? dragY - canvas.getHeight() + PADDING : 0;
            if (edge == 0) return;
            lastScroll = now;
            int before = screen.scrollOffset();
            screen.scrollLines((edge < 0 ? 1 : -1) * Math.min(10, 1 + (int)(Math.abs(edge) / CELL_HEIGHT)));
            if (screen.scrollOffset() != before) { extendSelection(); updateScrollBar(); render(); }
        }
    };
    private Consumer<String> input = s -> {};
    private boolean backspaceSendsDelete;
    private boolean updatingScrollBar;
    private BiConsumer<Integer, Integer> resize = (c, r) -> {};
    private static final double CELL_WIDTH = 9.7, CELL_HEIGHT = 20, PADDING = 10, SCROLLBAR_WIDTH = 16;
    private static final Color SELECTION_BACKGROUND = Color.web("#365c80");
    private final Font normal = Font.font("Monospaced", 16), bold = Font.font("Monospaced", FontWeight.BOLD, 16);
    private static final String[] PALETTE = {"#101820", "#e06c75", "#98c379", "#e5c07b", "#61afef", "#c678dd", "#56b6c2", "#d6deeb", "#667788", "#ff8791", "#b7ed96", "#ffdf9b", "#8acaff", "#e6a5ff", "#89dfeb", "#ffffff"};
    public TerminalView() {
        getChildren().addAll(canvas, scrollBar); setFocusTraversable(true);
        canvas.setId("terminalCanvas");
        canvas.setCursor(Cursor.TEXT);
        MenuItem copyItem = new MenuItem("Copy"), pasteItem = new MenuItem("Paste"), selectAllItem = new MenuItem("Select All");
        copyItem.setOnAction(e -> copy()); pasteItem.setOnAction(e -> paste()); selectAllItem.setOnAction(e -> selectAll());
        selectionMenu.getItems().addAll(copyItem, pasteItem, selectAllItem);
        canvas.setOnContextMenuRequested(e -> {
            stopSelectionDrag(); requestFocus();
            pasteItem.setDisable(!Clipboard.getSystemClipboard().hasString());
            selectionMenu.show(canvas, e.getScreenX(), e.getScreenY());
            e.consume();
        });
        canvas.setOnMousePressed(e -> {
            if (e.getButton() != MouseButton.PRIMARY) return;
            requestFocus(); selectionMenu.hide();
            selectionMode = e.isAltDown() ? TerminalSelection.Mode.RECTANGULAR : e.getClickCount() >= 3 ? TerminalSelection.Mode.LINE : e.getClickCount() == 2 ? TerminalSelection.Mode.WORD : TerminalSelection.Mode.CHARACTER;
            dragX = e.getX(); dragY = e.getY();
            selection.begin(mouseLine(), mouseColumn(), selectionMode);
            draggingSelection = true; selectionScroll.start(); render(); e.consume();
        });
        canvas.setOnMouseDragged(e -> {
            if (!draggingSelection || !e.isPrimaryButtonDown()) return;
            dragX = e.getX(); dragY = e.getY(); extendSelection(); render(); e.consume();
        });
        canvas.setOnMouseReleased(e -> {
            if (e.getButton() == MouseButton.PRIMARY && draggingSelection) {
                dragX = e.getX(); dragY = e.getY(); extendSelection(); stopSelectionDrag(); render(); e.consume();
            }
        });
        scrollBar.setId("terminalScrollBar");
        scrollBar.setOrientation(Orientation.VERTICAL);
        scrollBar.setFocusTraversable(false);
        scrollBar.setUnitIncrement(1);
        scrollBar.valueProperty().addListener((o, old, value) -> {
            if (!updatingScrollBar) {
                screen.scrollToOffset((int)Math.round(scrollBar.getMax() - value.doubleValue()));
                if (draggingSelection) extendSelection();
                render();
            }
        });
        setOnScroll(e -> {
            if (e.getDeltaY() != 0) {
                int lines = Math.max(1, (int)Math.ceil(Math.abs(e.getDeltaY()) / 40)) * 3;
                scrollHistory(e.getDeltaY() > 0 ? lines : -lines);
                e.consume();
            }
        });
        screen.onResponse(data -> input.accept(data));
        setStyle("-fx-background-color: #101820;");
        setOnMousePressed(e -> requestFocus());
        focusedProperty().addListener((o, a, b) -> render());
        setOnKeyPressed(e -> {
            if (e.isShiftDown() && !e.isControlDown() && !e.isAltDown() && (e.getCode() == KeyCode.PAGE_UP || e.getCode() == KeyCode.PAGE_DOWN)) {
                scrollHistory((e.getCode() == KeyCode.PAGE_UP ? 1 : -1) * Math.max(1, screen.rows() - 1));
                e.consume(); return;
            }
            if (e.isControlDown() && !e.isShiftDown() && !e.isAltDown() && (e.getCode() == KeyCode.HOME || e.getCode() == KeyCode.END)) {
                screen.scrollToOffset(e.getCode() == KeyCode.HOME ? screen.scrollbackSize() : 0);
                updateScrollBar(); render(); e.consume(); return;
            }
            if (e.isControlDown() && !e.isAltDown() && e.getCode() == KeyCode.V) {
                paste(); e.consume(); return;
            }
            String data = null;
            if (e.isControlDown() && e.isShiftDown()) {
                if (e.getCode() == KeyCode.C) copy();
                if (e.getCode() == KeyCode.A) selectAll();
                e.consume(); return;
            }
            if (e.isControlDown() && !e.isAltDown()) {
                String name = e.getCode().getName();
                if (name.length() == 1) { char c = Character.toUpperCase(name.charAt(0)); if (c >= '@' && c <= '_') data = String.valueOf((char)(c - '@')); }
                if (e.getCode() == KeyCode.SPACE) data = "\0";
            }
            String arrow = screen.applicationCursor ? "\033O" : "\033[";
            if (data == null) switch (e.getCode()) {
                case ENTER: data = "\r"; break;
                case BACK_SPACE: data = backspaceSendsDelete ? "\177" : "\b"; break;
                case TAB: data = e.isShiftDown() ? "\033[Z" : "\t"; break;
                case ESCAPE: data = "\033"; break;
                case UP: data = arrow + "A"; break;
                case DOWN: data = arrow + "B"; break;
                case RIGHT: data = arrow + "C"; break;
                case LEFT: data = arrow + "D"; break;
                case HOME: data = "\033[H"; break;
                case END: data = "\033[F"; break;
                case DELETE: data = "\033[3~"; break;
                case INSERT: data = "\033[2~"; break;
                case PAGE_UP: data = "\033[5~"; break;
                case PAGE_DOWN: data = "\033[6~"; break;
                case F1: data = "\033OP"; break;
                case F2: data = "\033OQ"; break;
                case F3: data = "\033OR"; break;
                case F4: data = "\033OS"; break;
                case F5: data = "\033[15~"; break;
                case F6: data = "\033[17~"; break;
                case F7: data = "\033[18~"; break;
                case F8: data = "\033[19~"; break;
                case F9: data = "\033[20~"; break;
                case F10: data = "\033[21~"; break;
                case F11: data = "\033[23~"; break;
                case F12: data = "\033[24~"; break;
                default: break;
            }
            if (data != null) { sendInput(data); e.consume(); }
        });
        setOnKeyTyped(e -> {
            String text = e.getCharacter();
            if (!e.isControlDown() && !e.isMetaDown() && !text.isEmpty() && text.charAt(0) >= 32 && text.charAt(0) != 127) {
                sendInput((e.isAltDown() ? "\033" : "") + text); e.consume();
            }
        });
    }
    public void onInput(Consumer<String> handler) { input = handler; }
    public void setBackspaceSendsDelete(boolean enabled) { backspaceSendsDelete = enabled; }
    public void onResize(BiConsumer<Integer, Integer> handler) { resize = handler; }
    public int columns() { return screen.columns(); }
    public int rows() { return screen.rows(); }
    public void append(String text) { screen.accept(text); updateScrollBar(); render(); }
    public void clear() { clearSelection(); screen.reset(); updateScrollBar(); render(); }
    public boolean hasSelection() { return selection.hasSelection(); }
    public String getSelectedText() { return selection.text(); }
    public void selectAll() { stopSelectionDrag(); selection.selectAll(); render(); }
    public void clearSelection() { stopSelectionDrag(); selection.clear(); render(); }
    public void copy() {
        ClipboardContent content = new ClipboardContent();
        content.putString(selection.hasSelection() ? selection.text() : screen.viewportText());
        Clipboard.getSystemClipboard().setContent(content);
    }
    private long mouseLine() {
        int row = Math.max(0, Math.min(screen.rows() - 1, (int)Math.floor((dragY - PADDING) / CELL_HEIGHT)));
        return screen.viewportFirstLine() + row;
    }
    private int mouseColumn() {
        double rounding = selectionMode == TerminalSelection.Mode.WORD || selectionMode == TerminalSelection.Mode.LINE ? 0 : 0.5;
        return Math.max(0, Math.min(screen.columns(), (int)Math.floor((dragX - PADDING) / CELL_WIDTH + rounding)));
    }
    private void extendSelection() { selection.extend(mouseLine(), mouseColumn()); }
    private void stopSelectionDrag() { draggingSelection = false; selectionScroll.stop(); }
    private void scrollHistory(int lines) { screen.scrollLines(lines); if (draggingSelection) extendSelection(); updateScrollBar(); render(); }
    private void sendInput(String text) {
        if (screen.scrollOffset() != 0) { screen.scrollToBottom(); updateScrollBar(); render(); }
        input.accept(text);
    }
    private void updateScrollBar() {
        updatingScrollBar = true;
        try {
            scrollBar.setMax(screen.scrollbackSize());
            scrollBar.setVisibleAmount(screen.rows());
            scrollBar.setBlockIncrement(Math.max(1, screen.rows() - 1));
            scrollBar.setValue(screen.scrollbackSize() - screen.scrollOffset());
            scrollBar.setDisable(screen.scrollbackSize() == 0);
        } finally { updatingScrollBar = false; }
    }
    public void paste() {
        String text = Clipboard.getSystemClipboard().getString();
        if (text != null) sendInput(text.replace("\r\n", "\n").replace('\n', '\r'));
        requestFocus();
    }
    @Override protected void layoutChildren() {
        double terminalWidth = Math.max(0, getWidth() - SCROLLBAR_WIDTH);
        canvas.setWidth(terminalWidth); canvas.setHeight(getHeight());
        scrollBar.resizeRelocate(terminalWidth, 0, SCROLLBAR_WIDTH, getHeight());
        int columns = Math.max(2, (int)((terminalWidth - 2 * PADDING) / CELL_WIDTH));
        int rows = Math.max(2, (int)((getHeight() - 2 * PADDING) / CELL_HEIGHT));
        if (columns != screen.columns() || rows != screen.rows()) { screen.resize(columns, rows); resize.accept(columns, rows); }
        updateScrollBar();
        render();
    }
    private Color color(int index) {
        if (index < 16) return Color.web(PALETTE[index]);
        if (index >= 232) { int value = 8 + (index - 232) * 10; return Color.rgb(value, value, value); }
        int n = index - 16; int[] levels = {0, 95, 135, 175, 215, 255};
        return Color.rgb(levels[n / 36], levels[(n / 6) % 6], levels[n % 6]);
    }
    private void render() {
        if (!selection.isActive() && draggingSelection) stopSelectionDrag();
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(color(0)); g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        for (int r = 0; r < screen.rows(); r++) {
            long line = screen.viewportFirstLine() + r;
            int start = 0, background = 0;
            // Fill continuous spans before text: fractional cell edges otherwise leave seams.
            for (int c = 0; c <= screen.columns(); c++) {
                int next = c == screen.columns() ? 0 : selection.contains(line, c) ? -1 : screen.viewportCell(r, c).background;
                if (next != background || c == screen.columns()) {
                    if (background != 0) {
                        double left = Math.round(PADDING + start * CELL_WIDTH), right = Math.round(PADDING + c * CELL_WIDTH);
                        g.setFill(background == -1 ? SELECTION_BACKGROUND : color(background));
                        g.fillRect(left, PADDING + r * CELL_HEIGHT, right - left, CELL_HEIGHT);
                    }
                    start = c; background = next;
                }
            }
            for (int c = 0; c < screen.columns(); c++) {
                TerminalBuffer.Cell cell = screen.viewportCell(r, c);
                boolean selected = selection.contains(line, c);
                g.setFont(cell.bold ? bold : normal); g.setFill(selected ? Color.WHITE : color(cell.foreground));
                if (cell.character != ' ') g.fillText(String.valueOf(cell.character), PADDING + c * CELL_WIDTH, PADDING + r * CELL_HEIGHT + 16);
            }
        }
        if (screen.cursorVisible && isFocused() && screen.scrollOffset() == 0) { g.setStroke(color(7)); g.strokeRect(PADDING + screen.cursorX() * CELL_WIDTH, PADDING + screen.cursorY() * CELL_HEIGHT, CELL_WIDTH, CELL_HEIGHT); }
    }
}
