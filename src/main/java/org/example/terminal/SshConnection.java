package org.example.terminal;

import com.jcraft.jsch.*;
import java.io.InputStream;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.function.BiPredicate;

/** One SSH session and interactive shell, including authentication and host trust. */
public final class SshConnection extends AbstractTerminalConnection {
    private final Path knownHosts;
    private volatile Session session;
    private volatile ChannelShell shell;

    public SshConnection(int columns, int rows) {
        this(columns, rows, Paths.get(System.getProperty("user.home"), ".javafx-terminal", "known_hosts"));
    }
    SshConnection(int columns, int rows, Path knownHosts) {
        super(columns, rows); this.knownHosts = knownHosts;
    }
    public InputStream openSsh(String host, int port, String username, String password,
                               String key, BiPredicate<String, String> trust) throws Exception {
        checkOpen();
        JSch jsch = new JSch();
        Files.createDirectories(knownHosts.toAbsolutePath().getParent());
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
        checkOpen(); ssh.connect(CONNECTION_TIMEOUT_MS); checkOpen();
        ChannelShell channel = (ChannelShell) ssh.openChannel("shell"); shell = channel;
        channel.setPtyType("vt100", columns, rows, 0, 0);
        InputStream input = channel.getInputStream(); output = channel.getOutputStream();
        checkOpen(); channel.connect(CONNECTION_TIMEOUT_MS); checkOpen();
        channel.setPtySize(columns, rows, 0, 0);
        return input;
    }
    @Override public boolean isConnected() {
        Session ssh = session;
        ChannelShell channel = shell;
        return !closed.get() && output != null && ssh != null && ssh.isConnected()
                && channel != null && channel.isConnected() && !channel.isClosed();
    }
    @Override public void resize(int columns, int rows) {
        this.columns = columns; this.rows = rows;
        if (closed.get()) return;
        ChannelShell channel = shell;
        if (channel != null && channel.isConnected()) channel.setPtySize(columns, rows, 0, 0);
    }
    @Override public void close() {
        closed.set(true);
        ChannelShell channel = shell; if (channel != null) channel.disconnect();
        Session ssh = session; if (ssh != null) ssh.disconnect();
    }
}
