# Test plan: record how the vendor software shows live data

Goal: find out whether the original easySoft reads the elements one by one or uses a leaner protocol to show
the state of switches and inputs in real time, so PlcDock can get live data faster. The recording is evidence for the wire format only when it
comes from the vendor software talking to a real controller (`tools/analyze-capture.cjs --origin original-software`).

Rules for the night: **read only.** No write, transfer, start/stop, lock or clock change on the real PLC without the
explicit release of the person who owns it. Everything the vendor software offers for watching (online view, status
display, monitoring) is used; everything that changes the device is not.

## 1. Setup (real PLC, transparent forwarding)

The recording runs against the **real PLC**. The vendor software talks through the capture endpoint, which forwards
every byte unchanged to the real adapter and the PLC behind it (forward mode, not mock). Nothing is simulated.

1. PlcDock holds the real adapter (host, port, COM number and baud rate of the PLC as in normal operation).
2. Settings → Capture endpoint: switch on, mode **forward** (mock off) for that PLC, note its port (start port 100,
   one per PLC). Set the IP whitelist to the computer that runs the vendor software (empty = everyone).
3. On the Windows computer: the virtual COM port driver points to the PlcDock host and that port; the vendor software
   uses that COM port.
4. Keep the recording clean: switch Influx reporting off, do not open the console, the explorer or its live view
   during the recording, and do not run health checks (PlcDock's own requests would be interleaved with the vendor
   software's telegrams and pollute the recording).
5. Check the free disk space of the settings folder (live polling produces large logs; see section 3).
6. Write down the clock times of the Windows computer and of the PlcDock host (they may differ; the marks in
   section 2 use the Windows clock).

## 2. The recording (real PLC)

One recording per step (start a new recording or note the time at each step, so the steps can be told apart):

| Step | Action in the vendor software | What to look for |
| --- | --- | --- |
| A | Connect only, do nothing for 2 minutes | Which telegrams follow the connect on their own (keep-alive, status polling) |
| B | Open the online view / status display of one device | Telegrams per second, command and argument, size of the answers |
| C | Change nothing; let a physical input change (or ask somebody to switch one) | Does a change cause new traffic, or is it a constant poll? |
| D | Open the circuit diagram live view (power flow) | Does it read all operands, or one image per object type? |
| E | Open a function block / timer value display | Extra commands for block values |
| F | Disconnect, wait 30 s, connect again | Handshake, identification, initial reads |
| G | Leave the live view open for 30 minutes without interaction | Poll rate over time, slower or faster phases, error answers |

Optional with a second NET-ID station (easyNet): repeat B for the second station to see how stations are addressed.

Marks: before each step write down the Windows time and the step letter. Do not switch the PLC's own inputs more often
than once per minute, and keep a list of the times so changes can be matched to telegrams.

## 3. Volume and safety

- Expect the live view to poll several times per second. A 30 minute recording is a few hundred thousand lines; do not
  let step G run overnight.
- Recordings can contain passwords and project data. Keep them in the private capture folder, never in a commit.
- Stop the capture endpoint when finished, and remove the IP whitelist entry if it was only for this test.

## 4. Analysis (next morning)

1. `node tools/analyze-capture.cjs --origin original-software capture/<files>.log` lists the telegrams per mode,
   command and argument with response status and the CRC check.
2. Compare with what PlcDock sends today (`readObjectBytes`, `scanObject` in `EasyProtocol`): which commands appear in
   the vendor software that PlcDock never sends, and how many telegrams per refresh the vendor software needs.
3. Questions to answer:
   - Is there one telegram that returns a combined image of inputs, outputs and markers (and of what size)?
   - Is there a different protocol mode or command family for status?
   - Does the answer to a poll carry only changes, or the full image each time?
   - What is the poll rate, and does it adapt (faster after a change)?
4. Write the findings as a protocol note, mark every assumption as an assumption, and keep the recordings out of
   the tracked files.
5. Decide the next step: use the found command for the explorer live view and for the Influx reads (heartbeat plus
   change detection), and extend the mock mode so it answers the same command.

## 5. Pass criteria

- The recording shows the vendor software's live view traffic in steps B, C, D and G with correct CRCs.
- At least one input change (step C) can be matched to a telegram in the recording.
- No write telegram appears in the recording that was not intended (check by command code).
- The findings answer the questions in section 4.3 or state clearly which ones stay open.
