import com.sun.javafx.stage.StageHelper;
import javafx.animation.AnimationTimer;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.control.*;
import javafx.stage.Stage;
import org.example.terminal.TerminalApp;
import org.example.terminal.TerminalConnection;
import java.io.*;
import java.lang.reflect.Field;
import java.net.*;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

public final class AytUiCheck extends Application {
    private static volatile Throwable failure;
    private TerminalApp app;
    private Stage stage;
    private ServerSocket server;
    private volatile Socket peer;
    private final AtomicInteger probes = new AtomicInteger();
    private final CountDownLatch eof = new CountDownLatch(1);
    private AnimationTimer timer;
    private Button connect, disconnect;
    private CheckBox heartbeat;
    private Label status;
    private TextArea heartbeatText, receivedText;
    private TerminalConnection connection;
    private long started, dialogClosed;
    private boolean connected, sawDialog, firstMissChecked;

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
    @Override public void start(Stage window) {
        try {
            stage = window;
            Platform.setImplicitExit(false);
            server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            Thread worker = new Thread(() -> {
                try (Socket socket = server.accept()) {
                    peer = socket;
                    socket.setSoTimeout(50000);
                    InputStream input = socket.getInputStream();
                    int value;
                    while ((value = input.read()) != -1) {
                        if (value != 255) continue;
                        int command = input.read();
                        if (command == 246) {
                            if (probes.incrementAndGet() == 1) {
                                socket.getOutputStream().write(new byte[] {'o', 'k', '\n'});
                                socket.getOutputStream().flush();
                            }
                        }
                        else if (command >= 251 && command <= 254) input.read();
                        else if (command == 250) {
                            int previous = 0, next;
                            while ((next = input.read()) != -1) {
                                if (previous == 255 && next == 240) break;
                                previous = next;
                            }
                        }
                    }
                    eof.countDown();
                } catch (IOException ex) {
                    if (server != null && !server.isClosed()) failure = ex;
                }
            }, "silent-ayt-ui-peer");
            worker.setDaemon(true);
            worker.start();
            app = new TerminalApp();
            stage.setOpacity(0);
            app.start(stage);
            heartbeat = (CheckBox) field(app, "aytHeartbeat");
            connect = (Button) field(app, "connect");
            disconnect = (Button) field(app, "disconnect");
            status = (Label) field(app, "status");
            heartbeatText = (TextArea) field(app, "heartbeatOutput");
            receivedText = (TextArea) field(app, "receivedOutput");
            check(!heartbeatText.isEditable() && heartbeatText.getText().isEmpty(), "Heartbeat text must start empty and read-only");
            check(heartbeat.isSelected() && heartbeat.isDisabled(), "Default SSH must disable Telnet heartbeat");
            ((ComboBox<String>) field(app, "protocol")).setValue("Telnet");
            check(heartbeat.isSelected() && !heartbeat.isDisabled(), "Telnet must enable heartbeat by default");
            ((TextField) field(app, "host")).setText("127.0.0.1");
            ((TextField) field(app, "port")).setText(Integer.toString(server.getLocalPort()));
            connect.fire();
            check(heartbeat.isDisabled(), "Heartbeat option must be locked for the current connection");
            connection = (TerminalConnection) field(field(app, "active"), "connection");
            started = System.nanoTime();
            timer = new AnimationTimer() {
                @Override public void handle(long now) {
                    try {
                        if (failure != null) throw new AssertionError("Peer failed", failure);
                        check(now - started < 62_000_000_000L, "UI heartbeat check timed out");
                        if (status.getText().startsWith("Connected")) connected = true;
                        if (!firstMissChecked && heartbeatText.getText().equals("heartbeat successful\nheartbeat failed\n")) {
                            check(connection.isConnected(), "First missed probe disconnected the connection");
                            check(status.getText().startsWith("Connected"), "First missed probe changed the connected status");
                            firstMissChecked = true;
                        }
                        for (Stage candidate : new ArrayList<>(StageHelper.getStages())) {
                            if (candidate == stage || !candidate.isShowing()) continue;
                            candidate.setOpacity(0);
                            DialogPane pane = (DialogPane) candidate.getScene().lookup(".dialog-pane");
                            if (pane == null) continue;
                            check(!sawDialog, "Heartbeat failure reported more than once");
                            check(connected, "App never reported Connected");
                            check(pane.getContentText().contains("2 consecutive unanswered AYT requests (3000 ms per request)"), "Wrong error: " + pane.getContentText());
                            check(probes.get() == 3, "Expected three production AYT requests");
                            check(firstMissChecked, "First missed probe was not displayed while connected");
                            check(heartbeatText.getText().equals("heartbeat successful\nheartbeat failed\nheartbeat failed\n"), "Wrong heartbeat transcript: " + heartbeatText.getText());
                            check(receivedText.getText().contains("ok") && !receivedText.getText().contains("heartbeat"), "Heartbeat results must use their own area");
                            check("Connection failed".equals(status.getText()), "Wrong failure status");
                            sawDialog = true;
                            dialogClosed = now;
                            ((Button) pane.lookupButton(ButtonType.OK)).fire();
                        }
                        if (sawDialog && now - dialogClosed > 500_000_000L) {
                            check("Connection failed".equals(status.getText()), "EOF overwrote heartbeat failure");
                            check(!connection.isConnected(), "Timed-out connection still reports connected");
                            check(!connect.isDisabled() && disconnect.isDisabled(), "Connection buttons not reset");
                            check(!heartbeat.isDisabled(), "Heartbeat setting not restored");
                            check(eof.getCount() == 0, "Timed-out socket was not closed");
                            heartbeat.setSelected(false);
                            connect.fire();
                            check(heartbeatText.getText().isEmpty(), "New connection did not clear heartbeat results");
                            disconnect.fire();
                            System.out.println("PASS JavaFX heartbeat success, first miss while connected, second miss and timeout, separate read-only output, reconnect clearing and socket cleanup");
                            finish(null);
                        }
                    } catch (Throwable ex) { finish(ex); }
                }
            };
            timer.start();
        } catch (Throwable ex) { finish(ex); }
    }
    private void finish(Throwable ex) {
        if (ex != null) failure = ex;
        if (timer != null) timer.stop();
        if (app != null) app.stop();
        if (stage != null) stage.hide();
        try { if (server != null) server.close(); if (peer != null) peer.close(); } catch (IOException ignored) { }
        Platform.exit();
    }
    public static void main(String[] args) {
        launch(args);
        if (failure != null) throw new AssertionError("AYT UI check failed", failure);
    }
}
