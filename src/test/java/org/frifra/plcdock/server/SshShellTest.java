package org.frifra.plcdock.server;

import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SshShellTest {
    /** Two PLCs, keller and dach, besides the default one; every command is only noted. */
    private static final class Plcs implements SshConsole.Console {
        final List<String> calls = new ArrayList<>();
        private final Set<String> known = Set.of("keller", "dach");

        @Override
        public String run(String plc, String line) {
            calls.add((plc == null ? "-" : plc) + ":" + line);
            return line.equals("fail") ? "ERROR nope" : "OK " + line;
        }

        @Override
        public boolean exists(String plc) {
            return known.contains(plc);
        }

        @Override
        public String defaultName() {
            return "default";
        }

        @Override
        public List<String> plcs() {
            return List.of("dach", "default", "keller");
        }
    }

    private record Result(String output, int status) {}

    private static Result run(Plcs plcs, String single, boolean terminal, String input) throws Exception {
        SshShell shell = new SshShell(plcs, "10.0.0.5 (ssh admin)", single);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AtomicInteger status = new AtomicInteger(-1);
        CountDownLatch done = new CountDownLatch(1);
        shell.setInputStream(new ByteArrayInputStream(input.getBytes(StandardCharsets.ISO_8859_1)));
        shell.setOutputStream(out);
        shell.setExitCallback(new ExitCallback() {
            @Override
            public void onExit(int exitValue) {
                status.set(exitValue);
                done.countDown();
            }

            @Override
            public void onExit(int exitValue, String exitMessage) {
                onExit(exitValue);
            }

            @Override
            public void onExit(int exitValue, String exitMessage, boolean closeImmediately) {
                onExit(exitValue);
            }
        });
        Environment environment = mock(Environment.class);
        when(environment.getEnv()).thenReturn(terminal ? Map.of("TERM", "xterm") : Map.of());
        shell.start(null, environment);
        assertTrue(done.await(5, TimeUnit.SECONDS), "the session did not end");
        return new Result(out.toString(StandardCharsets.UTF_8), status.get());
    }

    @Test
    void useSelectsAPlcAndAPrefixSendsOneCommand() {
        Plcs plcs = new Plcs();
        SshShell shell = new SshShell(plcs, "x", null);
        assertEquals("Using keller", shell.handle("use keller").text());
        shell.handle("read_clock 0");
        shell.handle("dach read_clock 0");
        shell.handle("read_clock 1");
        assertEquals("Using default", shell.handle("use default").text());
        shell.handle("read_clock 2");
        assertEquals(List.of("keller:read_clock 0", "dach:read_clock 0", "keller:read_clock 1", "-:read_clock 2"), plcs.calls);
    }

    @Test
    void anUnknownPlcIsRefusedAndTheSelectionStays() {
        Plcs plcs = new Plcs();
        SshShell shell = new SshShell(plcs, "x", null);
        shell.handle("use keller");
        String reply = shell.handle("use cellar").text();
        assertTrue(reply.startsWith("ERROR unknown PLC 'cellar'"), reply);
        shell.handle("show server");
        assertEquals("keller:show server", plcs.calls.get(0));
    }

    @Test
    void blankLinesDoNothingAndExitEnds() {
        Plcs plcs = new Plcs();
        SshShell shell = new SshShell(plcs, "x", null);
        assertEquals(new SshShell.Reply("", false), shell.handle("   "));
        assertTrue(shell.handle("EXIT").end());
        assertTrue(shell.handle("quit").end());
        assertTrue(plcs.calls.isEmpty());
    }

    @Test
    void aSingleCommandReturnsItsResultAndStatus() throws Exception {
        Plcs plcs = new Plcs();
        Result ok = run(plcs, "keller show server", false, "");
        assertEquals("OK show server\r\n", ok.output());
        assertEquals(0, ok.status());
        assertEquals(List.of("keller:show server"), plcs.calls);
        assertEquals(1, run(plcs, "fail", false, "").status());
    }

    @Test
    void inputFromAPipeNeedsNoPromptAndNoEcho() throws Exception {
        Plcs plcs = new Plcs();
        Result result = run(plcs, null, false, "show server\nuse dach\nread_clock 0\nexit\nnever");
        assertEquals("OK show server\r\nUsing dach\r\nOK read_clock 0\r\n", result.output());
        assertEquals(List.of("-:show server", "dach:read_clock 0"), plcs.calls);
    }

    @Test
    void inputFromAPipeIsReadAsUtf8() throws Exception {
        Plcs plcs = new Plcs();
        // the bytes of "Grüße" in UTF-8, handed over as Latin-1 characters
        run(plcs, null, false, "show Gr\u00c3\u00bc\u00c3\u009fe\n");
        assertEquals(List.of("-:show Grüße"), plcs.calls);
    }

    @Test
    void controlCharactersDoNotReachTheCommandsAndALongLineIsRefused() {
        Plcs plcs = new Plcs();
        SshShell shell = new SshShell(plcs, "x", null);
        shell.handle("show\u001b[31m server\u0007");
        assertEquals(List.of("-:show [31m server"), plcs.calls);
        shell.handle("show\u0085a\u009bb\u2028c\u202ed\u200be\ufeff");
        assertEquals("-:show a b c d e", plcs.calls.get(1));
        String refused = shell.handle("x".repeat(2001)).text();
        assertTrue(refused.startsWith("ERROR line too long"), refused);
        assertEquals(2, plcs.calls.size());
    }

    @Test
    void aTerminalEchoesAndEditsTheLine() throws Exception {
        Plcs plcs = new Plcs();
        // "shw", backspace, "ow server", enter, a line that Ctrl-U clears, then Ctrl-D on an empty line
        Result result = run(plcs, null, true, "shw\u007fow server\rwrong\u0015help\r\u0004");
        assertEquals(List.of("-:show server", "-:help"), plcs.calls);
        assertTrue(result.output().startsWith("PlcDock."), result.output());
        // the terminal gets "shw", the erase sequence and the rest, and the line that Ctrl-U cleared is erased again
        assertTrue(result.output().contains("default> shw\b \bow server\r\nOK show server\r\ndefault> "), result.output());
        assertTrue(result.output().contains("wrong" + "\b \b".repeat(5) + "help\r\nOK help\r\n"), result.output());
        assertEquals(0, result.status());
    }

    @Test
    void theArrowKeysWalkTheHistoryAndCtrlCDropsALine() throws Exception {
        Plcs plcs = new Plcs();
        Result result = run(plcs, null, true,
                "first\rsecond\r\u001b[A\u001b[A\r\u001b[B\u001b[B\rdropped\u0003exit\r");
        // up, up: "first"; down, down: back to the empty line, so the enter runs nothing
        assertEquals(List.of("-:first", "-:second", "-:first"), plcs.calls);
        assertTrue(result.output().contains("^C"), result.output());
        assertFalse(result.output().contains("OK dropped"), result.output());
    }

    @Test
    void aReturnFollowedByANewlineCountsOnce() throws Exception {
        Plcs plcs = new Plcs();
        run(plcs, null, true, "help\r\nexit\r\n");
        assertEquals(List.of("-:help"), plcs.calls);
    }
}
