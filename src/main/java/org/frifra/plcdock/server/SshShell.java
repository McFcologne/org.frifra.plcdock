package org.frifra.plcdock.server;

import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One SSH session of the {@link SshConsole}: the command line with an editable line and a history (a terminal was
 * requested), a plain line-by-line reader (input from a pipe), or a single command given on the ssh command line.
 * {@code use <plc>} selects the PLC for the next commands, a PLC name in front of a command sends that one command
 * there ({@code keller show server}), and {@code exit} leaves.
 */
final class SshShell implements Command, Runnable {
    private static final Logger LOG = LoggerFactory.getLogger(SshShell.class);
    private static final int MAX_LINE = 2000;
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");
    private static final int MAX_HISTORY = 100;

    private final SshConsole.Console console;
    private final String source;
    private final String single;
    private final List<String> history = new ArrayList<>();
    private InputStream in;
    private OutputStream out;
    private ExitCallback exit;
    private boolean terminal;
    private String current;
    private Thread worker;

    /** What a line did: the text for the caller and whether the session ends. */
    record Reply(String text, boolean end) {}

    /** {@code single} is the command of {@code ssh host command}, null for a shell. */
    SshShell(SshConsole.Console console, String source, String single) {
        this.console = console;
        this.source = source;
        this.single = single;
    }

    @Override
    public void setInputStream(InputStream in) {
        this.in = in;
    }

    @Override
    public void setOutputStream(OutputStream out) {
        this.out = out;
    }

    @Override
    public void setErrorStream(OutputStream err) {
        // errors are part of the reply text
    }

    @Override
    public void setExitCallback(ExitCallback callback) {
        this.exit = callback;
    }

    @Override
    public void start(ChannelSession channel, Environment environment) {
        terminal = environment.getEnv().containsKey("TERM");
        worker = Thread.ofVirtual().name("plcdock-ssh").start(this);
    }

    @Override
    public void destroy(ChannelSession channel) {
        if (worker != null) {
            worker.interrupt();
        }
    }

    @Override
    public void run() {
        int status = 0;
        ActivityLog.SOURCE.set(source);
        try {
            if (single != null) {
                Reply reply = handle(single);
                write(reply.text().isEmpty() ? "" : reply.text() + "\n");
                status = failed(reply.text()) ? 1 : 0;
            } else if (terminal) {
                editLines();
            } else {
                readLines();
            }
        } catch (IOException disconnected) {
            LOG.debug("SSH session ended: {}", disconnected.getMessage());
        } catch (RuntimeException failure) {
            LOG.warn("SSH session failed", failure);
            status = 1;
        } finally {
            ActivityLog.SOURCE.remove();
            exit.onExit(status);
        }
    }

    private static boolean failed(String text) {
        return text.startsWith("ERROR");
    }

    /** What a line means. Blank lines do nothing. */
    Reply handle(String line) {
        if (line.length() > MAX_LINE) {
            return new Reply("ERROR line too long (at most " + MAX_LINE + " characters)", false);
        }
        // control characters, invisible formatting characters (zero-width, bidirectional) and line or paragraph
        // separators do not reach the commands, the log or the history
        String command = INVISIBLE.matcher(line).replaceAll(" ").strip();
        if (command.isEmpty()) {
            return new Reply("", false);
        }
        String lower = command.toLowerCase(Locale.ROOT);
        if (lower.equals("exit") || lower.equals("quit") || lower.equals("logout")) {
            return new Reply("", true);
        }
        if (lower.equals("use")) {
            return new Reply("Using " + name() + ". PLCs: " + String.join(", ", console.plcs()), false);
        }
        if (lower.startsWith("use ")) {
            String wanted = command.substring(4).strip();
            if (wanted.equalsIgnoreCase(AdapterRegistry.DEFAULT) || wanted.equals(console.defaultName())) {
                current = null;
            } else if (console.exists(wanted)) {
                current = wanted;
            } else {
                return new Reply("ERROR unknown PLC '" + wanted + "'. PLCs: " + String.join(", ", console.plcs()), false);
            }
            return new Reply("Using " + name(), false);
        }
        String target = current;
        String[] parts = command.split("\\s+", 2);
        if (parts.length == 2 && console.exists(parts[0])) {
            target = parts[0];
            command = parts[1];
        }
        return new Reply(console.run(target, command), false);
    }

