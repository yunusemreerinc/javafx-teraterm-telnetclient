package org.example.terminal;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Shared timeout, cancellation and outgoing stream handling; no protocol logic. */
abstract class AbstractTerminalConnection implements TerminalConnection {
    protected static final int CONNECTION_TIMEOUT_MS = 10_000;
    protected final AtomicBoolean closed = new AtomicBoolean();
    protected volatile OutputStream output;
    protected volatile int columns, rows;

    protected AbstractTerminalConnection(int columns, int rows) {
        this.columns = columns; this.rows = rows;
    }
    protected final void checkOpen() throws IOException {
        if (closed.get()) { close(); throw new IOException("Connection cancelled"); }
    }
    @Override public final synchronized void send(String text) throws IOException {
        checkOpen();
        if (output == null) return;
        output.write(text.getBytes(StandardCharsets.UTF_8)); output.flush();
    }
}
