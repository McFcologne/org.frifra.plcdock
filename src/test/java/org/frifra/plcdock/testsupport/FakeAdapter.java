package org.frifra.plcdock.testsupport;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.frifra.plcdock.server.MockPlc;

/**
 * A serial-to-Ethernet adapter with a simulated EASY controller behind it, for tests without hardware: a listening
 * socket around {@link MockPlc}. RAW forwards frames directly; RFC2217 additionally speaks the Telnet COM Port
 * option; ECHO answers every chunk with "ADAPTER:" plus the received bytes.
 */
public final class FakeAdapter implements AutoCloseable {
    public enum Mode { RAW, RFC2217, ECHO }

    private final ServerSocket server;
    private final MockPlc plc;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private final AtomicInteger connections = new AtomicInteger();

    public FakeAdapter(Mode mode) throws IOException {
        this.plc = new MockPlc(MockPlc.Mode.valueOf(mode.name()));
        this.server = new ServerSocket(0, 8, InetAddress.getLoopbackAddress());
        Thread.ofVirtual().name("fake-adapter").start(this::accept);
    }

    public int port() { return server.getLocalPort(); }
    public int connections() { return connections.get(); }
    public List<String> serialOptions() { return plc.serialOptions(); }
    public List<byte[]> receivedFrames() { return plc.receivedFrames(); }
    public byte[] markerImage() { return plc.markerImage(); }
    public void corruptNextResponse() { plc.corruptNextResponse(); }
    public void refuseComPort() { plc.refuseComPort(); }
    /** The answer to a PlcDock client's signature request, like a PlcDock capture endpoint gives. */
    public void signature(String value) { plc.signature(() -> value); }
    public void garbageBeforeResponse(byte... garbage) { plc.garbageBeforeResponse(garbage); }
    public void setClock(int hour, int minute, int day, int month, int year) { plc.setClock(hour, minute, day, month, year); }
    public void setDeviceCode(int code) { plc.setDeviceCode(code); }
    /** Another display than the 4 x 16 of the capture of 2026-12-01 (an assumption for the other sizes). */
    public void displaySize(int columns, int rows) { plc.displaySize(columns, rows); }

    public void screen(String name) { plc.screen(name); }

    public void tableDevice(int code, String family, String screen) { plc.tableDevice(code, family, screen); }
    /** The 0x3000 family: NET_ID 0 only, 7-byte clock (0x95), two marker bytes (0x86). */
    public void family3000(boolean value) { plc.family3000(value); }
    /** 16 (answers the marker size probe) or 12 bytes of marker image on the classic family. */
    public void markerSize(int bytes) { plc.markerSize(bytes); }
    /** A node behind the easyNet that answers the identification with error 6, like the oldest nodes. */
    public void oldNode(boolean value) { plc.oldNode(value); }

    private void accept() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                connections.incrementAndGet();
                clients.add(client);
                Thread.ofVirtual().start(() -> {
                    try (client) {
                        plc.serve(client);
                    } catch (IOException ended) {
                        // the client went away
                    } finally {
                        clients.remove(client);
                    }
                });
            } catch (IOException closed) {
                return;
            }
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket client : clients) client.close();
    }
}
