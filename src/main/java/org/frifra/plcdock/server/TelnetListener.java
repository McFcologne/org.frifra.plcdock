package org.frifra.plcdock.server;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Component
final class TelnetListener {
    private final int port;
    private final CommandProcessor commands;
    private final AdapterRegistry registry;
    private final Set<Socket> clients = ConcurrentHashMap.newKeySet();
    private ServerSocket listener;

    TelnetListener(@Value("${plcdock.telnet-port}") int port, CommandProcessor commands,
                   AdapterRegistry registry) {
        this.port = port;
        this.commands = commands;
        this.registry = registry;
    }

    @PostConstruct
    void start() throws IOException {
        if (port != 0) {
            listener = new ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"));
            Thread.ofVirtual().name("plcdock-telnet").start(this::accept);
        }
    }

    private void accept() {
        while (!listener.isClosed()) {
            try {
                Socket client = listener.accept();
                synchronized (clients) {
                    if (listener.isClosed() || clients.size() >= 16) {
                        client.close();
                    } else {
                        clients.add(client);
                        Thread.ofVirtual().start(() -> serve(client));
                    }
                }
            } catch (IOException failure) {
                if (!listener.isClosed()) {
                    System.getLogger(getClass().getName()).log(System.Logger.Level.WARNING,
                            "Telnet listener stopped", failure);
                    closeQuietly(listener);
                }
            }
        }
    }

    private void serve(Socket client) {
        try (client;
             var input = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
             var output = new BufferedWriter(new OutputStreamWriter(client.getOutputStream(), StandardCharsets.US_ASCII))) {
            client.setSoTimeout(120_000);
            ActivityLog.SOURCE.set(client.getInetAddress().getHostAddress() + " (telnet)");
            output.write("PlcDock\r\n> ");
            output.flush();
            for (String line; (line = input.readLine()) != null;) {
                String command = line.strip();
                if (command.equalsIgnoreCase("quit") || command.equalsIgnoreCase("exit")) {
                    return;
                }
                if (!command.isEmpty()) {
                    // "cellar show server": a first word that names a PLC sends the rest of the line to that PLC
                    AdapterSession target = registry.find(AdapterRegistry.DEFAULT);
                    String[] parts = command.split("\\s+", 2);
                    AdapterSession named = parts.length == 2 ? registry.find(parts[0]) : null;
                    if (named != null) {
                        target = named;
                        command = parts[1];
                    }
                    output.write(commands.execute(target, command) + "\r\n");
                }
                output.write("> ");
                output.flush();
            }
        } catch (IOException failure) {
            System.getLogger(getClass().getName()).log(System.Logger.Level.DEBUG,
                    "Telnet client disconnected", failure);
        } finally {
            clients.remove(client);
        }
    }

    @PreDestroy
    void stop() {
        if (listener != null) {
            synchronized (clients) {
                closeQuietly(listener);
                clients.forEach(TelnetListener::closeQuietly);
            }
        }
    }

    private static void closeQuietly(AutoCloseable connection) {
        try {
            connection.close();
        } catch (Exception failure) {
            System.getLogger(TelnetListener.class.getName()).log(System.Logger.Level.DEBUG,
                    "Failed to close Telnet connection", failure);
        }
    }
}
