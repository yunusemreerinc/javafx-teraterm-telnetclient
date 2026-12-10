package org.example.terminal;

import org.apache.commons.net.telnet.*;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.Socket;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** One Telnet connection; opening, reading and writing run on background threads. */
public final class TelnetConnection extends AbstractTerminalConnection {
    private volatile DeviceTelnetClient telnet;
    private final Object transportLock = new Object();
    private static final Duration HEARTBEAT_INTERVAL = Duration.ofSeconds(15);
    private static final Duration AYT_RESPONSE_TIMEOUT = Duration.ofSeconds(3);
    private static final int MAX_MISSED_HEARTBEATS = 2;
    private final Object heartbeatLock = new Object();
    private final AtomicBoolean heartbeatFailureReported = new AtomicBoolean();
    private ScheduledExecutorService heartbeat;

    private static final class DeviceTelnetClient extends TelnetClient {
        DeviceTelnetClient() { super("vt100"); }
        Socket transport() { return _socket_; }
    }

    public TelnetConnection(int columns, int rows) { super(columns, rows); }

    public InputStream openTelnet(String host, int port) throws Exception {
        checkOpen();
        DeviceTelnetClient client = new DeviceTelnetClient(); telnet = client;
        client.setConnectTimeout(CONNECTION_TIMEOUT_MS);
        client.addOptionHandler(new TerminalTypeOptionHandler("vt100", false, false, true, false));
        client.addOptionHandler(new EchoOptionHandler(false, false, false, true));
        client.addOptionHandler(new SuppressGAOptionHandler(true, true, true, true));
        client.addOptionHandler(new WindowSizeOptionHandler(columns, rows, true, false, true, false));
        checkOpen(); client.connect(host, port); checkOpen();
        output = client.getOutputStream();
        return client.getInputStream();
    }
    @Override public boolean isConnected() {
        TelnetClient client = telnet;
        return !closed.get() && output != null && client != null && client.isConnected();
    }
    /** Enables Windows TCP keepalive: 15 s idle, 3 s retry interval and 3 unanswered probes. */
    public void enableTcpKeepAlive() throws IOException {
        enableTcpKeepAlive(TcpKeepAlive.DEFAULT_IDLE_SECONDS, TcpKeepAlive.DEFAULT_RETRY_SECONDS);
    }
    /** Enables Windows TCP keepalive with the specified timings and the default probe count. */
    public void enableTcpKeepAlive(int idleSeconds, int retrySeconds) throws IOException {
        enableTcpKeepAlive(idleSeconds, retrySeconds, TcpKeepAlive.DEFAULT_PROBE_COUNT);
    }
    /** Enables Windows TCP keepalive with the specified timings and 1-255 unanswered probes. */
    public void enableTcpKeepAlive(int idleSeconds, int retrySeconds, int probeCount) throws IOException {
        synchronized (transportLock) {
            checkOpen();
            DeviceTelnetClient client = telnet;
            if (!isConnected() || client == null) throw new IOException("TCP keepalive requires an open Telnet connection.");
            TcpKeepAlive.configure(client.transport(), idleSeconds, retrySeconds, probeCount);
        }
    }
    /** Starts non-overlapping AYT probes; the listener runs on the heartbeat thread. */
    public void startHeartbeat(Consumer<IOException> onFailure) {
        startHeartbeat(result -> { }, onFailure);
    }
    /** Reports each completed probe before any terminal failure; listeners run on the heartbeat thread. */
    public void startHeartbeat(Consumer<Boolean> onResult, Consumer<IOException> onFailure) {
        startHeartbeat(HEARTBEAT_INTERVAL, AYT_RESPONSE_TIMEOUT, MAX_MISSED_HEARTBEATS, onResult, onFailure);
    }
    void startHeartbeat(Duration interval, Duration responseTimeout, int missedLimit, Consumer<IOException> onFailure) {
        startHeartbeat(interval, responseTimeout, missedLimit, result -> { }, onFailure);
    }
    void startHeartbeat(Duration interval, Duration responseTimeout, int missedLimit, Consumer<Boolean> onResult, Consumer<IOException> onFailure) {
        Objects.requireNonNull(onResult, "onResult");
        Objects.requireNonNull(onFailure, "onFailure");
        long intervalMillis = interval.toMillis();
        if (intervalMillis <= 0 || responseTimeout.toMillis() <= 0 || missedLimit <= 0) {
            throw new IllegalArgumentException("Heartbeat interval, timeout and missed limit must be positive");
        }
        synchronized (heartbeatLock) {
            if (closed.get() || !isConnected() || heartbeat != null) return;
            TelnetClient client = telnet;
            heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread thread = new Thread(r, "telnet-heartbeat"); thread.setDaemon(true); return thread;
            });
            heartbeat.scheduleAtFixedRate(new Runnable() {
                private int misses;
                @Override public void run() {
                    if (closed.get() || !client.isConnected()) return;
                    IOException failure = null;
                    boolean success = false;
                    try {
                        success = client.sendAYT(responseTimeout);
                        if (success) misses = 0;
                        else if (++misses >= missedLimit) {
                            failure = new SocketTimeoutException("Telnet heartbeat timed out after " + missedLimit
                                    + " consecutive unanswered AYT requests (" + responseTimeout.toMillis() + " ms per request).");
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return; // Closing a connection cancels an in-flight probe.
                    } catch (IOException ex) { failure = ex; }
                    try {
                        if (!closed.get()) onResult.accept(success);
                    } finally {
                        if (failure != null && !closed.get() && heartbeatFailureReported.compareAndSet(false, true)) {
                            // Notify first so the application records the cause before close wakes its reader.
                            try { onFailure.accept(failure); } finally { close(); }
                        }
                    }
                }
            }, intervalMillis, intervalMillis, TimeUnit.MILLISECONDS);
        }
    }
    @Override public void resize(int columns, int rows) throws IOException {
        this.columns = columns; this.rows = rows;
        if (closed.get()) return;
        TelnetClient client = telnet;
        if (client != null && client.isConnected()) {
            try {
                client.deleteOptionHandler(TelnetOption.WINDOW_SIZE);
                client.addOptionHandler(new WindowSizeOptionHandler(columns, rows, true, false, true, false));
            } catch (InvalidTelnetOptionException e) { throw new IOException(e); }
        }
    }
    @Override public void close() {
        closed.set(true);
        ScheduledExecutorService monitor;
        synchronized (heartbeatLock) { monitor = heartbeat; heartbeat = null; }
        if (monitor != null) monitor.shutdownNow();
        synchronized (transportLock) {
            TelnetClient client = telnet;
            if (client != null) try { client.disconnect(); } catch (IOException ignored) { }
        }
    }
}
