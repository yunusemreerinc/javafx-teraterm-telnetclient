package org.example.terminal;

import javafx.animation.AnimationTimer;
import javafx.application.*;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TerminalApp extends Application {
    private final TerminalView terminal = new TerminalView();
    private final ComboBox<String> protocol = new ComboBox<>();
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
    private static final class Attempt {
        final Connection connection;
        final BlockingQueue<String> received = new ArrayBlockingQueue<>(128);
        final AtomicBoolean failureReported = new AtomicBoolean();
        volatile boolean cancelled;
        volatile boolean ready;
        volatile Thread reader;
        Attempt(int columns, int rows) { connection = new Connection(columns, rows); }
    }

    @Override public void start(Stage stage) {
        this.stage = stage;
        protocol.getItems().addAll("SSH", "Telnet"); protocol.setValue("SSH");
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
        });
        Button copy = new Button("Copy screen"), paste = new Button("Paste"), clear = new Button("Clear screen");
        copy.setOnAction(e -> terminal.copy()); paste.setOnAction(e -> terminal.paste()); clear.setOnAction(e -> terminal.clear());
        log.setOnAction(e -> toggleLog());
        ToolBar tools = new ToolBar(copy, paste, clear, new Separator(), log, new Label("Ctrl+Shift+C / V • Ctrl+C interrupts"));
        VBox top = new VBox(12, new Label("JavaFX Terminal"), endpoint, credentials, tools); top.setPadding(new Insets(16));
        HBox footer = new HBox(16, status, size); footer.setPadding(new Insets(10, 16, 10, 16));
        BorderPane root = new BorderPane(terminal, top, null, footer, null);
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
                for (int i = 0; i < 16; i++) { String chunk = attempt.received.poll(); if (chunk == null) break; batch.append(chunk); }
                if (batch.length() > 0) terminal.append(batch.toString());
            }
        };
        pump.start(); stage.show(); terminal.requestFocus();
    }
    private void submitWrite(Runnable task) {
        try { writes.execute(task); }
        catch (RejectedExecutionException ex) { status.setText("Input queue full — wait for the connection to respond"); }
    }
    private void connect() {
        if (connect.isDisabled()) return;
        String hostname = host.getText().trim(), user = username.getText().trim(), secret = password.getText(), privateKey = key.getText().trim();
        boolean ssh = protocol.getValue().equals("SSH");
        int number;
        try { number = Integer.parseInt(port.getText().trim()); if (number < 1 || number > 65535) throw new NumberFormatException(); }
        catch (NumberFormatException ex) { error("Invalid port", "Enter a port from 1 to 65535."); return; }
        if (hostname.isEmpty() || (ssh && user.isEmpty())) { error("Connection details missing", "Enter a host" + (ssh ? " and SSH username." : ".")); return; }
        try {
            if (ssh && !privateKey.isEmpty() && !Files.isRegularFile(Path.of(privateKey))) { error("Private key missing", "Choose an existing private key file."); return; }
        } catch (InvalidPathException ex) { error("Invalid private key path", "Choose an existing private key file."); return; }
        disconnect(); terminal.clear(); password.clear();
        Attempt attempt = new Attempt(terminal.columns(), terminal.rows()); active = attempt;
        connect.setDisable(true); disconnect.setDisable(false); status.setText("Connecting to " + hostname + ":" + number + "…");
        io.execute(() -> {
            attempt.reader = Thread.currentThread();
            try {
                InputStream stream = ssh ? attempt.connection.openSsh(hostname, number, user, secret, privateKey, (name, fingerprint) -> trust(attempt, name, fingerprint)) : attempt.connection.openTelnet(hostname, number);
                attempt.ready = true;
                Platform.runLater(() -> { if (active == attempt && !attempt.cancelled) { status.setText("Connected • " + (ssh ? "SSH" : "Telnet") + " • " + hostname + ":" + number); terminal.requestFocus(); } });
                try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                    char[] buffer = new char[4096]; int count;
                    while (!attempt.cancelled && (count = reader.read(buffer)) != -1) {
                        String chunk = new String(buffer, 0, count); writeLog(chunk); attempt.received.put(chunk);
                    }
                }
                Platform.runLater(() -> finish(attempt, "Remote connection closed"));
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
        Platform.runLater(() -> { if (active == attempt && !attempt.cancelled && !stopping) { finish(attempt, "Connection failed"); error("Connection failed", ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage()); } });
    }
    private void finish(Attempt attempt, String message) {
        if (active == attempt && !attempt.cancelled && !stopping) { status.setText(message); connect.setDisable(false); disconnect.setDisable(true); }
    }
    private void disconnect() {
        Attempt attempt = active; active = null;
        if (attempt != null) { attempt.cancelled = true; if (attempt.reader != null) attempt.reader.interrupt(); io.execute(attempt.connection::close); }
        connect.setDisable(false); disconnect.setDisable(true); status.setText("Disconnected");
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
