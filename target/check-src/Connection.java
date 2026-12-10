package org.example.terminal;

import com.jcraft.jsch.*;
import org.apache.commons.net.telnet.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiPredicate;

/** One connection, with blocking operations confined to background threads. */
public final class Connection implements AutoCloseable {
    private final AtomicBoolean closed = new AtomicBoolean();
    private volatile TelnetClient telnet;
    private volatile Session session;
    private volatile ChannelShell shell;
    private volatile OutputStream output;
    private volatile int columns, rows;
    public Connection(int columns, int rows) { this.columns = columns; this.rows = rows; }

    public InputStream openTelnet(String host, int port) throws Exception {
        TelnetClient client = new TelnetClient("vt100"); telnet = client;
        client.setConnectTimeout(10000);
        client.addOptionHandler(new TerminalTypeOptionHandler("vt100", false, false, true, false));
        client.addOptionHandler(new EchoOptionHandler(false, false, false, true));
        client.addOptionHandler(new SuppressGAOptionHandler(true, true, true, true));
        client.addOptionHandler(new WindowSizeOptionHandler(columns, rows, true, false, true, false));
        checkOpen(); client.connect(host, port); checkOpen();
        output = client.getOutputStream(); return client.getInputStream();
    }
    public InputStream openSsh(String host, int port, String username, String password,
                               String key, BiPredicate<String, String> trust) throws Exception {
        JSch jsch = new JSch();
        Path knownHosts = Path.of(System.getProperty("user.home"), ".javafx-terminal", "known_hosts");
        Files.createDirectories(knownHosts.getParent());
        if (!Files.exists(knownHosts)) Files.createFile(knownHosts);
        jsch.setKnownHosts(knownHosts.toString());
        HostKeyRepository repository = jsch.getHostKeyRepository();
        jsch.setHostKeyRepository(new HostKeyRepository() {
            public int check(String name, byte[] bytes) {
                int result = repository.check(name, bytes);
                // Changed keys are never offered for automatic replacement.
                if (result != NOT_INCLUDED || closed.get()) return result;
                try {
                    String fingerprint = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes));
                    if (trust.test(name, fingerprint) && !closed.get()) {
                        repository.add(new HostKey(name, bytes), null);
                        return OK;
                    }
                } catch (Exception e) { throw new IllegalStateException("Cannot verify host key", e); }
                return NOT_INCLUDED;
            }
            public void add(HostKey key, UserInfo info) { repository.add(key, info); }
            public void remove(String host, String type) { repository.remove(host, type); }
            public void remove(String host, String type, byte[] key) { repository.remove(host, type, key); }
            public String getKnownHostsRepositoryID() { return repository.getKnownHostsRepositoryID(); }
            public HostKey[] getHostKey() { return repository.getHostKey(); }
            public HostKey[] getHostKey(String host, String type) { return repository.getHostKey(host, type); }
        });
        if (!key.isEmpty()) {
            if (password.isEmpty()) jsch.addIdentity(key);
            else jsch.addIdentity(key, password);
        }
        Session ssh = jsch.getSession(username, host, port); session = ssh;
        if (key.isEmpty()) ssh.setPassword(password);
        ssh.setConfig("StrictHostKeyChecking", "yes");
        ssh.setConfig("PreferredAuthentications", key.isEmpty() ? "password" : "publickey");
        ssh.setServerAliveInterval(15000); ssh.setServerAliveCountMax(3);
        checkOpen(); ssh.connect(10000); checkOpen();
        ChannelShell channel = (ChannelShell) ssh.openChannel("shell"); shell = channel;
        channel.setPtyType("vt100", columns, rows, 0, 0);
        InputStream input = channel.getInputStream(); output = channel.getOutputStream();
        checkOpen(); channel.connect(10000); checkOpen();
        channel.setPtySize(columns, rows, 0, 0);
        return input;
    }
    private void checkOpen() throws IOException {
        if (closed.get()) { close(); throw new IOException("Connection cancelled"); }
    }
    public synchronized void send(String data) throws IOException {
        checkOpen();
        if (output == null) return;
        output.write(data.getBytes(StandardCharsets.UTF_8)); output.flush();
    }
    public void resize(int columns, int rows) throws IOException {
        this.columns = columns; this.rows = rows;
        if (closed.get()) return;
        ChannelShell channel = shell;
        if (channel != null && channel.isConnected()) channel.setPtySize(columns, rows, 0, 0);
        TelnetClient client = telnet;
        if (client != null && client.isConnected()) {
            try { client.deleteOptionHandler(TelnetOption.WINDOW_SIZE); client.addOptionHandler(new WindowSizeOptionHandler(columns, rows, true, false, true, false)); }
            catch (InvalidTelnetOptionException e) { throw new IOException(e); }
        }
    }
    @Override public void close() {
        closed.set(true);
        ChannelShell channel = shell; if (channel != null) channel.disconnect();
        Session ssh = session; if (ssh != null) ssh.disconnect();
        TelnetClient client = telnet;
        if (client != null) try { client.disconnect(); } catch (IOException ignored) { }
    }
}
