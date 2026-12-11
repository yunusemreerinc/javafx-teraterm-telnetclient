package org.example.terminal;

import javafx.application.Platform;
import javafx.embed.swing.JFXPanel;
import javafx.event.Event;
import javafx.scene.Scene;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.input.*;
import javafx.stage.Stage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import javax.swing.SwingUtilities;
import java.awt.GraphicsEnvironment;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

class TerminalViewClipboardTest {
    @BeforeAll static void startJavaFx() throws Exception {
        assumeFalse(GraphicsEnvironment.isHeadless(), "Clipboard UI tests require a display");
        SwingUtilities.invokeAndWait(() -> new JFXPanel());
        onFx(() -> Platform.setImplicitExit(false));
    }

    @Test void controlVPastesClipboardTextOnceWithTerminalLineEndings() throws Exception {
        onFx(() -> {
            TerminalView terminal = new TerminalView();
            List<String> sent = new ArrayList<>(); terminal.onInput(sent::add);
            clipboardText("first\r\nsecond\nthird\rfourth");
            press(terminal, KeyCode.V, false);
            assertEquals(java.util.Collections.singletonList("first\rsecond\rthird\rfourth"), sent);
        });
    }

    @Test void controlShiftVStillPastesOnce() throws Exception {
        onFx(() -> {
            TerminalView terminal = new TerminalView();
            List<String> sent = new ArrayList<>(); terminal.onInput(sent::add);
            clipboardText("paste with shift");
            press(terminal, KeyCode.V, true);
            assertEquals(java.util.Collections.singletonList("paste with shift"), sent);
        });
    }

    @Test void emptyClipboardDoesNotSendControlV() throws Exception {
        onFx(() -> {
            TerminalView terminal = new TerminalView();
            List<String> sent = new ArrayList<>(); terminal.onInput(sent::add);
            Clipboard.getSystemClipboard().clear();
            press(terminal, KeyCode.V, false);
            assertTrue(sent.isEmpty(), "An empty paste must not send the Ctrl+V control character");
        });
    }

    @Test void rightClickOffersPasteAndSendsClipboardText() throws Exception {
        onFx(() -> {
            TerminalView terminal = new TerminalView();
            List<String> sent = new ArrayList<>(); terminal.onInput(sent::add);
            Stage stage = new Stage(); stage.setScene(new Scene(terminal, 640, 400)); stage.show();
            ContextMenu menu = menu(terminal);
            try {
                clipboardText("menu paste\n");
                openMenu(terminal);
                assertTrue(menu.isShowing());
                MenuItem paste = pasteItem(menu);
                assertFalse(paste.isDisable()); paste.fire();
                assertEquals(java.util.Collections.singletonList("menu paste\r"), sent);
            } finally { menu.hide(); stage.close(); }
        });
    }

    @Test void rightClickRefreshesPasteAvailabilityWhenClipboardChanges() throws Exception {
        onFx(() -> {
            TerminalView terminal = new TerminalView();
            Stage stage = new Stage(); stage.setScene(new Scene(terminal, 640, 400)); stage.show();
            ContextMenu menu = menu(terminal);
            try {
                ClipboardContent content = new ClipboardContent(); content.putHtml("<b>no plain text</b>");
                Clipboard.getSystemClipboard().setContent(content);
                openMenu(terminal); assertTrue(pasteItem(menu).isDisable()); menu.hide();
                clipboardText("plain text");
                openMenu(terminal); assertFalse(pasteItem(menu).isDisable());
            } finally { menu.hide(); stage.close(); }
        });
    }

    @Test void controlCStillInterruptsAndControlShiftCStillCopies() throws Exception {
        onFx(() -> {
            TerminalView terminal = new TerminalView();
            List<String> sent = new ArrayList<>(); terminal.onInput(sent::add);
            terminal.append("selected output"); terminal.selectAll();
            press(terminal, KeyCode.C, false);
            press(terminal, KeyCode.C, true);
            assertEquals(java.util.Collections.singletonList("\003"), sent);
            assertTrue(Clipboard.getSystemClipboard().getString().startsWith("selected output"));
        });
    }

    private static void press(TerminalView terminal, KeyCode code, boolean shift) {
        Event.fireEvent(terminal, new KeyEvent(KeyEvent.KEY_PRESSED, "", "", code, shift, true, false, false));
    }
    private static void clipboardText(String text) {
        ClipboardContent content = new ClipboardContent(); content.putString(text);
        Clipboard.getSystemClipboard().setContent(content);
    }
    private static void openMenu(TerminalView terminal) {
        Event.fireEvent(terminal.lookup("#terminalCanvas"), new ContextMenuEvent(
                ContextMenuEvent.CONTEXT_MENU_REQUESTED, 20, 20, 100, 100, false, null));
    }
    private static MenuItem pasteItem(ContextMenu menu) {
        return menu.getItems().stream().filter(item -> "Paste".equals(item.getText())).findFirst()
                .orElseThrow(() -> new AssertionError("Right-click menu has no Paste item"));
    }
    private static ContextMenu menu(TerminalView terminal) {
        try {
            Field field = TerminalView.class.getDeclaredField("selectionMenu"); field.setAccessible(true);
            return (ContextMenu) field.get(terminal);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
    private static void onFx(Runnable action) throws Exception {
        FutureTask<Void> task = new FutureTask<>(action, null);
        Platform.runLater(task);
        try { task.get(10, TimeUnit.SECONDS); }
        catch (ExecutionException e) {
            if (e.getCause() instanceof Error) throw (Error) e.getCause();
            throw (Exception) e.getCause();
        }
    }
}