    private String name() {
        return current == null ? console.defaultName() : current;
    }

    private String prompt() {
        return name() + "> ";
    }

    private void write(String text) throws IOException {
        out.write(text.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    /** Input from a pipe: one command per line, no prompt and no echo. */
    private void readLines() throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int next; (next = in.read()) >= 0;) {
            if (next == '\n') {
                if (submit(line.toString(StandardCharsets.UTF_8))) {
                    return;
                }
                line.reset();
            } else if (next != '\r' && line.size() <= MAX_LINE * 4) {
                line.write(next);
            }
        }
        if (line.size() > 0) {
            submit(line.toString(StandardCharsets.UTF_8));
        }
    }

    /** Runs a line and writes its reply; true when the session ends. */
    private boolean submit(String line) throws IOException {
        Reply reply = handle(line);
        if (!reply.text().isEmpty()) {
            write(reply.text() + "\n");
        }
        return reply.end();
    }

    /** A terminal: the server echoes, edits the line (backspace, Ctrl-U, Ctrl-C) and walks the history with the arrow keys. */
    private void editLines() throws IOException {
        write("PlcDock. Commands as in the web console; use <plc> selects a PLC, exit leaves.\n"
                + "PLCs: " + String.join(", ", console.plcs()) + "\n" + prompt());
        StringBuilder line = new StringBuilder();
        int position = history.size();
        boolean afterReturn = false;
        for (int next; (next = in.read()) >= 0;) {
            if (next == '\n' && afterReturn) {
                afterReturn = false;
                continue;
            }
            afterReturn = next == '\r';
            if (next == '\r' || next == '\n') {
                write("\n");
                String entered = line.toString();
                line.setLength(0);
                if (!entered.isBlank() && (history.isEmpty() || !history.get(history.size() - 1).equals(entered))) {
                    history.add(entered);
                    if (history.size() > MAX_HISTORY) {
                        history.remove(0);
                    }
                }
                position = history.size();
                if (submit(entered)) {
                    return;
                }
                write(prompt());
            } else if (next == 0x7f || next == 0x08) {
                if (!line.isEmpty()) {
                    line.setLength(line.length() - 1);
                    write("\b \b");
                }
            } else if (next == 0x15) {
                clear(line);
            } else if (next == 0x03) {
                line.setLength(0);
                write("^C\n" + prompt());
            } else if (next == 0x04) {
                if (line.isEmpty()) {
                    write("\n");
                    return;
                }
            } else if (next == 0x1b) {
                int second = in.read();
                int third = second == '[' ? in.read() : -1;
                if (third == 'A' && position > 0) {
                    position--;
                    replace(line, history.get(position));
                } else if (third == 'B') {
                    position = Math.min(position + 1, history.size());
                    replace(line, position == history.size() ? "" : history.get(position));
                }
                // other keys (cursor left and right, Home, End, Delete) are not supported and are ignored
                while (third >= '0' && third <= '9' || third == ';') {
                    third = in.read();
                }
            } else if (next >= 0x20 && next < 0x7f && line.length() < MAX_LINE) {
                line.append((char) next);
                write(String.valueOf((char) next));
            }
        }
    }

    private void clear(StringBuilder line) throws IOException {
        write("\b \b".repeat(line.length()));
        line.setLength(0);
    }

    private void replace(StringBuilder line, String text) throws IOException {
        clear(line);
        line.append(text);
        write(text);
    }
}
