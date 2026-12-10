package org.example.terminal;

import java.io.IOException;

/** Common operations after a Telnet or SSH connection has been opened. */
public interface TerminalConnection extends AutoCloseable {
    /** Local transport state; does not probe the peer or confirm a Telnet login. */
    boolean isConnected();
    void send(String text) throws IOException;
    void resize(int columns, int rows) throws IOException;
    @Override void close();
}
