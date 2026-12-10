package org.example.terminal;

import javafx.animation.AnimationTimer;
import javafx.application.*;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TerminalApp extends Application {
    private final TerminalView terminal = new TerminalView();
    private final TextArea receivedOutput = new TextArea();
    private final TextArea heartbeatOutput = new TextArea();
    private final TextArea tcpKeepAliveOutput = new TextArea();
    private final ReceivedTextFormatter receivedFormatter = new ReceivedTextFormatter();
    private static final int MAX_RECEIVED_CHARACTERS = 1_000_000;
    private static final int MAX_HEARTBEAT_CHARACTERS = 100_000;
    private final ComboBox<String> protocol = new ComboBox<>();
    private final ComboBox<String> backspace = new ComboBox<>();
    private final CheckBox aytHeartbeat = new CheckBox("AYT heartbeat");
    private final CheckBox tcpKeepAlive = new CheckBox("TCP keepalive");
    private final TextField tcpIdleSeconds = new TextField(Integer.toString(TcpKeepAlive.DEFAULT_IDLE_SECONDS));
    private final TextField tcpRetrySeconds = new TextField(Integer.toString(TcpKeepAlive.DEFAULT_RETRY_SECONDS));
    private final TextField tcpProbeCount = new TextField(Integer.toString(TcpKeepAlive.DEFAULT_PROBE_COUNT));
    private final TextField host = new TextField(), port = new TextField("22"), username = new TextField(), key = new TextField();
    private final PasswordField password = new PasswordField();
    private final Button connect = new Button("Connect"), disconnect = new Button("Disconnect"), log = new Button("Start log");
    private final Label status = new Label("Disconnected"), size = new Label();
    private final ExecutorService io = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "connection-io"); t.setDaemon(true); return t; });
    private final ThreadPoolExecutor writes = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(256), r -> { Thread t = new Thread(r, "terminal-input"); t.setDaemon(true); return t; });
    private volatile Attempt active;
    private BufferedWriter logWriter;
    private Stage stage;
    private AnimationTimer pump;
    private boolean stopping;
    private static final class ReceivedChunk {
        final String text;
        final LocalDateTime receivedAt;
        ReceivedChunk(String text, LocalDateTime receivedAt) { this.text = text; this.receivedAt = receivedAt; }
    }
    private static final class Attempt {
        final TerminalConnection connection;
        final BlockingQueue<ReceivedChunk> received = new ArrayBlockingQueue<>(128);
        final AtomicBoolean failureReported = new AtomicBoolean();
        volatile boolean cancelled;
        volatile boolean ready;
        volatile Thread reader;
        volatile boolean tcpKeepAliveConfigured;
        Attempt(TerminalConnection connection) { this.connection = connection; }
    }

    @Override public void start(Stage stage) {
        this.stage = stage;
        protocol.getItems().addAll("SSH", "Telnet"); protocol.setValue("SSH");
        backspace.setId("backspaceMode");
        backspace.getItems().addAll("Ctrl+H (0x08)", "DEL (0x7F)");
        backspace.valueProperty().addListener((o, old, value) -> terminal.setBackspaceSendsDelete("DEL (0x7F)".equals(value)));
        backspace.setValue("DEL (0x7F)");
        aytHeartbeat.setId("aytHeartbeat");
        aytHeartbeat.setSelected(true); aytHeartbeat.setDisable(true);
        aytHeartbeat.setTooltip(new Tooltip("Check the Telnet device every 15 seconds. Disable if it does not support AYT. Applies to the next connection."));
        tcpKeepAlive.setId("tcpKeepAlive");
        tcpKeepAlive.setDisable(true);
        tcpKeepAlive.setTooltip(new Tooltip("Windows Telnet TCP keepalive using the selected timings and probe count. Requires Windows 10 version 1703 or later, or Windows 11. Applies to the next connection."));
        tcpIdleSeconds.setId("tcpKeepAliveIdleSeconds");
        tcpRetrySeconds.setId("tcpKeepAliveRetrySeconds");
        tcpProbeCount.setId("tcpKeepAliveProbeCount");
        tcpIdleSeconds.setPrefColumnCount(5); tcpRetrySeconds.setPrefColumnCount(5);
        tcpProbeCount.setPrefColumnCount(3);
        tcpIdleSeconds.setTooltip(new Tooltip("Seconds of inactivity before the first TCP keepalive probe. Applies to the next connection."));
        tcpRetrySeconds.setTooltip(new Tooltip("Seconds between unanswered TCP keepalive probes. Applies to the next connection."));
        tcpProbeCount.setTooltip(new Tooltip("Number of unanswered TCP keepalive probes before Windows terminates the connection (1-255). Applies to the next connection."));
        tcpIdleSeconds.disableProperty().bind(connect.disableProperty());
        tcpRetrySeconds.disableProperty().bind(connect.disableProperty());
        tcpProbeCount.disableProperty().bind(connect.disableProperty());
        host.setPromptText("Hostname or IP address"); username.setPromptText("SSH username");
        password.setPromptText("Password / key passphrase"); key.setPromptText("Optional private key file");
        port.setPrefColumnCount(5); host.setPrefColumnCount(22);
        Button browse = new Button("Browse…");
        browse.setOnAction(e -> { File file = new FileChooser().showOpenDialog(stage); if (file != null) key.setText(file.getAbsolutePath()); });
        HBox endpoint = new HBox(10, new Label("Protocol"), protocol, new Label("Host"), host, new Label("Port"), port, connect, disconnect);
        HBox.setHgrow(host, Priority.ALWAYS);
        HBox credentials = new HBox(10, new Label("User"), username, password, key, browse);
        HBox.setHgrow(key, Priority.ALWAYS);
        protocol.valueProperty().addListener((o, old, value) -> {
            port.setText(value.equals("SSH") ? "22" : "23");
            credentials.setDisable(value.equals("Telnet"));
            backspace.setValue(value.equals("SSH") ? "DEL (0x7F)" : "Ctrl+H (0x08)");
            aytHeartbeat.setDisable(value.equals("SSH") || connect.isDisabled());
            tcpKeepAlive.setDisable(value.equals("SSH") || connect.isDisabled());
        });
        Button copy = new Button("Copy"), paste = new Button("Paste"), clear = new Button("Clear screen");
        copy.setOnAction(e -> terminal.copy()); paste.setOnAction(e -> terminal.paste()); clear.setOnAction(e -> terminal.clear());
        log.setOnAction(e -> toggleLog());
        ToolBar tools = new ToolBar(copy, paste, clear, new Separator(), log, new Separator(), new Label("Backspace"), backspace);
        ToolBar connectionTools = new ToolBar(aytHeartbeat, new Separator(), tcpKeepAlive,
                new Label("Idle (s)"), tcpIdleSeconds, new Label("Retry (s)"), tcpRetrySeconds,
                new Label("Probes"), tcpProbeCount);
        VBox top = new VBox(12, new Label("JavaFX Terminal"), endpoint, credentials, tools, connectionTools); top.setPadding(new Insets(16));
        HBox footer = new HBox(16, status, size); footer.setPadding(new Insets(10, 16, 10, 16));
        receivedOutput.setId("receivedOutput");
        receivedOutput.setEditable(false);
        receivedOutput.setWrapText(false);
        receivedOutput.setPromptText("Output received from the connected device appears here.");
        receivedOutput.setStyle("-fx-font-family: Monospaced;");
        Button clearReceived = new Button("Clear received output");
        clearReceived.setOnAction(e -> clearReceivedOutput());
        HBox receivedHeader = new HBox(16, new Label("Received device output"), clearReceived);
        receivedHeader.setPadding(new Insets(6, 10, 6, 10));
        VBox receivedPanel = new VBox(receivedHeader, receivedOutput);
        VBox.setVgrow(receivedOutput, Priority.ALWAYS);
        heartbeatOutput.setId("heartbeatOutput");
        heartbeatOutput.setEditable(false);
        heartbeatOutput.setWrapText(false);
        heartbeatOutput.setPrefRowCount(3);
        heartbeatOutput.setPromptText("Telnet AYT heartbeat results appear here.");
        heartbeatOutput.setStyle("-fx-font-family: Monospaced;");
        HBox heartbeatHeader = new HBox(new Label("Heartbeat results"));
        heartbeatHeader.setPadding(new Insets(6, 10, 6, 10));
        VBox heartbeatPanel = new VBox(heartbeatHeader, heartbeatOutput);
        VBox.setVgrow(heartbeatOutput, Priority.ALWAYS);
        tcpKeepAliveOutput.setId("tcpKeepAliveOutput");
        tcpKeepAliveOutput.setEditable(false);
        tcpKeepAliveOutput.setWrapText(true);
        tcpKeepAliveOutput.setPrefRowCount(3);
        tcpKeepAliveOutput.setPromptText("TCP keepalive configuration and connection events appear here.");
        tcpKeepAliveOutput.setStyle("-fx-font-family: Monospaced;");
        HBox tcpHeader = new HBox(new Label("TCP keepalive status"));
        tcpHeader.setPadding(new Insets(6, 10, 6, 10));
        VBox tcpPanel = new VBox(tcpHeader, tcpKeepAliveOutput);
        VBox.setVgrow(tcpKeepAliveOutput, Priority.ALWAYS);
        heartbeatPanel.setMinWidth(0); tcpPanel.setMinWidth(0);
        SplitPane monitors = new SplitPane(heartbeatPanel, tcpPanel);
        SplitPane displays = new SplitPane(terminal, receivedPanel, monitors);
        displays.setOrientation(Orientation.VERTICAL);
        displays.setDividerPositions(0.55, 0.82);
        BorderPane root = new BorderPane(displays, top, null, footer, null);
        Scene scene = new Scene(root, 1100, 700);
        scene.getStylesheets().add(getClass().getResource("terminal.css").toExternalForm());
        stage.setTitle("JavaFX Terminal — SSH / Telnet"); stage.setScene(scene); stage.setMinWidth(900); stage.setMinHeight(450);
        connect.setOnAction(e -> connect()); host.setOnAction(e -> connect()); disconnect.setOnAction(e -> disconnect()); disconnect.setDisable(true);
        terminal.onInput(text -> {
            Attempt attempt = active;
            if (attempt == null || attempt.cancelled || !attempt.ready) return;
            if (text.length() > 1_000_000) { error("Paste is too large", "Paste at most 1,000,000 characters at once."); return; }
            submitWrite(() -> { if (active == attempt && !attempt.cancelled && attempt.ready) try { attempt.connection.send(text); } catch (IOException ex) { fail(attempt, ex); } });
        });
        terminal.onResize((columns, rows) -> {
            size.setText(columns + " × " + rows);
            Attempt attempt = active;
            if (attempt != null && !attempt.cancelled) submitWrite(() -> { try { attempt.connection.resize(columns, rows); } catch (IOException ex) { fail(attempt, ex); } });
        });
        pump = new AnimationTimer() {
            @Override public void handle(long now) {
                Attempt attempt = active; if (attempt == null) return;
                StringBuilder batch = new StringBuilder();
                StringBuilder transcript = new StringBuilder();
                for (int i = 0; i < 16; i++) {
                    ReceivedChunk chunk = attempt.received.poll(); if (chunk == null) break;
                    batch.append(chunk.text);
                    transcript.append(receivedFormatter.format(chunk.text, chunk.receivedAt));
                }
                if (batch.length() > 0) {
                    String text = batch.toString();
                    terminal.append(text);
                    receivedOutput.appendText(transcript.toString());
                    int excess = receivedOutput.getLength() - MAX_RECEIVED_CHARACTERS;
                    if (excess > 0) receivedOutput.deleteText(0, excess);
                    receivedOutput.positionCaret(receivedOutput.getLength());
                }
            }
        };
        pump.start(); stage.show(); terminal.requestFocus();
    }
    private void clearReceivedOutput() {
        receivedOutput.clear();
        receivedFormatter.reset();
    }
    private void heartbeatResult(Attempt attempt, boolean success) {
        Platform.runLater(() -> {
            if (active != attempt || attempt.cancelled || stopping) return;
            heartbeatOutput.appendText(success ? "heartbeat successful\n" : "heartbeat failed\n");
            int excess = heartbeatOutput.getLength() - MAX_HEARTBEAT_CHARACTERS;
            if (excess > 0) heartbeatOutput.deleteText(0, excess);
            heartbeatOutput.positionCaret(heartbeatOutput.getLength());
        });
    }
    private void tcpKeepAliveMessage(Attempt attempt, String message) {
        Platform.runLater(() -> {
            if (active == attempt && !attempt.cancelled && !stopping) appendTcpKeepAliveMessage(message);
        });
    }
    private void appendTcpKeepAliveMessage(String message) {
        tcpKeepAliveOutput.appendText(message + "\n");
        int excess = tcpKeepAliveOutput.getLength() - MAX_HEARTBEAT_CHARACTERS;
        if (excess > 0) tcpKeepAliveOutput.deleteText(0, excess);
        tcpKeepAliveOutput.positionCaret(tcpKeepAliveOutput.getLength());
    }
    private void submitWrite(Runnable task) {
        try { writes.execute(task); }
        catch (RejectedExecutionException ex) { status.setText("Input queue full — wait for the connection to respond"); }
    }
    private void connect() {
        if (connect.isDisabled()) return;
        String hostname = host.getText().trim(), user = username.getText().trim(), secret = password.getText(), privateKey = key.getText().trim();
        boolean ssh = protocol.getValue().equals("SSH");
        boolean useHeartbeat = !ssh && aytHeartbeat.isSelected();
        boolean useTcpKeepAlive = !ssh && tcpKeepAlive.isSelected();
        int number;
        try { number = Integer.parseInt(port.getText().trim()); if (number < 1 || number > 65535) throw new NumberFormatException(); }
        catch (NumberFormatException ex) { error("Invalid port", "Enter a port from 1 to 65535."); return; }
        if (hostname.isEmpty() || (ssh && user.isEmpty())) { error("Connection details missing", "Enter a host" + (ssh ? " and SSH username." : ".")); return; }
        final int idleSeconds, retrySeconds;
        try {
            idleSeconds = useTcpKeepAlive ? Integer.parseInt(tcpIdleSeconds.getText().trim()) : TcpKeepAlive.DEFAULT_IDLE_SECONDS;
            retrySeconds = useTcpKeepAlive ? Integer.parseInt(tcpRetrySeconds.getText().trim()) : TcpKeepAlive.DEFAULT_RETRY_SECONDS;
            if (idleSeconds < 1 || idleSeconds > TcpKeepAlive.MAX_SECONDS || retrySeconds < 1 || retrySeconds > TcpKeepAlive.MAX_SECONDS) throw new NumberFormatException();
        } catch (NumberFormatException ex) {
            error("Invalid TCP keepalive settings", "Enter whole seconds from 1 to " + TcpKeepAlive.MAX_SECONDS + " for both idle and retry.");
            return;
        }
        final int probeCount;
        try {
            probeCount = useTcpKeepAlive ? Integer.parseInt(tcpProbeCount.getText().trim()) : TcpKeepAlive.DEFAULT_PROBE_COUNT;
            if (probeCount < 1 || probeCount > TcpKeepAlive.MAX_PROBE_COUNT) throw new NumberFormatException();
        } catch (NumberFormatException ex) {
            error("Invalid TCP keepalive settings", "Enter a whole number from 1 to " + TcpKeepAlive.MAX_PROBE_COUNT + " for Probes.");
            return;
        }
        try {
            if (ssh && !privateKey.isEmpty() && !Files.isRegularFile(Paths.get(privateKey))) { error("Private key missing", "Choose an existing private key file."); return; }
        } catch (InvalidPathException ex) { error("Invalid private key path", "Choose an existing private key file."); return; }
        disconnect(); terminal.clear(); clearReceivedOutput(); heartbeatOutput.clear(); tcpKeepAliveOutput.clear(); password.clear();
        final Attempt attempt;
        final Callable<InputStream> openConnection;
        if (ssh) {
            SshConnection connection = new SshConnection(terminal.columns(), terminal.rows());
            attempt = new Attempt(connection);
            openConnection = () -> connection.openSsh(hostname, number, user, secret, privateKey, (name, fingerprint) -> trust(attempt, name, fingerprint));
        } else {
            TelnetConnection connection = new TelnetConnection(terminal.columns(), terminal.rows());
            attempt = new Attempt(connection);
            openConnection = () -> {
                InputStream stream = connection.openTelnet(hostname, number);
                if (useTcpKeepAlive) {
                    try {
                        connection.enableTcpKeepAlive(idleSeconds, retrySeconds, probeCount);
                        attempt.tcpKeepAliveConfigured = true;
                        tcpKeepAliveMessage(attempt, "TCP keepalive configured successfully (idle " + idleSeconds + " s, retry " + retrySeconds + " s, probes " + probeCount + ").\nIndividual probe results are unavailable.");
                    } catch (IOException ex) {
                        tcpKeepAliveMessage(attempt, "TCP keepalive configuration failed: " + ex.getMessage());
                        throw ex;
                    }
                }
                if (useHeartbeat) connection.startHeartbeat(result -> heartbeatResult(attempt, result), error -> fail(attempt, error));
                return stream;
            };
        }
        active = attempt;
        connect.setDisable(true); disconnect.setDisable(false); aytHeartbeat.setDisable(true); tcpKeepAlive.setDisable(true); status.setText("Connecting to " + hostname + ":" + number + "…");
        io.execute(() -> {
            attempt.reader = Thread.currentThread();
            try {
                InputStream stream = openConnection.call();
                attempt.ready = true;
                Platform.runLater(() -> { if (active == attempt && !attempt.cancelled) { status.setText("Connected • " + (ssh ? "SSH" : "Telnet") + " • " + hostname + ":" + number); terminal.requestFocus(); } });
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    char[] buffer = new char[4096]; int count;
                    while (!attempt.cancelled && (count = reader.read(buffer)) != -1) {
                        ReceivedChunk chunk = new ReceivedChunk(new String(buffer, 0, count), LocalDateTime.now());
                        writeLog(chunk.text); attempt.received.put(chunk);
                    }
                }
                Platform.runLater(() -> {
                    if (!attempt.failureReported.get()) {
                        if (active == attempt && !attempt.cancelled && !stopping && attempt.tcpKeepAliveConfigured) appendTcpKeepAliveMessage("Remote connection closed.");
                        finish(attempt, "Remote connection closed");
                    }
                });
            } catch (Exception ex) { if (!attempt.cancelled) fail(attempt, ex); }
            finally { attempt.ready = false; attempt.connection.close(); }
        });
    }
    private boolean trust(Attempt attempt, String host, String fingerprint) {
        FutureTask<Boolean> response = new FutureTask<>(() -> {
            if (attempt.cancelled || stopping) return false;
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION, "Host: " + host + "\n\n" + fingerprint + "\n\nVerify this fingerprint with the server administrator, then accept to remember this host.", ButtonType.YES, ButtonType.NO);
            alert.initOwner(stage); alert.setTitle("Unknown SSH host"); alert.setHeaderText("Trust this server's host key?");
            return alert.showAndWait().orElse(ButtonType.NO) == ButtonType.YES;
        });
        Platform.runLater(response);
        try { return response.get(); } catch (Exception ex) { return false; }
    }
    private void fail(Attempt attempt, Exception ex) {
        if (!attempt.failureReported.compareAndSet(false, true)) return;
        attempt.ready = false;
        attempt.connection.close();
        Platform.runLater(() -> { if (active == attempt && !attempt.cancelled && !stopping) {
            String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            if (attempt.tcpKeepAliveConfigured) appendTcpKeepAliveMessage("Connection failed: " + message);
            finish(attempt, "Connection failed"); error("Connection failed", message);
        } });
    }
    private void finish(Attempt attempt, String message) {
        if (active == attempt && !attempt.cancelled && !stopping) {
            status.setText(message); connect.setDisable(false); disconnect.setDisable(true);
            aytHeartbeat.setDisable(protocol.getValue().equals("SSH"));
            tcpKeepAlive.setDisable(protocol.getValue().equals("SSH"));
        }
    }
    private void disconnect() {
        Attempt attempt = active;
        if (attempt != null && attempt.tcpKeepAliveConfigured && !attempt.cancelled && !disconnect.isDisabled() && !stopping) appendTcpKeepAliveMessage("Disconnected; TCP keepalive stopped.");
        active = null;
        if (attempt != null) { attempt.cancelled = true; if (attempt.reader != null) attempt.reader.interrupt(); io.execute(attempt.connection::close); }
        connect.setDisable(false); disconnect.setDisable(true); status.setText("Disconnected");
        aytHeartbeat.setDisable(protocol.getValue().equals("SSH"));
        tcpKeepAlive.setDisable(protocol.getValue().equals("SSH"));
    }
    private synchronized void writeLog(String text) throws IOException { if (logWriter != null) { logWriter.write(text); logWriter.flush(); } }
    private synchronized void toggleLog() {
        if (logWriter != null) { closeLog(); return; }
        FileChooser chooser = new FileChooser(); chooser.setTitle("Save received terminal output"); chooser.setInitialFileName("terminal.log");
        File file = chooser.showSaveDialog(stage); if (file == null) return;
        try { logWriter = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8); log.setText("Stop log"); }
        catch (IOException ex) { error("Cannot open log", ex.getMessage()); }
    }
    private synchronized void closeLog() {
        try { if (logWriter != null) logWriter.close(); } catch (IOException ex) { if (!stopping) error("Cannot close log", ex.getMessage()); }
        finally { logWriter = null; log.setText("Start log"); }
    }
    private void error(String title, String message) { Alert alert = new Alert(Alert.AlertType.ERROR, message, ButtonType.OK); alert.initOwner(stage); alert.setTitle(title); alert.setHeaderText(title); alert.showAndWait(); }
    @Override public void stop() { stopping = true; pump.stop(); disconnect(); closeLog(); writes.shutdownNow(); io.shutdown(); }
    public static void main(String[] args) { launch(args); }
}
