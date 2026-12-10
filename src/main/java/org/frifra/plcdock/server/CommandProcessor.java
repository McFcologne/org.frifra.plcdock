package org.frifra.plcdock.server;

import jakarta.annotation.PreDestroy;
import org.frifra.plcdock.protocol.EasyProtocol;
import org.springframework.stereotype.Service;

import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

@Service
final class CommandProcessor {
    private static final String OK = "OK\r\n";
    private static final Pattern ARGUMENT = Pattern.compile("\"([^\"]*)\"|\\S+");
    private static final Map<String, Integer> DEVICE_COMMANDS = Map.ofEntries(
            Map.entry("start_program", 1), Map.entry("stop_program", 1),
            Map.entry("read_clock", 1), Map.entry("write_clock", 6), Map.entry("read_display", 1), Map.entry("read_info", 1), Map.entry("press_key", 2),
            Map.entry("read_operand", 3), Map.entry("read_object_value", 3), Map.entry("write_object_value", 5),
            Map.entry("read_channel_yeartimeswitch", 3), Map.entry("write_channel_yeartimeswitch", 9),
            Map.entry("read_channel_7daytimeswitch", 3), Map.entry("write_channel_7daytimeswitch", 9),
            Map.entry("unlock_device", 2), Map.entry("lock_device", 1));
    private static final List<String> COMMANDS = commands();
    private final AdapterRegistry registry;
    /** MC_ handles: each handle stands for one folder (COM port) of the registry. */
    private final Map<Integer, String> handles = new ConcurrentHashMap<>();
    private final AtomicInteger nextHandle = new AtomicInteger(1);
    private final ScheduledExecutorService pulses = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "plcdock-pulse");
        thread.setDaemon(true);
        return thread;
    });

    private final ActivityLog log;

    private final HealthMonitor health;

    private final MacroStore macroStore;
    private final MacroRunner macroRunner = new MacroRunner();
    /** Macros of one PLC run one after the other. */
    private final Map<String, Object> macroLocks = new ConcurrentHashMap<>();

    CommandProcessor(AdapterRegistry registry, ActivityLog log, HealthMonitor health, MacroStore macroStore) {
        this.macroStore = macroStore;
        this.health = health;
        this.registry = registry;
        this.log = log;
    }

    /** Pending pulse endings still run before the adapters are closed. */
    @PreDestroy
    void stop() throws InterruptedException {
        pulses.shutdown();
        pulses.awaitTermination(10, TimeUnit.SECONDS);
    }

    String execute(AdapterSession adapter, String line) {
        return execute(adapter, line, false);
    }

    /** Quiet calls (background health checks) are not written to the live log. */
    String execute(AdapterSession adapter, String line, boolean quiet) {
        var matcher = ARGUMENT.matcher(line);
        List<String> args = new ArrayList<>();
        while (matcher.find()) {
            args.add(matcher.group(1) == null ? matcher.group() : matcher.group(1));
        }
        if (args.isEmpty()) {
            return "";
        }
        return run(adapter, args.getFirst(), args.subList(1, args.size()), quiet);
    }

    String execute(AdapterSession adapter, String verb, List<String> args) {
        return run(adapter, verb, args, false);
    }

    private String run(AdapterSession adapter, String verb, List<String> args, boolean quiet) {
        String folder = adapter.folderName().isEmpty() ? "/" : "/" + adapter.folderName() + "/";
        if (!quiet) {
            log.add(folder, "cmd", describe(verb, args));
        }
        String result;
        try {
            result = dispatch(adapter, resolve(verb, COMMANDS), args);
        } catch (EasyProtocol.DeviceException failure) {
            result = "ERROR Device adverse response\r\nDevice error: " + failure.code();
        } catch (IOException | IllegalArgumentException failure) {
            result = "ERROR " + failure.getMessage();
        }
        if (!quiet) {
            log.add(folder, result.startsWith("ERROR") ? "err" : "ok", result.replace("\r\n", " | "));
        }
        return result;
    }

    private static String describe(String verb, List<String> args) {
        List<String> shown = new ArrayList<>(args);
        if (verb.toLowerCase(Locale.ROOT).endsWith("unlock_device") && !shown.isEmpty()) {
            shown.set(shown.size() - 1, "******");
        }
        return (verb + " " + String.join(" ", shown)).trim();
    }

    private String dispatch(AdapterSession adapter, String verb, List<String> args) throws IOException {
        return switch (verb) {
            case "help" -> String.join("\r\n", COMMANDS);
            case "quit" -> "Goodbye.";
            case "show" -> show(adapter, args);
            case "set" -> set(adapter, args);
            case "getlastsystemerror" -> OK + adapter.lastError();
            case "test_tcp" -> {
                adapter.open(0);
                String chain = adapter.detectCascade();
                yield OK + "TCP connected to " + adapter.endpoint()
                        + (chain.isEmpty() ? ""
                                : chain.startsWith("PlcDock") ? " (the adapter is " + chain + ", a cascade)"
                                : " (the adapter reports: " + chain + ")");
            }
            case "identify" -> OK + "EASY device " + adapter.identify();
            case "list_macros" -> OK + String.join("\r\n",
                    macroStore.list(adapter.name()).stream().map(macro -> macro.path("id").asText() + " (" + macro.path("name").asText() + ")").toList());
            case "run_macro" -> {
                require(args, 1);
                boolean dry = args.size() > 1 && args.getLast().equalsIgnoreCase("dry");
                yield macroText(runMacro(adapter, String.join(" ", dry ? args.subList(0, args.size() - 1) : args), dry));
            }
            case "getcurrent_baudrate" -> OK + adapter.baudRate();
            case "get_userwaitingtime" -> OK + adapter.waitingTime();
            case "set_userwaitingtime" -> OK + adapter.setWaitingTime(integer(args, 0));
            case "open_comport" -> {
                int alias = integer(args, 0);
                int baud = integer(args, 1);
                adapter.open(alias, baud);
                yield "OK OPEN_COMPORT COM" + alias + " " + baud;
            }
            case "open_ethernetport" -> {
                require(args, 4);
                adapter.open(args.get(0), integer(args, 1), integer(args, 2));
                yield "OK OPEN_ETHERNETPORT " + adapter.endpoint();
            }
            case "close_comport", "close_ethernetport" -> {
                adapter.close();
                yield "OK " + verb.toUpperCase(Locale.ROOT);
            }
            case "mc_closeall" -> {
                registry.closeAll();
                handles.clear();
                yield "OK MC_CLOSEALL";
            }
            case "mc_open_comport" -> {
                int alias = integer(args, 0);
                AdapterSession target = registry.list().stream().filter(info -> info.com() == alias)
                        .map(info -> registry.find(info.name())).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("COM port does not exist"));
                target.open(alias, integer(args, 1));
                yield "OK MC_OPEN_COMPORT\r\n" + handleOf(target);
            }
            case "mc_open_ethernetport" -> {
                require(args, 5);
                String host = args.get(1);
                int tcpPort = integer(args, 2);
                AdapterSession target = registry.list().stream()
                        .filter(info -> info.host().equalsIgnoreCase(host) && info.port() == tcpPort)
                        .map(info -> registry.find(info.name())).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("TCP port does not exist"));
                target.open(host, tcpPort, integer(args, 3));
                yield "OK MC_OPEN_ETHERNETPORT\r\n" + handleOf(target);
            }
            case "mc_close_comport", "mc_close_ethernetport" -> {
                int handle = integer(args, 0);
                handleAdapter(handle).close();
                handles.remove(handle);
                yield "OK " + verb.toUpperCase(Locale.ROOT) + (verb.equals("mc_close_comport") ? "\r\n" + handle : "");
            }
            case "mc_getcurrent_baudrate" -> OK + handleAdapter(integer(args, 0)).baudRate();
            case "mc_get_userwaitingtime" -> OK + handleAdapter(integer(args, 0)).waitingTime();
            case "mc_set_userwaitingtime" -> OK + handleAdapter(integer(args, 0)).setWaitingTime(integer(args, 1));
            default -> deviceOrHandle(adapter, verb, args);
        };
    }

    private String deviceOrHandle(AdapterSession adapter, String verb, List<String> args) throws IOException {
        boolean multiple = verb.startsWith("mc_");
        String operation = multiple ? verb.substring(3) : verb;
        Integer count = DEVICE_COMMANDS.get(operation);
        if (count == null) {
            return unsupported(verb);
        }
        require(args, count + (multiple ? 1 : 0));
        if (multiple) {
            return device(handleAdapter(integer(args, 0)), operation, args.subList(1, args.size()), true);
        }
        return device(adapter, operation, args, false);
    }

    List<EasyProtocol.ObjectSample> scanObject(AdapterSession adapter, int netId, int object) throws IOException {
        var samples = adapter.scanObject(netId, object);
        health.observed(adapter, netId, object, samples);
        return samples;
    }

    private String device(AdapterSession adapter, String operation, List<String> args, boolean multiple)
            throws IOException {
        int netId = integer(args, 0);
        String prefix = multiple ? "MC_" : "";
        switch (operation) {
            case "start_program" -> {
                adapter.startProgram(netId);
                return multiple ? "OK MC_START_PROGRAM" : "OK START_PROGRAM NET_ID=" + netId;
            }
            case "stop_program" -> {
                adapter.stopProgram(netId);
                return multiple ? "OK MC_STOP_PROGRAM" : "OK STOP_PROGRAM NET_ID=" + netId;
            }
            case "lock_device" -> {
                adapter.lockDevice(netId);
                return "OK " + prefix + "LOCK_DEVICE";
            }
            case "unlock_device" -> {
                require(args, 2);
                adapter.unlockDevice(netId, args.get(1));
                return "OK " + prefix + "UNLOCK_DEVICE";
            }
            case "read_clock" -> {
                EasyProtocol.Clock clock = adapter.readClock(netId);
                return OK + "%d %d %d %d %d".formatted(clock.year(), clock.month(), clock.day(),
                        clock.hour(), clock.minute());
            }
            case "press_key" -> {
                adapter.pressKey(netId, integer(args, 1));
                return "OK " + prefix + "PRESS_KEY";
            }
            case "read_info" -> {
                EasyProtocol.DeviceInfo info = adapter.readDeviceInfo(netId);
                return OK + info.version() + "|" + info.code() + "|" + info.data();
            }
            case "read_display" -> {
                EasyProtocol.DisplayImage display = adapter.readDisplay(netId);
                // columns|rows|blink|header:raw|all characters (a character may be a |, so the text comes last);
                // raw = the unchanged cell data as hex, the part after the colon is optional for readers
                return OK + display.columns() + "|" + display.rows() + "|" + (display.blink() ? 1 : 0) + "|"
                        + display.header() + ":" + display.raw() + "|" + String.join("", display.lines());
            }
            case "write_clock" -> {
                adapter.writeClock(netId, integer(args, 1), integer(args, 2), integer(args, 3), integer(args, 4),
                        integer(args, 5));
                return "OK " + prefix + "WRITE_CLOCK";
            }
            case "read_operand" -> {
                int type = integer(args, 1);
                int index = integer(args, 2);
                var sample = scanObject(adapter, netId, type).stream()
                        .filter(operand -> operand.index() == index).findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Operand index is not available: " + index));
                return OK + sample.value();
            }
            case "read_object_value" -> {
                int object = integer(args, 1), index = integer(args, 2);
                int value = adapter.readObjectValue(netId, object, index);
                health.observed(adapter, netId, object, index, value);
                return OK + value;
            }
            case "write_object_value" -> {
                return writeObjectValue(adapter, args);
            }
            case "read_channel_yeartimeswitch" -> {
                EasyProtocol.YearSwitch value = adapter.readYearTimeSwitch(netId, integer(args, 1), integer(args, 2));
                return OK + yearText(value);
            }
            case "write_channel_yeartimeswitch" -> {
                EasyProtocol.YearSwitch value = new EasyProtocol.YearSwitch(integer(args, 3), integer(args, 4),
                        integer(args, 5), integer(args, 6), integer(args, 7), integer(args, 8));
                adapter.writeYearTimeSwitch(netId, integer(args, 1), integer(args, 2), value);
                return OK + yearText(value);
            }
            case "read_channel_7daytimeswitch" -> {
                EasyProtocol.DaySwitch value = adapter.readDayTimeSwitch(netId, integer(args, 1), integer(args, 2));
                return OK + dayText(value);
            }
            case "write_channel_7daytimeswitch" -> {
                EasyProtocol.DaySwitch value = new EasyProtocol.DaySwitch(integer(args, 3), integer(args, 4),
                        integer(args, 5), integer(args, 6), integer(args, 7), integer(args, 8));
                adapter.writeDayTimeSwitch(netId, integer(args, 1), integer(args, 2), value);
                return OK + dayText(value);
            }
            default -> {
                return unsupported(prefix.toLowerCase(Locale.ROOT) + operation);
            }
        }
    }

    private static String yearText(EasyProtocol.YearSwitch value) {
        return "%d %d %d %d %d %d".formatted(value.onYear(), value.onMonth(), value.onDay(), value.offYear(),
                value.offMonth(), value.offDay());
    }

    private static String dayText(EasyProtocol.DaySwitch value) {
        return "%d %d %d %d %d %d".formatted(value.day1(), value.day2(), value.onHour(), value.onMinute(),
                value.offHour(), value.offMinute());
    }

    private int handleOf(AdapterSession adapter) {
        return handles.entrySet().stream().filter(entry -> entry.getValue().equals(adapter.name()))
                .map(Map.Entry::getKey).findFirst().orElseGet(() -> {
                    int handle = nextHandle.getAndIncrement();
                    handles.put(handle, adapter.name());
                    return handle;
                });
    }

    private AdapterSession handleAdapter(int handle) {
        String name = handles.get(handle);
        AdapterSession adapter = name == null ? null : registry.find(name);
        if (adapter == null) {
            throw new IllegalArgumentException("Handle invalid");
        }
        return adapter;
    }

    /**
     * Runs the macro of this PLC that is named {@code reference} (name or slug), or only reads and reports with
     * {@code dry}. Macros of one PLC run one at a time. Reads and writes use the same functions as the commands.
     */
    MacroRunner.Result runMacro(AdapterSession adapter, String reference, boolean dry) {
        JsonNode macro = macroStore.find(adapter.name(), reference);
        if (macro == null) {
            throw new IllegalArgumentException("Unknown macro: " + reference);
        }
        synchronized (macroLocks.computeIfAbsent(adapter.name(), key -> new Object())) {
            MacroRunner.Plc plc = new MacroRunner.Plc() {
                @Override
                public int read(int net, int object, int index) throws IOException {
                    // The same read as read_operand: the value of one operand (a bit of an input, output or marker image),
                    // not the raw image that read_object_value returns for these objects.
                    return (int) scanObject(adapter, net, object).stream()
                            .filter(operand -> operand.index() == index).findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("Operand index is not available: " + index))
                            .value();
                }

                @Override
                public void write(int net, int object, int index, int length, String data) throws IOException {
                    writeObjectValue(adapter, List.of(String.valueOf(net), String.valueOf(object),
                            String.valueOf(index), String.valueOf(length), data));
                }
            };
            return macroRunner.run(macro, plc, dry, Thread::sleep);
        }
    }

    /** As {@link #runMacro}, and the call and its outcome are written to the live log (for the REST API). */
    MacroRunner.Result runMacroLogged(AdapterSession adapter, String reference, boolean dry) {
        String folder = adapter.folderName().isEmpty() ? "/" : "/" + adapter.folderName() + "/";
        log.add(folder, "cmd", "run_macro " + reference + (dry ? " dry" : ""));
        try {
            MacroRunner.Result result = runMacro(adapter, reference, dry);
            log.add(folder, result.status().equals(MacroRunner.FAILED) ? "err" : "ok", macroText(result).replace("\r\n", " | "));
            return result;
        } catch (IllegalArgumentException failure) {
            log.add(folder, "err", "ERROR " + failure.getMessage());
            throw failure;
        }
    }

    private static String macroText(MacroRunner.Result result) {
        String head = switch (result.status()) {
            case MacroRunner.DONE -> "OK " + result.message();
            case MacroRunner.SKIPPED -> "OK SKIPPED " + result.message();
            default -> "ERROR " + result.message();
        };
        return result.steps().isEmpty() ? head : head + "\r\n" + String.join("\r\n", result.steps());
    }

    /**
     * WRITE_OBJECT_VALUE NetId Obj Index Length Data, or Data1|Data2|Ms for a pulse: Data1 is written at once,
     * Data2 follows after Ms milliseconds without blocking the caller.
     */
    private String writeObjectValue(AdapterSession adapter, List<String> args) throws IOException {
        int netId = integer(args, 0);
        int object = integer(args, 1);
        int index = integer(args, 2);
        int length = integer(args, 3);
        require(args, 5);
        String[] parts = args.get(4).split("\\|", -1);
        if (parts.length == 3) {
            int first = byteValue(parts[0]);
            int second = byteValue(parts[1]);
            int millis = Integer.parseInt(parts[2].strip());
            if (millis < 0) {
                throw new IllegalArgumentException("Invalid milliseconds: " + parts[2]);
            }
            adapter.writeObjectValue(netId, object, index, length, first);
            health.switched(adapter, netId, object, index, first, millis);
            pulses.schedule(() -> {
                try {
                    adapter.writeObjectValue(netId, object, index, length, second);
                    health.switched(adapter, netId, object, index, second, 0);
                    log.add(adapter.folderName().isEmpty() ? "/" : "/" + adapter.folderName() + "/", "ok",
                            "Pulse end written: " + second);
                } catch (IOException | IllegalArgumentException failure) {
                    System.getLogger(CommandProcessor.class.getName()).log(System.Logger.Level.WARNING,
                            "Pulse end failed for " + adapter.name() + ": " + failure.getMessage());
                    log.add(adapter.folderName().isEmpty() ? "/" : "/" + adapter.folderName() + "/", "err",
                            "Pulse end failed: " + failure.getMessage());
                }
            }, millis, TimeUnit.MILLISECONDS);
            return "OK PULSE %d->%d (%dms) async".formatted(first, second, millis);
        }
        if (parts.length != 1) {
            throw new IllegalArgumentException("Data must be one value or Data1|Data2|Ms");
        }
        int value = byteValue(parts[0]);
        String written = OK + adapter.writeObjectValue(netId, object, index, length, value);
        health.switched(adapter, netId, object, index, value, 0);
        return written;
    }

    private static int byteValue(String text) {
        int value = Integer.parseInt(text.strip());
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException("Invalid data: " + text);
        }
        return value;
    }

    private String show(AdapterSession adapter, List<String> args) {
        require(args, 1);
        return switch (resolve(args.getFirst(), List.of("server", "configuration", "tasks", "connections"))) {
            case "server" -> "PlcDock (Spring Boot)\r\n" + adapter.status();
            case "configuration" -> args.size() > 1 && args.get(1).equalsIgnoreCase("com_idle_timeout")
                    ? "com_idle_timeout=" + adapter.idleTimeoutSeconds()
                    : "Adapter=" + adapter.endpoint() + "\r\nWaitingTime=" + adapter.waitingTime()
                      + "\r\ncom_idle_timeout=" + adapter.idleTimeoutSeconds();
            case "tasks" -> "No scheduled tasks";
            default -> registry.connections();
        };
    }

    private String set(AdapterSession adapter, List<String> args) {
        require(args, 2);
        resolve(args.getFirst(), List.of("configuration"));
        if (args.get(1).equalsIgnoreCase("waitingtime")) {
            return execute(adapter, "set_userwaitingtime", args.subList(2, args.size()));
        }
        String[] setting = String.join(" ", args.subList(1, args.size())).split("=", 2);
        if (setting.length == 2 && setting[0].strip().equalsIgnoreCase("com_idle_timeout")) {
            int seconds = Integer.parseInt(setting[1].strip());
            adapter.setIdleTimeoutSeconds(seconds);
            return "OK com_idle_timeout=" + seconds;
        }
        return unsupported("set configuration " + args.get(1));
    }

    private static String unsupported(String operation) {
        return "ERROR Operation not implemented: " + operation;
    }

    private static int integer(List<String> args, int index) {
        require(args, index + 1);
        return Integer.parseInt(args.get(index));
    }

    private static void require(List<String> args, int count) {
        if (args.size() < count) {
            throw new IllegalArgumentException("Expected at least " + count + " argument(s)");
        }
    }

    private static String resolve(String text, List<String> candidates) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (candidates.contains(lower)) {
            return lower;
        }
        List<String> matches = candidates.stream().filter(command -> command.startsWith(lower)).toList();
        if (matches.size() == 1) {
            return matches.getFirst();
        }
        if (matches.isEmpty()) {
            throw new IllegalArgumentException("Unknown command: '" + text + "'. Type HELP for a list.");
        }
        throw new IllegalArgumentException("Ambiguous command '" + text + "': matches "
                + String.join(", ", matches));
    }

    private static List<String> commands() {
        List<String> connection = Arrays.asList("open_comport", "close_comport", "getcurrent_baudrate",
                "set_userwaitingtime", "get_userwaitingtime", "open_ethernetport", "close_ethernetport");
        List<String> commands = new ArrayList<>(connection);
        commands.addAll(DEVICE_COMMANDS.keySet());
        commands.addAll(List.copyOf(commands).stream().map(name -> "mc_" + name).toList());
        commands.addAll(List.of("mc_closeall", "getlastsystemerror", "show", "set", "help", "quit", "identify", "test_tcp",
                "run_macro", "list_macros"));
        return commands.stream().sorted().toList();
    }
}
