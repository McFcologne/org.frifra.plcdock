# easySoft project file format (`.e60`)

These notes describe the layout observed in local easySoft projects and public Eaton application samples. The validation scope is recorded with each structure. The PLC Explorer reads the comment table in `parseProject()` in `src/main/resources/static/js/console.js`. The `tools/e60dump.py` diagnostic still dumps the circuit grid and its inline text.

The original files in `local-data/e60/` and the screenshots and project-specific evidence in `docs/e60/` are local and Git-ignored.

## What an E60 file is

easySoft is Eaton's Windows programming software for the EASY controllers. An `.e60` file is its project file. One file holds a whole project: the project information, up to eight stations (NET-ID 1 to 8, or one standalone device with NET-ID 0), the circuit diagram of every station, the parameters of its function blocks, the names of its operands, the comments on its rungs and the settings of the serial protocol block. The file is binary, a serialized MFC `CArchive` stream with little-endian numbers and UTF-16 strings.

The format is not published. This chapter records what has been observed in real project files and what has been reproduced by writing files that easySoft accepts. It is not a vendor specification. It exists so that PlcDock can show a project (PLC Explorer), take the operand names from it and write changed projects (E60 Editor) without the vendor's software.

Conventions: offsets are zero-based byte offsets, numbers are little-endian, a *word* is a 32-bit value, and a *CString* is a string in the form described under "Container and strings". "Observed" means seen in saved files; "confirmed" means reproduced by a controlled change in easySoft.

## Method and evidence

Every structure described here is backed by saved project files. The method is black-box observation:

- Start from an empty project and change one thing per save (add a station, add a rung, enter a text), then compare the files byte by byte. The generated files in [`examples/e60/`](../../examples/e60/README.md) record these steps and can be regenerated.
- Compare the saved file with the printout and the on-screen view of the same project in easySoft.
- Take device names and codes from public manuals and public application samples.
- The class tags of the MFC `CArchive` and the `$EASY_PROJEKTINFO_*` markers are stored as plain text in every project file. A file only opens in easySoft if a writer reproduces them and the fixed structure around them.

The structures were derived in this order, each step checked against the previous ones:

1. **Container and strings.** The plain-text class tags and `$EASY_PROJEKTINFO_*` markers identify the archive; the string forms follow the MFC serialization rules.
2. **Device records.** Saved projects with different device types and NET-IDs were compared with each other and with public samples; the model name, the device code, the NET-ID and the name buffer were located this way.
3. **Circuit grid.** The circuits of saved projects were compared with the easySoft printout and screen view of the same project; cell size, row and column layout and the meaning of the cell words followed from this.
4. **Slot table, comments and annotations.** Stations were added and removed one at a time, texts were entered one at a time, and the files were compared; the slot table, the comment table and the annotation lists were located this way.
5. **Parameter lists.** One function block parameter was changed per save, so that only its bytes changed; record sizes follow from the distances between the lists.
6. **Writing.** A writer that applies the findings was checked by opening its files in easySoft, saving them again and comparing the result. A file that easySoft rejects ("unexpected file format") shows a wrong assumption; this was used to find the rules for the last cell of a grid and for the record sizes.

For the serial protocol (program transfer), the evidence will be wire captures: the capture endpoint of PlcDock or `tools/wire-proxy.cjs` records the traffic between the vendor software and a controller, and `tools/analyze-capture.cjs` lists the telegrams, checks every CRC and states the origin of each log. Only logs of the vendor software or of PlcDock's client talking to a real controller count as evidence. A log of PlcDock against a simulated adapter only shows that PlcDock agrees with itself. No program transfer capture exists yet, so the transfer is not documented here.

A statement enters this document only when a file or a printout reproduces it. Anything else is listed under "Open questions". The file format is documented for interoperability: so that projects can be viewed and written without the vendor's Windows software.

## Container and strings

The samples use an MFC `CArchive` with class tags `CEasysoftEASInfo` and `CProjektUserInfo`. The project information section begins at `$EASY_PROJEKTINFO_START` and ends at `$EASY_PROJEKTINFO_ENDE`. It includes fields such as project name, author, device type, date and description.

