# Contributing

By submitting a contribution, you confirm that you are entitled to contribute
it under the repository's Apache License 2.0 and that it does not contain proprietary
code, binary material, screenshots, manuals, customer data, credentials, or
personal data.

## Compatibility work

Interoperability contributions must be based on independently obtained facts:

- published standards or vendor documentation that may be cited;
- packet captures from hardware the contributor is entitled to use; or
- clean-room test observations recorded in a contribution.

Do not submit vendor code, copied source, extracted strings, addresses,
byte-for-byte traces from non-public software, installers, DLLs, or material
whose redistribution is not authorised. Do not use a vendor UI as a
pixel-for-pixel design specification.

## Fixtures and tests

Fixtures must be synthetic, minimal and reproducible. A fixture description
must state how it was created, confirm that it contains no customer program or
vendor sample, and use non-personal labels. Keep real PLC projects, captures,
exports and screenshots under an ignored local directory.

## Before opening a pull request

- Run the relevant tests and `git diff --check`.
- Update documentation without presenting an unconfirmed protocol inference as
  fact.
- Add or update the relevant third-party notice for every bundled asset or
  dependency.
- Do not add binary assets unless their provenance and redistribution license
  are recorded in `THIRD_PARTY_NOTICES.md`.
