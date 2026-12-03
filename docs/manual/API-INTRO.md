## REST API reference

This chapter describes every call of the REST API under `/api/v1`. It is generated from the Swagger description of the API (`src/main/resources/static/openapi.yaml`), the same file that the **API** page of PlcDock shows, so both always agree. The API page can also send the calls from the browser.

**Address.** Each PLC lives below its own folder: `http://HOST:8083/FOLDER/api/v1/...`. The default PLC has no folder: `http://HOST:8083/api/v1/...`. The paths in this chapter are written relative to `/FOLDER/api/v1`. `GET /instances` lists all PLC instances with their folders. The calls below are the same for every PLC; the folder selects the PLC (and so the serial adapter) they talk to.

**NET-ID.** `{netId}` is the network node of the controller on the easyNet: `0` is the controller that is attached to the serial adapter directly, `1` to `8` are the stations of the easyNet. A single controller without easyNet answers as `0`.

**Sign-in.** When *Basic Auth for the API* is switched on (*Settings → Access*), every call needs HTTP Basic credentials of the API user or the administrator (`USER:PASSWORD` in the examples). Without the credentials the answer is 401; a call from an address that is not on the IP whitelist gets 403. Calls from the console and the explorer use the signed-in administrator session instead.

**Answers.** Every answer is a JSON object with the boolean `ok`. A successful call answers `{ "ok": true, "result": { ... } }`; the result is typed (numbers are numbers, unset values are `null`). A call without a value answers `{ "ok": true }`, and the calls marked as such below carry their data beside `ok` instead of in `result`. An error answers:

```
{ "ok": false, "error": "Device adverse response",
  "code": "DEVICE_ADVERSE_RESPONSE", "number": 2, "deviceError": 64 }
```

`code`, `number` and `deviceError` are only present when the device or a function block caused the error: `DEVICE_ADVERSE_RESPONSE` (number 2) is an error that the device reported itself, with its own error number in `deviceError`; `FB_NOT_EXIST` (12) and `FB_NO_CONSTANT_PARAMETER` (13) concern function blocks.

**Status codes.** `200` the call worked. `400` a parameter is missing or invalid, or the device answered with an error (the body tells which). `401` sign-in missing or wrong. `403` access denied. `404` unknown folder, path or resource. `502` the serial adapter or the device did not answer (calls that read a whole image). Reading is always safe; every `PUT`, `POST` and `DELETE` below that is not a pure connection call is a **write to the PLC**.

**Values and units.** Time switch days run from `0` (Sunday) to `6` (Saturday); a missing day, date or time is `null`. The year of the clock is the two-digit year the device holds. Objects are addressed by their object number and a 1-based index; the object numbers are those of the object selection of the PLC Explorer (for example `0` digital input I, `1` digital output Q, `4` marker M).