Unicode strings start with `FF FE FF`. The short form uses one length byte and UTF-16LE text. A length byte of `FF` introduces a 16-bit length. A 16-bit length of `FFFF` introduces a 32-bit length. Lengths count UTF-16 code units. The short form occurs in the samples. The longer forms are defined by MFC. [MFC string serialization](https://raw.githubusercontent.com/pixelspark/corespark/master/Libraries/atlmfc/src/mfc/arccore.cpp)

## Device records and NET-IDs

After the circuit grids and before the comment table, the samples contain records with a model name stored as a Unicode `CString`. In the detailed local examples, successive model-string tags were 939 bytes apart. The numeric device code is the unsigned little-endian 32-bit value immediately before the tag. The offsets below start at the first byte after the model string payload.

| Offset | Observed data |
| --- | --- |
| `+52` | Values 0 and 1 in local standalone saves, and 1 in local networked examples. Value 17 occurs in a public sample. |
| `+72` | Value 0 in local standalone saves and 1 in local networked examples. Some public samples carry 1 with stored NET-ID 0 or carry 0 for both of their programmed network nodes. |
| `+88` | 32-byte device name |
| `+134` | Stored NET-ID as an unsigned little-endian 32-bit integer |

The earlier standalone save contains two records with stored IDs 1 and 2. Only the first grid contains a program. The later standalone save has one record with NET-ID 0 and one grid. The values at `+134` in the networked examples match the IDs shown in easySoft, including a nonconsecutive ID. The exact meaning and width of the field at `+72` and the role of the second record in the older standalone layout remain open.

The 32 bytes at `+88` carry the device name as fixed-width UTF-16LE text with NUL padding when the name is shorter than 16 code units. The device table uses the observed easy800 record layout and stores recognized names and models per connection. A device record can be listed even when its NET-ID has no marker comments. When the field at `+72` is zero, the importer checks for a matching grid with a program before accepting a secondary device. The earlier save is displayed under NET-ID 1 and the later save under NET-ID 0.

For communication, an address of 0 targets the directly attached controller regardless of its configured NET-ID. Configured easyNet stations use NET-IDs 1 through 8. Keep the communication address separate from the value stored in the device record. [Eaton direct addressing, p. 28](https://es-assets.eaton.com/DOCUMENTATION/AWB_MANUALS/MN05013011Z_EN.pdf) · [Eaton easy800 station list, pp. 92–93](https://www.eaton.com/content/dam/eaton/technicaldocumentation/mn/MN04902001Z_EN.pdf)

## Comment table

The detailed local examples contain a table near the end. Its entry count follows the byte sequence `FF FF FF FF FF FF FF 00 00 00 00 02 00 00 00`. The meaning of that prefix is open. The importer uses it to locate a candidate, then validates the full entry sequence and the following `CString` and six trailer bytes. All integers below are little-endian.

| Field | Size | Verified layout |
| --- | --- | --- |
| Count | 2 bytes | Number of entries, including empty comments |
| Station selector | 2 bytes per entry | For local marker comments in the networked samples, selector equals NetId minus 1 |
| Operand code | 2 bytes per entry | For a bit marker M, `(number << 9) \| 0x06` |
| Comment | Variable per entry | Unicode `CString`, possibly empty |

For example, `01 00 06 0E FF FE FF 04 54 00 65 00 73 00 74 00` decodes to selector 1, M07 and the text `Test`. Comparing the two networked saves as sets of entries with multiplicity gives exactly one change. This entry's text goes from empty to `Test`. The corresponding edit in easySoft was made on NetId 2.

For the older standalone sample, selector 0 matches the stored device value 1. In the networked samples, selectors 0, 1 and 7 map to the stored NET-IDs 1, 2 and 8. The importer uses `selector + 1` by default. When it recognizes a single standalone device with stored NET-ID 0, it assigns the selector 0 comments to NET-ID 0.

The importer requires all nine low bits of the operand code to equal `0x06` for a bit marker. Entries such as `0x0306` have an additional bit set and carry different texts from `0x0206`. Their meaning is open.

The importer saves the names for all NetIds automatically when a file is selected. The names are stored per connection as `NetId.object.index`. The importer maps comment codes 1 and 3 to basic inputs (object 0) and outputs (object 1), code 6 to bit markers (object 4), and codes 155 and 156 to NET send and receive bits (objects 12 and 11). For NET comments, the selector high byte is the partner NetId and the low byte selects the local device. The stored index is `(partner - 1) * 32 + operand number`. Other operand codes need additional evidence. Imports update matching names and preserve other stored entries. The Read values button in each device row queries that NET-ID for its stored marker indexes. A row for NET-ID 0 reads the directly attached device. The values are displayed live. Empty comments and conflicting duplicate labels for the same NetId and marker are skipped.

## Circuit grid

Each circuit cell starts with a Unicode `CString` followed by 11 little-endian 32-bit words. An empty string gives a 48-byte record. Each uninterrupted grid chain in the samples has 2827 records. The earlier standalone save contains two device records and two grids. The second grid is empty. The later standalone save has one device record and one grid. A networked save can also contain an empty grid in an occupied slot.

In the sampled operand records the string is empty and zero-based word 7 identifies the operand type. Word 8 holds the number and word 6 holds the partner NetId for RN or SN. The known grid types include 1 (I), 3 (Q), 6 (M), 144 (D), 155 (SN) and 156 (RN). Other types need additional evidence.

The records group in rows of ten slots in the samples. An operand's inline text can appear in the next record, as confirmed by the controlled M07 edit. Its presence and value depend on the save. The test save shows text from NetId 2 in a grid chain associated with NetId 1, while the comment table preserves both devices' distinct names. The importer uses the table for the device and comment.

### Function block registry

Behind the displayed circuit rows, easySoft keeps a registry of the function blocks in use. It sits in the cells of grid row 257 (zero-based cell index 10 × 257 − 1 + column). Cell k (columns 1 to 9, continuing in row 258 when more entries exist) holds the running number k − 1 in word 0 (absent in the first cell) and, if an entry k exists, the block class in word 7 and the instance number in word 8; the cell behind the last entry holds only the running number. The block class is the lowest operand type code of the block minus one: timing relay 82, arithmetic 20, comparator 35, analog comparator 157, operating hours counter 149, PT1 filter 178, weekday switch 141, year switch 139, text display 143, in the order in which the blocks first occur in the circuit. Every grid cell that holds a coil or contact of a block carries the 1-based registry number in word 0 of the cell behind it (the text cell). A file that holds blocks without a registry entry opens in easySoft, but easySoft adds the entries and asks whether to save when the file is closed, although nothing was changed. The checked files that easySoft had saved after an edit contain the registry. A file that carries the registry for all its blocks closes without that question, confirmed with a file in which the registry was written by hand. When easySoft saves a file, it also fills the inline text of every operand cell from the comment table, so cells that were written without inline text come back with it; the files then differ from the originals by these texts and by the per-save fields.

Test series "block removal" (easySoft 6.30 Pro, printouts of copies of two larger projects; timing relay, counter relay, text display, comparator and boolean operation): when all cells of a block are removed from the circuit and the registry entry stays, the block disappears from the circuit and from the operand index, but easySoft still prints its parameters. When the registry entry is removed as well (the later entries move up by one place and the registry numbers in the cells behind the circuit cells of the later blocks decrease by one), the block also disappears from the parameter print and from the cross-references of the operands it used; the other blocks keep their own parameters and texts, and the other stations print unchanged. The parameter record and the operand name of the block stay in the file in both cases. easySoft opens both variants without a message and closes them without asking whether to save.

Test series "timing relay": a timing relay in its default mode was added to copies of project files in several variants: a one-device easy800 project (coil only; coil and contact; two relays), the same with two easy800 devices in a network (two relays in the first device, one in the second) and one-device easy500 and easy700 projects with two relays. The new cells carry the operand types of the relay. In easy800 devices the coil is `T..EN` and the contact `T..Q1`, and the relay is appended to the block registry behind the existing entries. In easy500 and easy700 devices coil and contact share one type and there is no registry. Every relay gets a default parameter record in the list of its device (in a network each device has its own list) and an empty name table entry. easySoft opens all files without a message, prints each relay with its default parameters (on-delayed, time 0), lists the cross references, assigns each relay to its own device and closes the files without asking whether to save. After saving the one-device easy800 file again, easySoft keeps the blocks, the parameters and the registry as written and only rewrites the name table and a counter byte of the parameter records.

Test series "timing relay in easy600" (model `EASY 618-AC-RC`, easySoft 6.30 Pro; an empty project and copies with one relay, with two relays and with a relay coil): the diagram uses seven columns, with the coil in G. Coil and contact of a timing relay share the raw grid type 8 (not 294 as in easy500 and easy700 files); the coil has the coil function 5, the contact the function 0. There is no block registry. The relay is printed as on-delayed with time 0. The file gets one parameter record of 21 bytes per relay in the list of its device: the first byte is 1, the second is the block number, the rest is zero; the count word of the list is 2 bytes before the first record. The name table gets one empty entry per relay (family 8) and one for each operand that the circuit uses. Copies written with these rules (one relay with coil and contact; three relays with coils and contacts) open in easySoft without a message and print all relays on-delayed with time 0.

Test series "flashing relay": the mode of a timing relay is part of its operand types, the registry class and the parameter record. A flashing relay in an easy800 device uses the types 83 (`T..EN`) and 86 (`T..Q1`), the registry class 82 and the mode value 5 in its parameter record; the other fields stay as in the default record. A contact takes its type from the mode of the relay under its number. Copies of a one-device project (flashing relay with coil and contact; flashing and on-delayed relay side by side) and of a two-device network (flashing in the first device, on-delayed in the second) open in easySoft without a message and print the flashing relay with two time inputs and the pulse symbol. The relay was written as not edited; when the file was saved again, easySoft wrote the same record. Opening the parameter tab of a relay makes easySoft ask whether to save when the file is closed, for an on-delayed relay as well; without that, the files close without a question.

Test series "timing relay modes" (easy800, easySoft 6.30 Pro): a project with ten on-delayed relays was opened in easySoft, the timer type of each relay was set in the parameter dialog and the project was saved. The saved file holds the mode value of the table above in the parameter record and moves the relay to the registry class of its mode: 40 on-delayed, 46 off-delayed, 52 on-delayed with random time, 58 off-delayed with random time, 64 on/off-delayed, 70 on/off-delayed with random time, 76 pulse shaping, 82 flashing, 88 off-delayed with retriggering, 94 off-delayed with retriggering and random time. Coil and contact types are the class plus 1 (`EN`), 2 (`RE`), 3 (`ST`) and 4 (`Q1`). The relays with the modes 5, 6 and 7 print with two time inputs. Copies written with these values (ten relays in a one-device project, five and five in a two-device network) open in easySoft without a message, print the symbols of the modes and are saved unchanged. The parameter record of the written relays equals the one saved by easySoft except for two header bytes.

Test series "timing relay modes in easy500 and easy700": the same procedure with a project of ten on-delayed relays in an easy500 device and in an easy700 device (same dialog, same result). The mode list of the dialog has eight entries (on-delayed, on-delayed with random time, off-delayed, off-delayed with random time, on/off-delayed, on/off-delayed with random time, pulse shaping, flashing); the retriggering modes do not exist. The operand types stay 294 in all modes and there is no registry. The mode is the dword at offset 4 of the 31-byte parameter record, with the values of the table above (0 to 7). The modes 5, 6 and 7 also fill the second time input: the dword at offset 20 is `0x87` and the byte at offset 29 is 1. A copy written with these rules has the same parameter bytes as the file saved by easySoft.

Test series "timing relay modes in easy600": the dialog "Schaltfunktionen" offers six modes (on-delayed, on-delayed with random time, off-delayed, off-delayed with random time, pulse shaping, flashing). The mode is the byte at offset 5 of the 21-byte parameter record, with the values 0 to 5 of the table above; the operand type stays 8. A copy written with these values has the same parameter bytes as the file saved by easySoft.

Test series "set values of timing relays in easy700 and easy500" (easySoft 6.30 Pro; a file written with these rules for an easy500 device was read and saved by easySoft with the same values and the same records): in the parameter dialog the set value I1 or I2 is a constant (`NU`) or a variable; a variable can be a counter (C) or a timing relay (T) with its number. In the 31-byte parameter record a field is a marker dword followed by a value dword: I1 at offset 12 and 16, I2 at offset 20 and 24. A constant has the marker `0x87`, the time as value and the flag 1 (byte 28 for I1, byte 29 for I2); a counter has the marker 288 (the operand type of the counter) and a timing relay the marker 294, the value is the number, and the flag is 0. The time range is the dword at offset 8 (0 S with 10 ms, 1 M:S with 1 s, 2 H:M with 1 min); the time is stored in units of the range (2 min 50 s is 170). The dialog offers the modes of the earlier series; the mode on/off-delayed needs both times. A copy written with these rules has the same parameter bytes as the file saved by easySoft. The set value of a counter (21-byte record) works the same way: the dword at offset 8 is the marker (`0x87` constant, 288 counter, 294 timing relay) and the dword at offset 12 is the value or the number of the operand.

Test series "counter": a counter in an easy800 device uses the types 101 (`C..RE`), 102 (`C..C_`, coil function 1 or 4 for the reset coil `RC..C_`) and 105 (`C..OF`, contact) and the registry class 100; the parameter record is in the counter list (slot 4) of the device. Copies of a one-device project (counter with count input, reset input and contact; counter with reset coil; counters together with timing relays; a counter that was removed again) and of a two-device network (counters in both devices) open in easySoft without a message and print the counters with the expected operands. A counter is written with empty operand inputs, as easySoft does for a new counter.

## Rungs

For screen row `R` and zero-based grid column `C`, the contact, coil or wiring record is at zero-based cell index `10 * R - 1 + C`. The inline label is in the next cell. In the easy800 samples, rows 1–256 use nine grid columns. A–H contain contacts or wiring, and I is the coil field. In the checked easy500, easy600 and easy700 samples, rows 1–128 use seven grid columns. Contacts occur at A, C and E, with wiring fields between them. G contains the coil. Records after the family's circuit rows are outside the displayed circuit. [Eaton easy800 manual, section 4.2](https://es-assets.eaton.com/DOCUMENTATION/AWB_MANUALS/MN04902001Z_EN.pdf#page=105) · [Eaton easy500/700 manual, section 4.1.3.1](https://es-assets.eaton.com/DOCUMENTATION/AWB_MANUALS/MN05013003Z_EN.pdf)

| Word | Observed meaning |
| --- | --- |
| 2 / 3 | Vertical connection to the row above / below, in the same column |
| 4 / 5 | Horizontal connection to the left / right |
| 6 | Partner NET-ID for RN and SN |
| 7 / 8 | Operand type / number |
| 9 | Value 1 marks a negated contact in the checked easySoft screenshots |
| 10 | Coil function |

A horizontal connection between two wiring cells has the right flag on the first cell and the left flag on the second. Adjacent operands connect directly even when the wire flags are clear. A vertical segment joins cells in the same column when the upper cell has its down flag and the lower cell has its up flag. The viewer draws these recorded connections, including rows containing only wire. In the checked files a contact or coil cell has the up and down flags clear, and its left and right flags are clear in the projects saved from easySoft 6 by the maintainer; several public Eaton examples set left and right on contact cells as well. A cell without operand and without flags is empty. Rows that belong to one rung are joined by the down flag of the upper cell and the up flag of the lower cell in the same column, and a bus that continues through a row sets both flags there. [Eaton easy800 manual, section 4.5](https://es-assets.eaton.com/DOCUMENTATION/AWB_MANUALS/MN04902001Z_EN.pdf#page=119)

Local easySoft screenshots confirm a series connection with a negated output contact in column G, and a branch across three rows that joins in column B. The controlled M07 save confirms the position and label of a contact in column C that has wiring on its left side only. The easySoft 6.30 Pro printouts for two public Eaton examples confirm series contacts in A and C, and parallel paths that split in B and rejoin in D on both grid widths. In the checked files, contact type 158 is the easy800 analog comparator output `AxxQ1`. Type 294 is the timer contact `Txx` on easy500. Unknown operand codes remain visible by number. The printed circuit also contains the free-form annotations described below.

Test series "editor structure" (easySoft 6.30 Pro, printouts of nine generated files and of copies of two larger projects): all files open, and the printed circuits match the written cells. Confirmed are a series contact in a wire cell (the neighbouring cells keep their words), a parallel contact in a new row with the bus through the up and down flags (the branch splits and rejoins in the columns with the flags), a deleted branch row (the rows below and their comments move up), a deleted rung (its comments disappear with it), an inserted empty row (the rows below and their comments move down), a removed contact (the cell prints as a wire to the coil) and a wire between two cells with the flags cleared on both sides (the printout shows a gap). The operand name belongs to the operand: changing a contact to another operand shows the name of that operand, and the operand index and its references (`001A`, `003C`) follow the cells. A file in which the changed operand name has another length (the file is 2 bytes shorter) opens, and the other stations print unchanged.

Word 10 value 1 corresponds to the contactor symbol and value 2 to the impulse relay symbol in the checked easySoft projects. The printouts confirm value 3 as set (`SMxx`) and value 4 as reset (`RMxx`) for marker coils. On easy500, coil type 294 with word 10 value 5 is a timer trigger (`TTxx`). A contactor output follows its input signal. An impulse relay toggles on the rising edge of its input signal. The duration an external client should apply to a marker depends on the application. [Eaton easy800 manual, section 4.4](https://es-assets.eaton.com/DOCUMENTATION/AWB_MANUALS/MN04902001Z_EN.pdf#page=109)

## Rung annotations

Annotation lists follow the serialized grids, in occupied-slot order in the checked examples. In the 70 public examples, the first list's opening 32-bit flag lies 36 or 40 bytes after the last nominal cell's string tag. This is 12 or 8 bytes before the end produced by reading that cell as `CString + 44 bytes`. The nominal count used to locate grids remains 2827 and can overlap the first annotation record. In the three public files with two programmed network devices, the second annotation list starts after another 1008 or 1012 zero bytes following the first list's zero terminator. The text in each list refers to the corresponding program. A standalone file can have two grids with the second one empty, with the first annotation list still referring to the first grid.

An entry starts with a little-endian 32-bit value of 1, then a Unicode `CString` and eight little-endian 32-bit values. A flag of 0 ends the list.

| Values after the string | Meaning |
| --- | --- |
| 0–3 | Rectangle as left, top, right, bottom in saved drawing coordinates |
| 4 | Horizontal alignment, 0 left and 1 centered |
| 5 | Bold flag |
| 6 | Italic flag |
| 7 | Rung after which the annotation appears, with 0 reserved for the gap before rung 1 |

The rectangle and rung fields agree in the checked printouts. The easy800 example uses a top coordinate of `22 + 78 * rung` and a height of 21. The easy500 example uses `36 + 126 * rung` and a typical height of 33. These are observed drawing scales, and other saves use other coordinate scales. Record order can differ from the order on screen. A single entry per rung was observed. The viewer uses the rung for positioning and applies the three style flags, including in empty diagram rows.

The texts and rung positions match in all four compared public printouts, covering 46, 69, 13 and 16 visible annotations. The second example also stores an entry after rung 73, beyond the last printed rung, 72. The additional local reference printouts match files with no supported annotation lists. The wrapper fields of the PDF reports, such as page ranges, title blocks and print dates, are separate from the annotation list.

## Printout correspondence

The references produced by easySoft 6.30 Pro include device and project information, the circuit grid, text-display and timer parameters, operand cross-references, and in some projects a separate function-block diagram. The circuit part can be compared position by position against the main grid. The operand index prints references such as `013A` and `001I`, which match the decoded row and column. Each networked report covers one selected NET-ID. Checked examples include reports with programs for IDs 1 and 2 and a report for ID 3 with an empty operand index and no circuit pages. The corresponding grid slot 3 is occupied but has an empty grid and no matching device record in the checked save. The standalone report matches the device recorded as NET-ID 0. The PDF shows the selected device's reported model, attached expansion, version, configured NET-ID and communication and run settings. The displayed fields still need controlled comparisons before assigning all of their file offsets.

Additional matches from the circuit pages and operand index include the following. Where the same code had different printed labels, the labels are observations for the recorded variant.

| Grid operand type | Checked easySoft symbol or variant |
| --- | --- |
| 31 | `BVxxZE` contact |
| 37 / 38 | `CPxxEQ` / `CPxxGT` contact |
| 47, word 10 = 9 | `TxxEN` |
| 48, word 10 = 9 / 3 | `TxxRE` / `STxxRE` in the checked networked program |
| 50 / 86 | `TxxQ1` contact in the checked timer layouts |
| 83, word 10 = 1 | `TxxEN` |
| 102, word 10 = 1 | `CxxC_`, also seen with word 10 = 9 |
| 110 / 111 / 112 / 113, word 10 = 1 | High-speed counter inputs `CHxxRE` / `CHxxD_` / `CHxxSE` / `CHxxEN` |
| 114 / 115 / 116 / 117 | High-speed counter contacts `CHxxOF` / `CHxxFB` / `CHxxCY` / `CHxxZE` |
| 101 / 102 / 104, word 10 = 9 | `CxxRE` / `CxxC_` / `CxxSE` |
| 144, word 10 = 1 | `DxxEN` |
| 173, word 10 = 1 | `SCxxT_` |
| 288 | easy500 `Cxx` counter contact, `RCxx` reset with word 10 = 4, and `CCxx` count input with word 10 = 7 |
| 290 / 295 | easy500 time switch `Hxx` and analog comparator `Axx` contacts |
| 325 / 326 / 327 / 328 / 329, word 10 = 1 | Table inputs `TBxxEN` / `TBxxWP` / `TBxxRF` / `TBxxRL` / `TBxxRE` |
| 331 / 332 | Table empty and full contacts `TBxxTE` / `TBxxTF` |
| 6, word 10 = 10 | easy500 marker coil that pulses once on a falling edge |

The text-display pages show a separate set of per-line text, character set, inverse and blink attributes, and dynamic fields with position, operand reference and editability. The timer pages expose mode and time values, including separate on and off times where applicable. The stairway prints identify off-delay timers, their parameter-display flags and durations, and the count preset of two for the retriggering circuits. The reference pair with two times shows off-delay values of 2 min for T01/T04, 1 s for T02/T05 and 6 min for T03/T06. The retriggering reference shows presets of 2 for C01/C02 and off-delay values of 5 min for T01/T03 and 10 min for T02/T04. The circuit operands identify the block instance. Their records do not establish the encoding of those parameter values. Expansion configuration, remanence, the remaining operand families and the function-block editor layout also remain to be decoded.

The Aquarium printout lists two analog comparators with opposite comparison directions on input `I7`, reference values of 450 and 550, unit gains, zero offset and zero hysteresis. Its time-switch reference has channel A active every day from 06:00 to 22:00, and three unused channels. The high-speed counter reference shows `SH = 100`, `SL = 10`, `SV = 30` and `QV` connected to `MB01` in the function-block plan. The table reference shows `I1` connected to `MD01`, `QV` to `MD02` and `QN` to `MB10`. The circuit confirms the trigger and status-pin symbols. The parameter references provide expected values for future binary comparisons.

## Assigning programs to devices

The slot layout was checked against 57 byte-distinct local E60 files, 48 with multiple occupied slots.

- The first grid begins 108 bytes after the end of the UTF-16LE payload of the `$EASY_PROJEKTINFO_ENDE` CString. The eight-entry slot table starts 32 bytes after the same payload, or 76 bytes before the grid.
- Each entry is an unsigned little-endian 32-bit device code. Entry positions represent slots 1 through 8. Zero marks an absent slot. Each nonzero entry accounts for one chain of 2827 cells in ascending slot order, including any empty chains. The gap between two grids is 4 bytes plus 4 bytes for every slot that the table skips between them (observed 4, 8, 12, 20, 24 and 28). easySoft keeps one spare slot with an empty grid for the lowest unused NET-ID: a project with the NET-IDs 1, 3, 4 and 7 occupies the slots 1 to 4 and 7, one with 1, 2, 3, 4 and 7 the slots 1 to 5 and 7, and the house project (1, 2, 8) the slots 1, 2, 3 and 8. A device added later (NET-ID 2) gets its device record behind the existing ones, in creation order, not sorted by NET-ID.
- The device record stores the same numeric code in the four bytes immediately before its model CString. The configured NET-ID selects the table entry. A standalone device recorded as NET-ID 0 uses slot 1 and retains NET-ID 0 in the viewer.
- A networked example has occupied slots 1, 2, 3 and 8 and device records for NET-IDs 1, 2 and 8. Slot 3 contains an empty grid and consumes its position in the sequence. Separate examples contain programs without RN or SN operands.

The importer checks the grid framing, slot count and device codes before assigning circuits. A slot requires a matching device record and at least one decoded rung to appear in the viewer. The viewer requires the selected NET-ID to match that circuit exactly. Comments and names use their own table. At least one bit-marker address was shared by multiple programs in 37 of the 57 local files, so marker addresses do not provide a unique key. A runtime marker read returns current values and cannot verify the program loaded on a PLC.

The same grid start, slot count and device codes matched all 70 byte-distinct files in two public sample packages. PlcDock generated a diagram for each file in an offline viewer smoke test. The importer recognized the documented comment table layout in 10 files. When that layout is unavailable, the importer can use the independently validated program grids and device records. The smoke test checked diagram generation and station selection. The two easySoft printouts also confirm selected series paths, parallel paths and operands. The full contents of the 70 diagrams have not been compared with easySoft. [Eaton application samples](https://applications.eaton.eu/sdlc?LX=11&f1=1726&f2=1727&f3=1732)

## Stored project and marker actions

The importer uploads the project file unchanged. It is kept below `projects/` next to the settings, can be exported again and can be evaluated again with a newer parser without selecting the file. For an assigned program, PlcDock currently proposes a default action from the recognized coil function. The default is Hold (separate on and off commands) for a contactor or a 10 ms Pulse for an impulse relay. This is an application heuristic. A load controlled by a contactor can require timed activation, in which case the operator can set a Pulse with the duration required by the application. The operator's override takes precedence and persists across imports.

## Explorer import and station filter

An import runs independently of the selected object type. It saves mapped labels and device records for the whole project. The settings section `e60Comments` also retains every nonempty comment with its original station word and operand code. The inventory also resolves expansion input R (comment code 2, scan object 2) and expansion output S (comment code 4, scan object 3) from these saved comments. The code mapping matches the contact and coil records in the sampled files. Explicit names already stored for an operand take precedence. Unmapped codes are available for later analysis.

The Explorer shows one station and one object type at a time. A scan uses the saved NET-IDs for the connection and falls back to the imported project stations when no discovery has been saved. If neither is available, it checks bit markers on NET-IDs 1–8, then includes direct address 0 when fewer than two network stations have responded. Successful discoveries are stored in the `netStations` settings section and reused after a restart. Rediscover stations repeats the search and replaces the saved list after at least one station responds. Selecting a label prepares the `read_operand` command for its station, object type and index.

## Format evidence for generating E60 files

The field descriptions above are sufficient to reconstruct the checked annotation records, including their string encoding, coordinates, styles and terminator. An offline check reconstructed the first annotation list in each of the 70 public files byte for byte. Across the 70 files, including the second lists in the network examples, the viewer decodes 1126 annotations in 73 circuits.

Independent file generation also depends on the archive class structure, the boundaries and ordering between sections, mandatory default fields and the encoding of all device and function-block parameters. Those remain partly unknown. Useful reference changes for isolating the remaining fields include moving a rung annotation, changing a single timer duration, adding or removing a contact or branch, and replacing a device in an occupied slot.

This document covers the desktop E60 file only, not the transfer to the controller. A generated file can be verified by opening it in easySoft, comparing its selected device and circuit printout with the expected result, then saving and reopening it. The test matrix includes standalone and networked projects, both grid widths, a blank occupied slot and distinct annotations on multiple stations.

## Operand names of function blocks

The viewer names an operand from its type (word 7), its number (word 8) and, for coils, its function (word 10). The name tables are `BLOCK_OPERAND_NAME` (contacts, keyed by type) and `BLOCK_COIL_NAME` (coils, keyed by type and function) in `console.js`. A type is a block family with a fixed order of outputs and inputs. For example, the counter relay uses 101 RE, 102 C_, 103 D_, 104 SE for coil functions and 105 OF, 106 FB, 107 CY, 108 ZE for contacts.

The names were read from easySoft 6.30 printouts of two generated test projects that contain every variant the sampled vendor examples use (84 raw variants in 37 files). With them, the viewer shows no unknown symbol in any of the 70 vendor examples. Operand names of the rendered test circuits match the printouts in 275 of 278 cells; the three differences are the coil prefixes S and T that the renderer adds itself (set coil, cycle pulse coil in the easy500/700 grid).

Findings from opening and saving the generated files in easySoft:

- Both files opened without a message and were saved again. The header area, the slot table and the grid framing were unchanged.
- The cells after the 256 (easy800) rows hold one entry per function block instance. The operand is in words 7 and 8 and its name is in the next cell, as in the grid. Word 0 of the name cell counts the entries. The generated files wrote these entries with a gap between them, easySoft saved them back without gaps. easy500/700 grids have no such list.
- The block after the grid grew from 12 KB to 30 KB (easy800) and from 17 KB to 26 KB (easy500/700) after the save. The records for the added blocks were created with default parameters. The parameter format is not decoded.
- A comment belongs to the operand, not to the cell. When one operand carried different texts in the merged sources, easySoft replaced them with a single text.
- easySoft 6.30 writes 1 in word 8 of empty cells in the easy500/700 grid. The vendor examples have 0 there.

## Parameter lists

Function block parameters follow the grids as lists, one list per block type. A list is a 16-bit little-endian count followed by that many fixed-size records. The first four bytes of a record hold a value that differs between saves and carries no information. The list for timing relays has 81-byte records. Other block types use other record sizes and are not decoded yet.

Placement (observed, easy800): the lists sit after the device record as a fixed sequence of 16-bit counts. An empty list is a single count of 0, so the area looks like zero bytes. The list with index 0 starts 860 bytes after the start of the device record in files of version 8 and 981 bytes after it in files of version 9 (see File version below); every empty list adds 2 bytes, a non-empty list adds 2 + count × record size. In files that contain one block type, the list of that type was found at the start offset + 2 × index with these indices:

| Index | Block | Index | Block |
|---|---|---|---|
| 0 | arithmetic | 12 | PT1 signal smoothing filter |
| 2 | comparator | 13 | value limitation |
| 3 | timing relay | 14 | value scaling |
| 4 | counter relay | 15 | pulse width modulation |
| 5 | 7-day time switch | 16 | set cycle time |
| 6 | year time switch | 17 | numerical converter |
| 7 | text display | 18 | block comparison |
| 8 | master reset | 19 | block transfer |
| 9 | operating hours counter | 22 | frequency counter |
| 11 | analog comparator | 23 | incremental encoder counter |
| | | 24 | data block |
| | | 37 | pulse output |

Check against the available easy800 samples: walking all lists from the start offset given under File version, with the record sizes of the table, gives consistent counts in 54 of 62 easy800 files (31 of 35 with version 9, 23 of 27 with version 8). Failures are the three NET block examples with version 8, the data multiplexer, PID controller, serial protocol and shift register examples with version 8, which hold further non-empty lists at indices whose record size is unknown, and three real projects with version 9 that use blocks with unknown record size. Record sizes for indices 1, 21 to 24, 27 to 32, 34, 36, 37 and 39 are not confirmed.

Further indices, found in projects that contained a PID controller, a shift register, a data multiplexer, a conditional jump and a serial protocol: PID controller 20, get value from the NET 25, put value to the NET 26, shift register 33, conditional jump 35, data multiplexer 38, serial protocol 39. The block "synchronize time via NET" has index 10 and a 32-byte record. The pulse output at 37 fits between them as well. Indices 1, 21 to 23 and 27 to 32 exist but are not assigned to a block yet. Network blocks of the older samples were found far behind (offset 1688) and are not placed.

Common fields at the start of a record: offset 4 is a 32-bit value (1 or 2 in the observed files), offset 8 is a flag that is 1 once the parameters were edited, offset 9 is the instance number as 32-bit value (T01 = 1).

### Timing relay records

Verified with a controlled easySoft 6.30 save (eight relays, one value per relay) and by the unchanged vendor example with one relay. Offsets are relative to the start of the record, so the first record starts two bytes behind the count.

| Offset | Size | Meaning |
| --- | ---: | --- |
| 8 | 1 | Edited flag |
| 9 | 4 | Instance number |
| 33 | 4 | Operating mode, see below |
| 37 | 4 | Time range: 0 = seconds with milliseconds (5 ms steps), 1 = second list entry, 2 = third list entry |
| 41 | 4 | Marker 135 for input I1 (constant) |
| 45 | 4 | Constant I1, little endian |
| 53 | 4 | Marker 135 for input I2 |
| 57 | 4 | Constant I2, little endian |
| 32 | 1 | Flag, 1 in the observed files |
| 77..80 | 1 each | Four flags, 1 0 1 1 in the observed files |

The constants are in the unit of the time range: milliseconds for range 0 (`1.005` is 1005) and seconds for the second and third entries (`12:34` is 754, `11:22` is 682). Mode values: 0 on-delayed, 1 off-delayed, 2 on-delayed with random time, 3 off-delayed with random time, 4 pulse shaping, 5 flashing, 6 on/off-delayed, 7 on/off-delayed with random time, 8 off-delayed with retriggering, 9 off-delayed with retriggering and random time (see the test series "timing relay modes"). The remaining bytes of the record were zero in all observed files. A save with easySoft 6.30 writes more data in front of the list than the vendor examples do, so the list does not start at a fixed offset.

### Timing relay times

Test series "timing relay times" (easySoft 6.30 Pro, easy800, easy700 and easy600 devices): relays were given other times, time ranges and parameter display settings in the parameter dialog and the project was saved. Written copies with the same values are saved by easySoft with an equal parameter record except for the stamp in header bytes 0 to 3 and the edited flag at byte 8 (1 as soon as times or the display were changed in the dialog; a mode change alone leaves it 0).

easy800 (record of 81 bytes, offsets as in the table above): time range at 37 (0 S, 1 M:S, 2 H:M); I1 as marker at 41 and value at 45; I2 as marker at 53 and value at 57; byte 77 is the parameter display (1 shown, 0 "no call"); byte 79 is 1 when I1 is a constant and byte 80 is 1 when I2 is a constant. Constants are stored in milliseconds (S, steps of 5 ms, at most 999.995 s), seconds (M:S) or minutes (H:M; 99:59 was checked). An unused I2 mirrors I1: behind a constant it is marker 135 with value 0 and flag 1, behind an operand it is empty with flag 0. Operand markers are 136 (MB), 137 (MW) and 138 (MD); the number sits in the value field and the constant behind an operand is zero.

easy700 and easy500 (record of 31 bytes): instance number at 0, mode at 4, time range at 8, I1 marker at 12 and value at 16, I2 marker at 20 and value at 24 (only the modes 5, 6 and 7 use I2), flag "I1 is a constant" at 28, flag "I2 is a constant" at 29, and byte 30 is 1 when the parameter display is off. The marker of a constant is 135. S constants are stored in steps of 10 ms (value = ms / 10), M:S in seconds and H:M in minutes. The easy700 dialog offers T and C as operands.

easy600 (record of 21 bytes): byte 0 is the parameter display (1 shown), byte 1 the block number, byte 5 the mode (0 to 5), the dwords at 9, 13 and 17 hold time range, whole part (seconds, minutes or hours) and rest (10 ms steps for S, seconds for M:S, minutes for H:M). There is only one time; the range S ends at 99.99 s.

Test series "operands as set values" (easySoft 6.30 Pro, easy800): ten on/off-delayed relays and five counters were given operands in the parameter dialog (`examples/e60/easy800-block-operands.e60`). An operand in a set value field of an easy800 record is the marker of its type and the number; the flag of the field is 0. The markers are: MB 136, MW 137, MD 138, T 375, C 370, AR 368, BV 369, CF 371, CH 372, CI 373, DB 374, DC 236, FT 183, GT 278, LS 197, NC 210, OT 154, VC 189, MX 367, PO 353, TB 333. An easy819 device offers no analog operands (IA, QA). The counter relay dialog has no constants: the record (92 bytes) holds the four operand fields SH at 42, SL at 54, SV at 66 and QV at 78 (marker, number, zero); an empty field is all zero, the parameter display is the byte at 90. easySoft sets byte 8 to 1 and clears byte 29 in a counter record that was edited. Written copies with the same operands are saved by easySoft with an equal parameter record of all relays and counters except for the stamp in header bytes 0 to 3.

Test series "counters of the compact devices" (easySoft 6.30 Pro, easy500, easy600, easy700; `examples/e60/easy700-counters.e60`, `easy600-counters.e60`, `easy500-counters-unedited.e60`): the counter relay has one set value (constant 0 to 9999) and the parameter display. The parameters of the counters are stored behind those of the timing relays: the count word of the counters directly follows the last timing relay record. easySoft stores a record only for a counter whose value was edited; without a record the set value is 0 and the display is on. Records are in the order of the counter numbers. EASY500/700 (21 bytes): number at 0, the constant marker 135 at 8, the set value at 12, byte 20 is 1 when the parameter display is off. EASY600 (9 bytes): byte 0 is 1 when the display is on, the set value at 1, the number at 5. Counter type: 288 (EASY500/700), 7 (EASY600). Written copies have the same records as the files saved by easySoft.

Test series "time switches" (easySoft 6.30 Pro; `examples/e60/easy700-timeswitches.e60`, `easy600-timeswitches.e60`, `easy500-timeswitches.e60`, `easy800-timeswitches.e60`, `easy800-timeswitches-unedited.e60`): three weekly switches (H01 to H03) in easy500, easy600 and easy700, two weekly (HW) and two yearly switches (HY) in easy800, each with up to four channels A to D and a parameter display per channel. easy800: one record of 131 bytes per switch (lists HW and HY behind the counters); the number is the 32-bit value at 9, byte 8 is 1 in an edited record. The six values of a channel are stored field by field, all four channels of a field in a row, from offset 29 (32-bit signed, 16 bytes per field): weekly switch day 1, on hour, on minute, day 2, off hour, off minute; yearly switch on year, month, day and off year, month, day. Days: Sunday 0, Monday 1 … Saturday 6; an unused weekly channel is -1 in all fields, an unused yearly channel 0; a yearly year is the number since 2000, 0 when the year is left open. The display of a channel is the byte at 126 (channel A) to 129, 1 for "+ Aufruf möglich". The registry entries have the class 141 (HW) and 139 (HY); name table entries: families 141 and 142 (HW), 139 and 140 (HY) per number. easySoft stores a record and a registry entry of a switch only when it was edited. easy500/600/700: one record of 102 bytes per weekly switch, in the list that follows the counters; a channel is 25 bytes (display, then day 1, on hour, on minute, day 2, off hour, off minute as 32-bit values), the number is the 16-bit value at 100. Days: Monday 1 … Sunday 7; an unused channel has day 0 and -1 for the times. The display byte is 1 for "on" in easy600 and 0 for "on" in easy500/700. Written copies have the same switch lists, registry and name table entries as the files saved by easySoft.

Device families compared (empty files of easy512, easy619 and easy719 as saved by easySoft 6.30 Pro, and the test series above): the circuit diagram grid is identical in easy500, easy600 and easy700: 7 columns and 128 rows, 2827 cells of 48 bytes. The parameter lists differ. easy500 and easy700 are equal in everything that was tested; easy600 is a separate family:

| | easy500 / easy700 | easy600 |
|---|---|---|
| Timing relay record | 31 bytes | 21 bytes |
| Counter record | 21 bytes | 9 bytes |
| Weekly time switch record | 102 bytes | 102 bytes |
| Byte for "parameter display on" | 0 | 1 |
| Type numbers: counter / timing relay / weekly switch | 288 / 294 / 290 | 7 / 8 / 9 |
| Order of the lists | weekly switch list, 29 other counts, timing relay list, counter list (an empty list is one 16-bit count) | timing relay list, counter list, weekly switch list; each list starts right behind the records of the one before (`easy600-timers-counters-switches.e60`) |

The display byte is 1 for "off" in easy500/700 (counter: byte 20 of the record; time switch: the first byte of a channel) and 1 for "on" in easy600. Only one device of each family was tested (easy512, easy619, easy719).

### Operand fields

Operand inputs and outputs of a block are stored in the record as 12-byte fields: a 32-bit type marker, a 32-bit value and a 32-bit zero. Marker 135 (0x87) is a constant, marker 136 (0x88) is a flag operand (MB), marker 137 (0x89) a word operand (MW) and marker 162 (0xa2) an analog input (IA). The markers 137 and 162 were seen in files that easySoft opened with the entered operand types shown in the parameter dialog. Observed in a PID controller record (137 bytes): the fields follow each other from record offset 39 in the order I1, I2, KP, TN, TV, TC, MV, QV (constants 111, 222, 333, 444, 555, 666, 777, output MB 1). Record offset 135 holds the parameter display (1 = "call possible", 0 = "call blocked"); confirmed by changing only that choice, which changed only this byte besides the per-save fields. The operating mode is stored in two bytes that both change together: offsets 34 and 35 in the PID record (both 1 with bipolar output instead of unipolar), offsets 29 and 36 in the shift register record (both 1 with the second choice instead of bit; seen by a later file where only this choice differed).

The same display byte sits at record size − 2 in the data multiplexer record (153 bytes, byte 151; 1 = call possible, 0 = call blocked; confirmed by a two-file comparison). The data multiplexer fields start at record offset 31 in the order K, I1 to I8, all constants in the sample.

Parameter lists of a deleted block stay in the file. A project that was edited from a PID controller to a data multiplexer still holds the complete PID record (same values) and also the multiplexer list. In that file the multiplexer list follows the PID list after 17 empty lists, which fits an index of 38 for the multiplexer if the PID list has index 20.

The shift register record is 166 bytes. The operand fields start at record offset 44 in the order I1, I2, D1 to D8 (constants 111 and 222, outputs MB 1 to MB 8 with marker 136). The parameter display byte is at record offset 164 (size − 2), 0 with "call blocked". The operating mode is stored in the bytes at offsets 29 and 36 (see above).

The conditional jump has a list of its own (index 35, directly behind the list of the table function at 34) with 37-byte records. The block has no parameters besides the comment. In the sample (JC01 with jump label 1) the non-zero bytes of the record are offset 4 (1), offset 8 (edited flag), offset 9 (instance number 1) and offsets 30, 31 and 35 (each 1). The jump label number and the instance number were both 1, so they cannot be told apart yet.

Network blocks (observed): the record of "get value from the NET" is 64 bytes. With participant 5, PT 7 and output MB 9 the values sit at offset 34 (participant), offset 30 (PT) and offset 42 (output number, preceded at offset 38 by the marker 136 for MB). The record of "put value to the NET" is 47 bytes and follows directly behind it, so the two lists are neighbours in this order. The operand of the put block (MB 5) is stored with marker 136 at offset 33 and the number at offset 37. In both records the parameter display byte at size − 2 is 0 with "call blocked", as set. The block "synchronize time via NET" has no parameters besides the comment but still writes a 32-byte record (list index 10).

PID controller lists (observed with one and with two controllers): the PID list has index 20 and carries its count (1 or 2) followed by the 137-byte records back to back; the second controller has the same field layout with offsets shifted by 137. In files of version 9 a block of about 80 bytes precedes the list area. It starts with the 32-bit value 2, two empty CStrings and the 32-bit value 10001, and is not related to the PID controller.

File version: the 32-bit value at file offset 108 is 8 in the older samples and 9 in the newer ones (30 and 35 easy800 files). With version 9 the list area starts 981 bytes behind the start of the device record, with version 8 after 860 bytes; the difference is the block of about 80 bytes mentioned above, placed before the lists in version 9. The same header part holds the version data of the operating system that saved the file (structure size 284, major and minor version, build number, service pack text): 5.0, build 2195 and "Service Pack 4" in the older samples, 6.2, build 9200 and no text in the newer ones. These values carry no format information.

The start of the list area depends on the serial settings object at offset 790: the start offsets above hold when the telephone number is empty and move by the length of the number text (20 bytes for ten characters).

Counters, data block, table function, pulse output and boolean (observed in one file of version 9 with one block of each type; operand values 111 to 807 entered): the operand fields of the records are again 12-byte fields (marker, value, zero) and were found at these record offsets of the value: boolean 38 and 50 (inputs 1 and 2); high-speed counter 46, 58, 70 (SH, SL, SV); frequency counter 46 and 58; data block 35; table function 40; pulse output 39, 51, 63, 75, 87, 99, 111 (I1, FS, FO, RF, BF, P1, PF). From the distances between the lists the record sizes follow as 92 bytes for the high-speed counter (index 21) and the frequency counter (index 22), 57 bytes for the data block (index 24) and 74 bytes for the table function (index 34). The sizes of the boolean and pulse output records are not determined. One further list with two records, in front of the high-speed counter list, holds none of the entered values and is not assigned.

Arithmetic, comparator and analog comparator (observed in a file where easySoft showed the entered values; marker offsets in the record): arithmetic (73 bytes) I1 35, I2 47, QV 59 (QV as MW 1); comparator (58 bytes) I1 32, I2 44; analog comparator (109 bytes) I1 35, I2 47, F1 59, F2 71, OS 83, HY 95. All three keep the display byte at size − 2. The operating mode of the arithmetic block is the 32-bit value at offset 31 (0 ADD, 2 SUB, 3 MUL, 4 DIV; 1 is shown as ADD), the analog comparator uses the same field (0 LT, 1 GT, 3 EQ; 2 is shown as LT, as is any unknown value). Operating hours counter (58 bytes): I1 32, QV 44 (MB). PT1 filter (80 bytes): I1 30 (IA), TG 42, KP 54, QV 66 (MW); both keep the display byte at size − 2. Value limitation (80 bytes): I1 30 (IA), SH 42, SL 54, QV 66 (MB). Value scaling (104 bytes): I1 30 (IA), X1 42, Y1 54, X2 66, Y2 78, QV 90 (MW). Pulse width modulation (69 bytes): SV 31 (IA), PD 43, ME 55. Set cycle time (44 bytes): I1 30. Numerical converter (60 bytes): I1 34, QV 46 (MW); the operating mode is the byte at offset 30 (0 BCD to integer, 1 BIN; 2 is shown as BIN); in BCD mode easySoft shows the constant of I1 as BCD digits (display only, no extra field). All keep the display byte at size − 2. The record of the text display is 385 bytes (four 24-character UTF-16 text lines with attribute fields). It was first assumed to be 383 bytes; easySoft rejected a file with that size as an unexpected file format and accepted one with 385. A useful consistency check for the record sizes: in all checked easy800 files without unassigned blocks, the area behind the list area starts with exactly 560 zero bytes. A wrong size shifts that value. Time switches (131 bytes, observed with the values shown by easySoft): four channels A–D, six 32-bit fields per channel; all channels of one field follow each other, field k of channel c at record offset 29 + 16k + 4c. Weekday switch: day 1, on hour, on minute, day 2, off hour, off minute (Sunday 0, Monday 1 to Saturday 6; −1 = unset). Year switch: on year, month, day, then off year, month, day (zero = unset; the year is two-digit). The per-channel parameter display bytes follow at 125 to 128 in both records. Text display (385 bytes): four lines, each 81 bytes from offset 29 with the text as a zero-terminated 24-character UTF-16 string followed by attribute fields (dynamic fields shown as # in easySoft, operator type and position). The offsets of the attribute fields are not decoded. Counter relay (92 bytes): SH 42, SL 54, SV 66, QV 78 (MB), the same layout as the high-speed counter; confirmed with the values shown by easySoft. Block comparison (72 bytes): I1 34 (MB), I2 46 (MB), NO 58 (constant); confirmed with the values shown by easySoft. The block transfer record (72 bytes) has the same layout, confirmed with the dialog (operating mode copy). A new block can be added to a file by writing its cells into the grid, raising the count of its list and inserting the record behind the count; easySoft read such files without complaint and kept the values. Boolean operation (72 bytes): I1 34 and I2 46 (both constants, confirmed with the dialog), display byte at size − 2; the operating mode is the byte at offset 30 (1 AND, 2 OR, 3 XOR, 4 NOT; easySoft treats other values such as 5 as AND and resets byte 29 to 1; with NOT, I2 is unused); the output QV has no operand. The circuit needs the contact type 31 (BVxxZE) and a registry entry of class 30. Pulse output PO (145 bytes) and serial protocol SP (35 bytes) were measured in an easySoft example project with empty blocks: the lists of CI (92), TB (74), PO and SP lie back to back, MX and the other slots are empty, and exactly 560 zero bytes follow; both records end in the display byte at size − 2 (value 1). Confirmed with the dialogs of a test file: incremental encoder CI (92 bytes) SH 42, SL 54, SV 66 (constants) and QV 78 (MB), same layout as C; table function TB (74 bytes) I1 36; pulse output PO (145 bytes) I1 35, FS 47, FO 59, RF 71, BF 83, P1 95, PF 107, all as constants (QV and QF have no operand shown when empty); all three keep the display byte at size − 2. The serial protocol SP (35 bytes) only holds the block itself; its global communication parameters (baud rate, stop bits, parity, phone number, start and end sequence) are the ones from the device record. The master reset MR (37 bytes) has the reset choice at offset 31 (1 Q, 2 M, 3 ALL) and keeps the display byte at size − 2. Projects with several devices (checked with a three-device house project): the device records are 939 bytes each and follow each other directly, and the parameter lists do not sit behind them. Every device has its own list set further back in the file. The sets follow the last device record (anchor + 939) with varying distances and gaps: the first set starts 62 bytes behind it in the three-device house project, 14 bytes behind it in an eight-device project with one timer per device (nets 1 to 8 at 1102092, 1102263, 1102424, … 1103229 in the checked file; gaps of 26 bytes after the first set and 16 bytes after sets 2 to 7). In the house project the sets of net 1 and net 2 are contiguous (561225, 563443); the set of net 8 (EASY 819 version 04) lies behind 416 zero bytes at 564381 and has 34 slots (counts 0 AR, 0 BV, 4 CP, 7 T, 2 C, 24 HW, 12 HY, 7 D, the rest empty; confirmed with the D texts). A set is not self-delimiting: a run of zero counts matches at several offsets, so the start cannot be derived from the structure alone. The viewer therefore searches a window behind the previous set (128 bytes for the first, 512 for the following, which covers the 416 zero bytes before net 8; both readings of 32 and 34 slots are tried and the longer valid one wins), accepts only candidates that pass the structure check (counts, flag and instance fields) and picks the one whose blocks contain the most blocks used in the circuit of that device (blocks stored but no longer used are tolerated, then the longer list wins); a tie or a miss stops the chain and leaves the remaining devices without parameters. The parameter lists are no proof of use: removing the timers from the circuit leaves their records in the file. Confirmed with a project created in easySoft with the NET-IDs 1, 3, 4 and 7 (one timer per device, saved by easySoft): there are always eight list sets, one per NET-ID 1 to 8; unused NET-IDs have an empty set. An empty set of a device with 32 slots is 64 bytes (all counts zero). Between the sets lie 16 bytes, after the first set 26 bytes (sets of NET-ID 3 and 4 were 106 and 16 bytes apart, with the empty set of NET-ID 2 in between; NET-ID 7 follows 176 bytes behind NET-ID 4, with the empty sets 5 and 6 between). The run in front of the first set varied (14, 30 and 62 bytes in the three projects), 6 bytes follow the last set. A project without parameters showed exactly 670 zero bytes for this layout (30 + 26 + 6×16 + 8×64 + 6). An attempt to insert records at a guessed position (62 bytes in front, no gap after the first set) made easySoft report an unexpected file format. A device whose blocks were never changed has an empty set (default parameters are not stored), so a device without a matching list is treated as having no stored parameters. Writing was verified with easySoft: timer records copied from an easySoft save (instance dword at +9 and the constant I1 at +45 replaced) were shown with the new values in all four devices of the 1-3-4-7 project, both in a file where the records only replaced values and in a file where the records were inserted into the empty sets at the positions described above. Values must fit the time base: a value that is no multiple of the 5 ms resolution of the time range S 000.000 (111, 333, 444, 777) was discarded and the dialog showed the default 0.000, while 120, 340, 450 and 780 were shown. A table of eight-byte entries at the end of the file (slot − 1 as 16-bit value, 0x0800 + 2 × slot, an empty CString; one entry per device with stored parameters, in hash order) is written by easySoft when it saves such a file, but it is not needed for easySoft to read the records. The search is validated only for file version 9 with EASY 8xx devices whose records follow each other at 939 bytes. Whether the sets follow the order of the device records or the NET-IDs is not verified: all checked files store both in ascending order. Edited test files with swapped NET-IDs are not valid evidence, since easySoft itself would not create them (it resets the NET-ID of the first record to 1 on save). The viewer assigns the sets in ascending NET-ID order and checks each against the circuit. A device whose circuit is empty is not listed as a configured device, so a project whose other devices have no program looks like a single-device project. In net 1 of the house project, T01 stores the constant 40 as I1 and the saved test file shows 754 (12:34 in M:S). The first four bytes of every record are a stamp that is the same for all records of one save and that easySoft rewrites on each save.

### Serial protocol settings

The communication parameters of the serial protocol block are not a parameter list. They sit in two project-level places, measured from the same anchor as the offsets above (790 bytes and 526 bytes behind the start of the device record).

At 790: a CString with the telephone number (empty by default), followed by seven 32-bit values, default 0, 0, 0, 0, 0, 0, 1. Confirmed by changing one field at a time (offsets counted from the end of the string):

| Offset | Field | Observed values |
|---|---|---|
| +0 | baud rate | 0 = 9600, 1 = 19200 |
| +4 | automatic line break | 0 = off, 16 = on |
| +8 | parity | 0 = none, 2 = even |
| +12 | stop bits | 0 = 1 stop bit, 1 = 2 stop bits |
| +16, +20 | not explained | 3 and 3 in the sample files, unchanged by the fields above |
| +24 | not explained | 1, also in the default |

At 526: byte 526 is the time stamp option (1 = on) and byte 530 the modem option (1 = on). The start and end sequences are stored from byte 536 on as pairs: for every character position the start character at byte 0 and the end character at byte 1 of a 4-byte group (start ABC and end XYZ were stored as A X, B Y, C Z at 536, 540 and 544). Values for other baud rates and parities, and the maximum sequence length, are not known.

## Project header

Two objects open the file, each between a start and an end tag stored as UTF-16 strings.

The status object (class tag `CEasysoftEASInfo`, tags `$EASY_PROJEKTSTATUS_START` and `..._ENDE`) holds, in this order: a 32-bit value that changes with every save, a 32-bit value (1), the string `EASYSOFT`, two 32-bit values (1 and 9), three nested structures with version and settings fields (a few values observed: 0x11c, 6, 2, 0x23f0 and the one-letter strings `D`), and a 32-bit value `0xFFFFFFFF` in front of the end tag. The fields are not interpreted yet.

The user information object (class tag `CProjektUserInfo`, tags `$EASY_PROJEKTINFO_START` and `..._ENDE`) holds seven strings. They were empty in all observed files. The slot table described above follows the end tag.

## Device codes

The 32-bit device code in the slot table and in front of the device record identifies model and device version together. The same model name occurs with several codes, one per device version. Observed pairs (model, code): EASY 412-AC-RC 3, EASY 512-AB-RC 511, EASY 512-AC-RC 602, EASY 618-AC-RC 12, EASY 719-AB-RC 701 and 801, EASY 821-DC-TC 47 and 2607, EASY 819-AC-RC 52, EASY 819-DC-RC 65, MFD-AC-CP8-ME 104, MFD-CP8-ME 2000, MFD-AC-CP8-NT 2704, MFD-80-B+CP8-NT 2706. For the easy800 family the device version decides which function blocks exist. The block lists per version are in the easy800 manual (MN04902001Z, chapter 12.8): blocks FT, VC, LS, PW, ST, NC, BC, BT and DC need version 04 or later, and SR, TB, JC, LB, PO, MX and SP need version 07 or later. The codes seen in easy800 files fit this pattern: 47 is version 01, 52 version 04, 65 version 07 and 2607 version 10. The mapping is only checked for these codes.

## Adding a device by hand (work in progress)

Method: take a file easySoft saved, patch bytes, let easySoft open it. Results so far (project 1-3-4-7, device 2 added by easySoft = `add.e60`):

- Builder (spare grid of slot 2 becomes the grid of the new device, new zero grid for the new spare slot 5, slot table gets one more entry 63, device record appended with NET-ID at record offset 174, parameter sets unchanged) is accepted by easySoft only if the last cell of each grid carries easySoft's marker words.
- Verified by bisecting from `add.e60`: grid 2 content, header stamps (bytes 76-79, 466-467) and byte 738 are irrelevant. Replacing the words in the last cells of grid 4 and of the spare grid with zeros makes easySoft reject the file.
- Last-cell words (up, down, left, right = cell words 2..5) seen in easySoft files:
  - 8 devices (slots 1-8): grids 1-7 up=1, last grid all 0.
  - 1-3-4-7 (grids 1,2,3,4,7): grids 1-3 up=1, grid 4 left=1, last grid 0.
  - 1-2-3-4-7 (grids 1,2,3,4,5,7): grids 1-4 up=1, spare grid 5 down=1, last grid 0.
  The rule behind this is not understood yet.
- Accepted: device NET-ID 2 (reuses the spare slot) with the markers of `add.e60` (`N2b`).
- Accepted: NET-ID 5 (`N5c`, fixture `multinet-1-3-4-5-7-N5c-ok.e60`). It is byte-identical to N2b except for the NET-ID byte (record offset 174) set to 5. Slot 5 keeps the zero grid and slot 2 keeps the pf-saved grid, so the new device does not need its own grid layout; the grids and their last-cell markers stay exactly as easySoft wrote them for the add-NET-2 case.
- Rejected: NET-ID 5 with a new grid copied from the spare grid ("Unerwartetes Dateiformat"); its last cell mixed up=1 and down=1, which no easySoft file has.
- Last-cell marker rule (found with the controlled saves A/B/D/E/G7/G8, holds for every easySoft-written multi-grid file and is violated by every file easySoft rejected): in the last 48-byte window of a grid, the word `w[2 + skipped]` is 1 and all others of `w[2..7]` are 0, where `skipped` is the number of slots skipped before the next grid (gap = 4 + 4 * skipped). 0 skipped = w[2] (up), 1 = w[3], 2 = w[4], 3 = w[5], 4 = w[6] (G7, NET-IDs 1 and 7), 5 = w[7] (G8, NET-IDs 1 and 8). The last grid of the file has all zeros. Read as a stream this is the per-slot flag dword of the next occupied slot following the zero flags of the skipped slots; the 1 lies inside the nominal last window because the real data of the last trailing object is shorter than 48 bytes. The earlier reading as one-hot up/down/left/right flags was wrong for 4 and 5 skipped slots.
- Slot table is indexed by slot: entry slot-1 is 63 when a grid for that slot exists (E: grids for slots 1, 2, 5 give `63 63 0 0 63 0 0 0`).
- Total of all inter-grid gaps plus the run between the last grid and the first device record is constant (A 8216 with one grid; B 8212+4; E 8200+16).
- Spare grid: easySoft writes an empty grid at the lowest unused NET-ID only when that NET-ID is lower than the highest used one (E {1,5}: spare slot 2; B {1,2} and A {1}: none).

### Controlled saves (all written by easySoft, nothing else changed)

| File | Devices | Grids (slots) | Notes |
|------------------|----------------------|------------|------------------------------------------------|
| A-base | one device, NET-ID 0 (standalone) | 1 | |
| B-add-net2-empty | NET 1, NET 2 | 1, 2 | Against A: first device NET-ID 0 -> 1 (record offset 174), gap 4 + second grid, table entry, second 939-byte record appended, marker up=1 in grid 1. Nothing else changes. |
| D-remove-net2 | one device, NET-ID 0 | 1 | B minus device 2 is byte-identical to A except for a longer tail table (+3840 bytes, editor state). Removing a station leaves no residue. |
| E-add-net5-empty | NET 1, NET 5 | 1, 2 (spare), 5 | Against B: NET-ID 5, grid 2 is the spare, gap 12 before the grid of slot 5, marker left=1 in grid 2, marker up=1 in grid 1. Device record byte 798 is 0x20 in B and 0 in E (unexplained, harmless in N5c). |

Writer recipe for adding a station: set the first device record NET-ID to 1 if it was 0, append a 939-byte record with the new NET-ID, add a grid for the new slot (and the spare grid by the rule above), set the slot table entries, set gaps to 4 + 4 * skipped slots, set the last-cell markers by the rule above, keep the total of gaps and pre-record run constant. Accepted by easySoft: N2b and N5c (built before A/B/D/E existed, same result as the recipe).
- Accepted: a Strompfad I01 -> Q01 written into the grid of the hand-built device NET-ID 5 (copy of the cell words of an easySoft-written rung; contact type 1 number 1, seven connection cells, coil type 3 number 1 at cells 9 to 17 of the grid) opens in easySoft and shows in the circuit view; the same on NET-ID 1 as control. Re-save and re-import round trip pending.
- Round trip (easySoft re-save of the hand-built file `H5-net5-circuit.e60`): easySoft opens it without a repair dialog, keeps the rung I01 -> Q01 on NET-ID 5 and writes a file of identical size. Differences: header stamps (bytes 76-79, 466-467), word 8 changes from 0 to 1 in every cell of the spare grid and of the empty cells of the new grid (grids touched by easySoft carry word 8 = 1), one word in the last cell of grid 1, two bytes of the new device record (record offset 52: 0 -> 2, record offset 116: 1 -> 0) and the tail table (editor state). The viewer reads the original and the re-saved file identically (NET-IDs 1 and 5, one rung on NET-ID 5).
- Viewer note: `parseProject` lists a device with NET-ID > 1 and the unlinked flag only if its circuit has at least one rung, so a new device without Strompfade is not listed (N5c shows 1, 3, 4, 7).

### Annotation lists (checked on all 151 local files)

After the last grid come the annotations of all 8 slots, occupied or not: per slot 257 flag dwords (the array of annotation objects of the slot). Flag 0 = no object, flag 1 = object follows (CString text, left, top, right, bottom, centered, bold, italic, row as 32-bit values). The array index is only the creation order, the row is stored in the object. The first list starts 36 bytes before the nominal grid end (the last object of the grid is 36 bytes shorter than its 48-byte window) plus 4 bytes for every empty slot behind the last grid; the last list ends exactly at the first device record (151 of 151 files). Hence the older rule "gaps plus run = 8216" is only the special case without annotations: the run is 8188 + 4 * (empty trailing slots) + the bytes of the annotations. The viewer read these lists only for files with one or two grids before; the Haus project has an (emptied) annotation on slot 8 that was missed. Frame of an annotation: always the full plan width of the device type (1404 annotations in 151 files: 36 to 734 for easy800 with 9 columns, 31 to 573 for easy500 with 7 columns, wider pairs such as 43 to 921 and 38 to 806 for other families), so the viewer's full-width drawing matches the data. One-line height 21, top 100 + 78 * (row - 1). No file has two annotations on one row.

Accepted by easySoft (opened, drawn correctly): W6 (NET 5: contactor, impulse relay, set SM01, reset RM01, negated contact, two parallel contacts, comments normal/bold/italic), W7 (comments on NET 5 and NET 7, station added after the first comment) and W8 (comment on the single device, NET 8 added afterwards). Not yet tested in easySoft: re-save of these files.

Accepted by easySoft: W9 and W10 (operand names). A name is stored twice, as text of the cell behind the operand (column 1 for the contact, column 9 or 7 for the coil) and as entry (station = slot, code = number << 9 | type, CString) in the name table at the end of the file. The table starts with seven 0xff bytes, a zero dword, a version dword (1 in files easySoft saved without edited names, 2 in older saves), a 16-bit count and the entries; a new project has count 0. Compact devices (easy500/700) use 7 columns and 128 rows; the writer takes this from the model name (W11: easy500 sample plus a new rung in row 62; easySoft prints it with names and comment).

### Writer in `console.js`

`addProjectStation(buffer, netId)` and `addProjectRung(buffer, netId, rung)` (JavaScript, next to `parseProject`) implement the recipe above on a loaded project; no template file is needed. Examples: `examples/e60/`. Adding NET-ID 2, 5, 7 and 8 to the one-device file A reproduces the easySoft files B, E, G7 and G8 byte for byte except for header stamps, word 8 normalisation of grid cells (0 -> 1, easySoft does it on save), record byte 798 (uninitialised memory in easySoft's record) and the editor-state tail. Rules used: zero run between the last grid and the first record = old run + old gaps - new gaps (it must be all zero, so the annotation lists are copied unchanged and moved with the last grid); records are copied from the newest one (NET-ID, x/y position, ordinal, newest flag at +76 after the model string, +490 and +758 cleared); the zero run in front of the parameter sets loses 4 bytes per added device.

`editProjectOperand(buffer, netId, row, col, operand)` changes an existing operand in place (type, number, negation, coil function; the cell words keep their size). The name in the cell behind the operand and the name table entry follow the new operand; a given `label` is written to both. `setProjectComment(buffer, netId, row, text)` replaces the text of a row comment (frame and style stay), removes it for an empty text, or adds one in the first free annotation list entry. Both were checked by parsing the result again, not yet by opening it in easySoft.

Rung layout (read from easySoft files, one rung per row, rungs in consecutive rows): contact in column 0 (word 7 type, word 8 number, word 9 negated), column 1 holds the branch flags (word 2 up for every row after the first, word 3 down for every row but the last, word 4 left, word 5 right for the first row only), columns 2-7 of the first row left and right, coil in column 8 (word 7 type, word 8 number, word 10 function). Parallel contacts take one row each, the coil sits in the first row. Hand-built cells carry word 8 = 1 only where written. Labels and comment strings are not written.

## Open questions

- How other easySoft versions and device families locate and frame the comment table.
- Whether the field at `+72` identifies network participation in a project with only selector 0 in the comment table. A controlled easySoft save with only NET-ID 1 and a matching standalone save would help verify this.
- Whether other easySoft versions and device families use the same slot table and grid framing.
- How network comment selectors and the remaining operand codes are encoded in general.
- Whether an occupied slot with an empty grid represents a reserved slot, a removed device, or another configuration. A controlled save before and after removing and re-adding a device could distinguish these cases.
- How annotation lists with missing earlier slots or additional network devices are framed.
- What the six bytes after the comment table description represent.

### Device record length (variable)

A device record starts with the dword 1 and the model CString. Let `base` be the record start plus the model CString length (including its header) plus 8 plus 12. The record contains five CString fields that are empty (`ff fe ff 00`) in most projects:

| Field | Position | Seen in |
|---|---|---|
| 1 | `base + 44` | `net2-texts.e60` (easySoft loads it, shows nothing) |
| 2 | end of field 1 + 242 | `net2-texts.e60`; in the easy500 samples it holds the program name, e.g. `3-beltconvey` |
| 3 | end of field 2 + 444 | `net2-texts.e60` |
| 4 | end of field 3 + 112 | `net2-texts-45.e60`; in a three-device project it holds `8-<program name>` (NET-ID, `-`, program name) |
| 5 | directly behind field 4 | `net2-texts-45.e60` |

Fields 4 and 5 only exist in files from newer easySoft versions (build 3001 and later in the samples). Behind field 5 follow 25 more bytes that are identical in all 220 samples of that kind: the word `0x2711` (10001), 23 further bytes and then the next record or the zero run. The dword directly before field 4 is `2` in all of them. Older files (the easy822 samples) end the record 24 bytes behind field 3, without fields 4 and 5.

The record grows by exactly the bytes of the texts: with empty texts it is 939 bytes (model of 14 characters), `net2-texts.e60` has 991 bytes for the second record. The model CString length differs from record to record (`EASY 819-AC-RC` and `EASY 819-AC-RCX` in one project), so every distance is counted per record. easySoft loads the examples without complaint, but shows none of the texts in the network view or in the printed device documentation. easySoft writes an old-format record back as 939 bytes when it saves the project (observed by re-saving the easy822 samples).

Device name: a fixed buffer of 17 UTF-16 characters (34 bytes, NUL-terminated) at record start + model end + 88; the next field follows directly behind it. All 42 named devices in the local samples, including the 822 records, have at most 16 characters; 34 samples have an empty name. `addProjectStation(buffer, netId, { name })` writes it (empty by default, at most 16 characters).
