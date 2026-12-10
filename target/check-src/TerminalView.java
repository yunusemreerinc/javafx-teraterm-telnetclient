package org.example.terminal;

import javafx.scene.canvas.*;
import javafx.scene.input.*;
import javafx.scene.layout.Region;
import javafx.scene.paint.Color;
import javafx.scene.text.*;
import java.util.function.*;

public final class TerminalView extends Region {
    private final Canvas canvas = new Canvas();
    private final TerminalBuffer screen = new TerminalBuffer(80, 24);
    private Consumer<String> input = s -> {};
    private BiConsumer<Integer, Integer> resize = (c, r) -> {};
    private static final double CELL_WIDTH = 9.7, CELL_HEIGHT = 20, PADDING = 10;
    private final Font normal = Font.font("Monospaced", 16), bold = Font.font("Monospaced", FontWeight.BOLD, 16);
    private static final String[] PALETTE = {"#101820", "#e06c75", "#98c379", "#e5c07b", "#61afef", "#c678dd", "#56b6c2", "#d6deeb", "#667788", "#ff8791", "#b7ed96", "#ffdf9b", "#8acaff", "#e6a5ff", "#89dfeb", "#ffffff"};
    public TerminalView() {
        getChildren().add(canvas); setFocusTraversable(true);
        screen.onResponse(data -> input.accept(data));
        setStyle("-fx-background-color: #101820;");
        setOnMousePressed(e -> requestFocus());
        focusedProperty().addListener((o, a, b) -> render());
        setOnKeyPressed(e -> {
            String data = null;
            if (e.isControlDown() && e.isShiftDown()) {
                if (e.getCode() == KeyCode.C) copy();
                if (e.getCode() == KeyCode.V) paste();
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
                case BACK_SPACE: data = "\177"; break;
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
            if (data != null) { input.accept(data); e.consume(); }
        });
        setOnKeyTyped(e -> {
            String text = e.getCharacter();
            if (!e.isControlDown() && !e.isMetaDown() && !text.isEmpty() && text.charAt(0) >= 32 && text.charAt(0) != 127) {
                input.accept((e.isAltDown() ? "\033" : "") + text); e.consume();
            }
        });
    }
    public void onInput(Consumer<String> handler) { input = handler; }
    public void onResize(BiConsumer<Integer, Integer> handler) { resize = handler; }
    public int columns() { return screen.columns(); }
    public int rows() { return screen.rows(); }
    public void append(String text) { screen.accept(text); render(); }
    public void clear() { screen.reset(); render(); }
    public void copy() { ClipboardContent content = new ClipboardContent(); content.putString(screen.screenText()); Clipboard.getSystemClipboard().setContent(content); }
    public void paste() {
        String text = Clipboard.getSystemClipboard().getString();
        if (text != null) input.accept(text.replace("\r\n", "\n").replace('\n', '\r'));
        requestFocus();
    }
    @Override protected void layoutChildren() {
        canvas.setWidth(getWidth()); canvas.setHeight(getHeight());
        int columns = Math.max(2, (int)((getWidth() - 2 * PADDING) / CELL_WIDTH));
        int rows = Math.max(2, (int)((getHeight() - 2 * PADDING) / CELL_HEIGHT));
        if (columns != screen.columns() || rows != screen.rows()) { screen.resize(columns, rows); resize.accept(columns, rows); }
        render();
    }
    private Color color(int index) {
        if (index < 16) return Color.web(PALETTE[index]);
        if (index >= 232) { int value = 8 + (index - 232) * 10; return Color.rgb(value, value, value); }
        int n = index - 16; int[] levels = {0, 95, 135, 175, 215, 255};
        return Color.rgb(levels[n / 36], levels[(n / 6) % 6], levels[n % 6]);
    }
    private void render() {
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.setFill(color(0)); g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        for (int r = 0; r < screen.rows(); r++) for (int c = 0; c < screen.columns(); c++) {
            TerminalBuffer.Cell cell = screen.cell(r, c);
            double left = PADDING + c * CELL_WIDTH, top = PADDING + r * CELL_HEIGHT;
            if (cell.background != 0) { g.setFill(color(cell.background)); g.fillRect(left, top, CELL_WIDTH, CELL_HEIGHT); }
            g.setFont(cell.bold ? bold : normal); g.setFill(color(cell.foreground));
            if (cell.character != ' ') g.fillText(String.valueOf(cell.character), left, top + 16);
        }
        if (screen.cursorVisible && isFocused()) { g.setStroke(color(7)); g.strokeRect(PADDING + screen.cursorX() * CELL_WIDTH, PADDING + screen.cursorY() * CELL_HEIGHT, CELL_WIDTH, CELL_HEIGHT); }
    }
}
