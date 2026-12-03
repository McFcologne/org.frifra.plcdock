# Protocol validation and evidence

PlcDock is an independent implementation of the controller's serial protocol.
This document records how protocol behaviour is established and how it is kept
reproducible without distributing vendor binaries, project files, screenshots,
or raw traffic captures.

## Scope and provenance

The implementation is based on observable behaviour at the serial interface:

- requests and replies exchanged between a client and a controller that the
  tester is entitled to use;
- controlled hardware observations; and
- publicly documented, exposed interfaces where applicable.

The device catalogue, model families and documented product features have a
separate source: publicly available manufacturer documentation. Numeric device
code-to-model pairs are additionally present as data fields in publicly
published example projects: the code and the readable model name occur together
in the same device record. A serial capture establishes only the observed
request/reply behaviour; it is not used to infer or claim undocumented device
features.

The repository does not contain a vendor DLL, vendor source code or raw
captures. The tracked capture-probe mechanism
is the documented collection path: a tester supplies a DLL they may use, the
probe invokes only its documented or exposed functions, and the capture
endpoint records the resulting serial traffic. PlcDock neither needs nor ships
that DLL. The resulting wire-level observation may be reduced to independent
regression tests, but no implementation material is imported into this project.

Raw recordings are local primary evidence of the observed serial exchange.
They can contain credentials, addresses, project contents and other private
data, so they belong in the ignored local `capture/` directory and are not
shipped with a release. A release carries the reduced, reproducible regression
test and its evidence boundary instead.

## Evidence model

| Evidence | What it establishes | May be committed? |
| --- | --- | --- |
| Hardware capture | A real client/controller exchange occurred | Keep locally; publish only a reduced, non-sensitive regression test |
| Capture probe | Reproducibly invokes an entitled test client's exposed functions and records its serial exchange | Yes — the mechanism and its tests are tracked; the DLL and recordings are not |
| Reviewed replay | A minimal, non-sensitive transcript still drives the implementation as expected | Yes, as a source test |
| Mock/adapter test | Frame construction, error handling and state-machine behaviour | Yes |
| Public manufacturer documentation | Device catalogue, model families and documented features | Yes, by link and attribution |
| Public example projects | Numeric device-code-to-model pairs | Yes, as documented observations; do not redistribute a sample unless its terms allow it |

A mock proves that PlcDock's components agree with the specified exchange; it
does **not** prove the behaviour of a physical controller. Hardware observations
are therefore represented in tracked tests as narrowly as possible, with each
test naming its evidence boundary.

## Tracked regression evidence

The following tests are versioned with the source and form the public,
reproducible proof set. They are intentionally separate from ignored captures.

| Area | Tracked tests | Coverage boundary |
| --- | --- | --- |
| Frame integrity and basic requests | `EasyProtocolTest` | CRC, identification, clock read, malformed/garbage replies |
| Transport | `Rfc2217TransportTest`, `AdapterSessionTest` | RFC 2217 negotiation, raw-TCP fallback and wire tap reporting |
| Device variants | `ProtocolVariantsTest` | Address range and variant-dependent read/switch paths against the fake adapter |
| Display protocol | `DisplayReadTest`, `DisplayLayoutsTest` | Byte replay of the recorded display exchange plus layout and key-code handling; only its minimal assertions are tracked |
| Capture boundary | `CaptureEndpointTest` | Relay behaviour, direction/origin separation, access control, capture lifecycle and simulated responses |
| Capture probe | `CaptureEndpointTest` | Configuration and packaging of the user-supplied-DLL probe; it records exposed-function traffic but contains neither the DLL nor a raw recording |
| Controller model | `MockModelTest` | Explicitly simulated relay, marker and image behaviour — not a claim about hardware |

Run the suite with:

```sh
mvn -B verify
```

## Recording a new observation

1. Use a controller and client installation that the tester may use.
2. Record the serial-over-TCP exchange with the capture endpoint,
   `tools/wire-proxy.cjs`, or the capture probe. The probe invokes only exposed
   functions of a DLL supplied by the tester; the detailed live-view procedure
   is in [`TESTPLAN-LIVE-CAPTURE.md`](../development/TESTPLAN-LIVE-CAPTURE.md).
3. Record the test objective, controller family, transport, request, reply and
   the expected externally visible result. Do not put credentials, project
   data, personal addresses or a raw recording in Git.
4. Reduce the observation to a test that proves only the needed invariant.
   Label it as hardware replay, mock, or public documentation. A simulated
   response must remain labelled simulated.
5. Run `mvn -B verify` and add the new regression test with the protocol change.

## Release gate

Before claiming support for a protocol operation, the repository must contain
at least one of: a test-backed hardware replay, a controlled real-device test
record, or a public technical reference. The supported-operation table in the
README must state the evidence boundary. Private captures are useful working
material, but are neither required nor included in an open-source release.
