import com.sun.javafx.stage.StageHelper;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;
import com.sun.jna.win32.StdCallLibrary;
import javafx.animation.AnimationTimer;
import javafx.application.*;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.control.*;
import javafx.stage.Stage;
import org.apache.commons.net.telnet.TelnetClient;
import org.apache.commons.net.SocketClient;
import org.example.terminal.TerminalApp;
import java.io.*;
import java.lang.reflect.*;
import java.net.*;
import java.util.ArrayList;
import java.util.concurrent.*;
import javax.imageio.ImageIO;

public final class TcpKeepAliveUiCheck extends Application {
    private static volatile Throwable failure;
    private TerminalApp app;
    private Stage stage;
    private ServerSocket server;
    private volatile Socket peer;
    private final CountDownLatch reset = new CountDownLatch(1);
    private final CountDownLatch secondClosed = new CountDownLatch(1);
    private Button connect, disconnect;
    private CheckBox tcp, ayt;
    private TextField idle, retry, probes;
    private TextArea tcpText, aytText, received;
    private Label status;
    private AnimationTimer timer;
    private int phase;
    private long started, failedAt;
    private Object oldAttempt;

    private static Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
    }
    private static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    private boolean socketKeepalive() throws Exception {
        Object connection = field(field(app, "active"), "connection");
        return ((TelnetClient) field(connection, "telnet")).getKeepAlive();
    }
    interface NativeOptions extends StdCallLibrary {
        int getsockopt(Pointer socket, int level, int option, IntByReference value, IntByReference length);
    }
    private void checkNativeTimings(int expectedIdle, int expectedRetry, int expectedCount) throws Exception {
        Object connection = field(field(app, "active"), "connection");
        TelnetClient client = (TelnetClient) field(connection, "telnet");
        Field transport = SocketClient.class.getDeclaredField("_socket_"); transport.setAccessible(true);
        Socket socket = (Socket) transport.get(client);
        Method accessor = Class.forName("org.example.terminal.TcpKeepAlive").getDeclaredMethod("socketHandle", Socket.class);
        accessor.setAccessible(true);
        Pointer handle = (Pointer) accessor.invoke(null, socket);
        NativeOptions api = Native.load("Ws2_32", NativeOptions.class);
        for (int[] expectation : new int[][]{{3, expectedIdle}, {17, expectedRetry}, {16, expectedCount}}) {
            IntByReference value = new IntByReference(), length = new IntByReference(4);
            check(api.getsockopt(handle, 6, expectation[0], value, length) == 0, "Native option read failed");
            check(value.getValue() == expectation[1], "Wrong native timing: " + value.getValue());
        }
    }
    @Override public void start(Stage window) {
        try {
            stage = window; stage.setOpacity(0); Platform.setImplicitExit(false);
            server = new ServerSocket(0, 3, InetAddress.getLoopbackAddress());
            Thread worker = new Thread(() -> {
                try {
                    for (int i = 1; i <= 3; i++) {
                        try (Socket socket = server.accept()) {
                            peer = socket; socket.setSoTimeout(10000);
                            socket.getOutputStream().write(("device " + i + "\n").getBytes("UTF-8")); socket.getOutputStream().flush();
                            if (i == 1) {
                                if (!reset.await(8, TimeUnit.SECONDS)) throw new AssertionError("UI never requested reset");
                                socket.setSoLinger(true, 0);
                            } else {
                                while (socket.getInputStream().read() != -1) { }
                                if (i == 2) secondClosed.countDown();
                            }
                        }
                    }
                } catch (Throwable ex) { if (!server.isClosed()) failure = ex; }
            }, "tcp-ui-loopback-peer");
            worker.setDaemon(true); worker.start();
            app = new TerminalApp(); app.start(stage);
            tcp = (CheckBox) field(app, "tcpKeepAlive"); ayt = (CheckBox) field(app, "aytHeartbeat");
            idle = (TextField) field(app, "tcpIdleSeconds"); retry = (TextField) field(app, "tcpRetrySeconds");
            probes = (TextField) field(app, "tcpProbeCount");
            tcpText = (TextArea) field(app, "tcpKeepAliveOutput"); aytText = (TextArea) field(app, "heartbeatOutput");
            received = (TextArea) field(app, "receivedOutput"); status = (Label) field(app, "status");
            connect = (Button) field(app, "connect"); disconnect = (Button) field(app, "disconnect");
            check(tcp.isDisabled() && !tcp.isSelected(), "SSH must disable TCP keepalive and default must be off");
            check(idle.getText().equals("15") && retry.getText().equals("3"), "Default timings changed");
            check(probes.getText().equals("3") && !probes.isDisabled() && probes.isEditable(), "Probe count must default to 3 and be editable on startup");
            check(!idle.isDisabled() && !retry.isDisabled() && idle.isEditable() && retry.isEditable(), "Timing fields must be editable on first startup");
            ImageIO.write(SwingFXUtils.fromFXImage(stage.getScene().snapshot(null), null), "png", new File("target/tcp-startup-ui.png"));
            check(!tcpText.isEditable() && tcpText.getText().isEmpty(), "TCP output must start empty and read-only");
            ((ComboBox<String>) field(app, "protocol")).setValue("Telnet");
            check(!tcp.isDisabled(), "Telnet must enable the TCP option");
            check(!idle.isDisabled() && !retry.isDisabled(), "Timing fields must be editable before selecting TCP");
            ayt.setSelected(false); tcp.setSelected(true);
            check(!idle.isDisabled() && !retry.isDisabled(), "Selected TCP must enable timing fields");
            ((TextField) field(app, "host")).setText("127.0.0.1");
            ((TextField) field(app, "port")).setText(Integer.toString(server.getLocalPort()));
            idle.setText("0"); retry.setText("5"); phase = -1;
            started = System.nanoTime();
            timer = new AnimationTimer() {
                @Override public void handle(long now) {
                    try {
                        if (failure != null) throw new AssertionError("Peer failed", failure);
                        check(now - started < 18_000_000_000L, "UI check timed out in phase " + phase);
                        if (phase < 0) {
                            for (Stage candidate : new ArrayList<>(StageHelper.getStages())) {
                                if (candidate == stage || !candidate.isShowing()) continue;
                                candidate.setOpacity(0);
                                DialogPane pane = (DialogPane) candidate.getScene().lookup(".dialog-pane");
                                if (pane == null) continue;
                                check(pane.getHeaderText().equals("Invalid TCP keepalive settings"), "Wrong validation error");
                                if (phase == -2) check(pane.getContentText().contains("1 to 255") && pane.getContentText().contains("Probes"), "Missing probe count range in validation");
                                check(field(app, "active") == null && !connect.isDisabled(), "Invalid settings started a connection");
                                ((Button) pane.lookupButton(ButtonType.OK)).fire();
                                if (phase == -1) {
                                    idle.setText("37"); retry.setText("5"); probes.setText("0"); phase = -2;
                                    Platform.runLater(connect::fire);
                                    continue;
                                }
                                probes.setText("2");
                                idle.setText("37"); retry.setText("5"); phase = 0;
                                Platform.runLater(() -> {
                                    try {
                                        connect.fire(); oldAttempt = field(app, "active");
                                        check(tcp.isDisabled() && idle.isDisabled() && retry.isDisabled() && probes.isDisabled(), "Settings must be locked during connection");
                                    } catch (Throwable ex) { finish(ex); }
                                });
                            }
                            return;
                        }
                        if (phase == 0 && status.getText().startsWith("Connected") && received.getText().contains("device 1")) {
                            check(socketKeepalive(), "Native TCP keepalive was not enabled");
                            checkNativeTimings(37, 5, 2);
                            check(tcpText.getText().contains("configured successfully (idle 37 s, retry 5 s, probes 2)"), "Missing selected timings/count in status");
                            check(tcpText.getText().contains("Individual probe results are unavailable"), "Missing per-probe limitation");
                            check(aytText.getText().isEmpty() && !received.getText().contains("keepalive"), "Monitor output mixed with received data");
                            check(tcp.localToScene(tcp.getBoundsInLocal()).getMaxX() <= stage.getScene().getWidth(), "TCP checkbox is outside the default window");
                            check(retry.localToScene(retry.getBoundsInLocal()).getMaxX() <= stage.getScene().getWidth(), "Retry field is outside the window");
                            check(probes.localToScene(probes.getBoundsInLocal()).getMaxX() <= stage.getScene().getWidth(), "Probes field is outside the window");
                            ImageIO.write(SwingFXUtils.fromFXImage(stage.getScene().snapshot(null), null), "png", new File("target/probe-count-ui.png"));
                            phase = 1; reset.countDown();
                        }
                        if (phase == 1) {
                            for (Stage candidate : new ArrayList<>(StageHelper.getStages())) {
                                if (candidate == stage || !candidate.isShowing()) continue;
                                candidate.setOpacity(0);
                                DialogPane pane = (DialogPane) candidate.getScene().lookup(".dialog-pane");
                                if (pane == null) continue;
                                check("Connection failed".equals(status.getText()), "Reset must fail the connection");
                                check(tcpText.getText().contains("Connection failed:"), "TCP status did not report the failure");
                                check(!tcpText.getText().contains("probe successful"), "A probe success was invented");
                                ((Button) pane.lookupButton(ButtonType.OK)).fire();
                                phase = 2; failedAt = now;
                            }
                        } else if (phase == 2 && now - failedAt > 300_000_000L) {
                            check(!tcp.isDisabled() && !connect.isDisabled(), "Failure did not restore controls");
                            check(!idle.isDisabled() && !retry.isDisabled() && !probes.isDisabled(), "Failure did not unlock timing/count fields");
                            idle.setText("41"); retry.setText("7"); probes.setText("4");
                            connect.fire(); check(tcpText.getText().isEmpty(), "Reconnect did not clear TCP status");
                            Method callback = TerminalApp.class.getDeclaredMethod("tcpKeepAliveMessage", oldAttempt.getClass(), String.class);
                            callback.setAccessible(true); callback.invoke(app, oldAttempt, "STALE OLD CONNECTION");
                            phase = 3;
                        } else if (phase == 3 && status.getText().startsWith("Connected") && received.getText().contains("device 2")) {
                            check(socketKeepalive() && tcpText.getText().contains("configured successfully"), "Reconnect did not reapply TCP settings");
                            checkNativeTimings(41, 7, 4);
                            check(tcpText.getText().contains("idle 41 s, retry 7 s, probes 4"), "Reconnect did not use new timings/count");
                            check(!tcpText.getText().contains("STALE"), "Old connection updated the new transcript");
                            disconnect.fire();
                            check(tcpText.getText().contains("Disconnected; TCP keepalive stopped"), "Manual disconnect not reported");
                            check(!tcpText.getText().contains("Connection failed:"), "Manual disconnect reported a failure");
                            phase = 4;
                        } else if (phase == 4 && secondClosed.getCount() == 0) {
                            tcp.setSelected(false);
                            check(!idle.isDisabled() && !retry.isDisabled() && !probes.isDisabled(), "Unchecked option must allow editing before connection");
                            idle.setText("invalid unused setting"); retry.setText(""); probes.setText("invalid unused count");
                            connect.fire(); phase = 5;
                        } else if (phase == 5 && status.getText().startsWith("Connected") && received.getText().contains("device 3")) {
                            check(idle.isDisabled() && retry.isDisabled() && probes.isDisabled(), "Active connection must lock timing/count fields even with TCP off");
                            check(!socketKeepalive(), "Unchecked TCP option enabled keepalive");
                            check(tcpText.getText().isEmpty(), "Unchecked TCP option produced monitor results");
                            disconnect.fire();
                            check(!idle.isDisabled() && !retry.isDisabled() && !probes.isDisabled(), "Disconnect did not restore editable fields");
                            check(tcpText.getText().isEmpty(), "Disabled TCP option logged disconnect");
                            System.out.println("PASS JavaFX editable probe count default 3, idle/count validation before connecting, native 37/5/2 and 41/7/4 readback, matching status, connection locking, reconnect and disconnect restoration");
                            finish(null);
                        }
                    } catch (Throwable ex) { finish(ex); }
                }
            }; timer.start(); Platform.runLater(connect::fire);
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
        if (failure != null) throw new AssertionError("TCP keepalive UI check failed", failure);
    }
}
