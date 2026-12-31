# What `java.util.zip`'s decompressors do, and the ground of each line

Grounds are of three kinds, and a behaviour with none is not implemented:

- **page**: the Java SE 25 API page of the class, by member;
- **RFC**: 1950 (zlib), 1951 (DEFLATE), 1952 (gzip), by section;
- **probe**: a line of a `.out` here, printed by the `.java` of the same name on a JDK 25.0.5.1 (`javac X.java && java X`).

## `InflaterInputStream`

| # | Behaviour | Ground |
|---|---|---|
| 1 | Three constructors; without a size the buffer holds 512 octets | page, constructors; Beneath "constructor 0", "constructor 1": `read(0,512)` |
| 2 | A null stream or decompressor is a `NullPointerException`, before a size of 0 or less, `IllegalArgumentException` "buffer size <= 0" | page, constructor's Throws; Checks "constructors"; Streams "a null inflater and size 0" |
| 3 | The constructor reads nothing | Beneath "constructor 0": made, asked nothing |
| 4 | `fill()` reads up to `buf.length` octets to `buf[0]`, sets `len`, and `inf` has them afterwards | page, `fill`; Streams "fill() called by the subclass": len=21, rem=21 |
| 5 | `fill()` at the end of the stream beneath: `EOFException` "Unexpected end of ZLIB input stream", `len` -1 | page, `fill`'s Throws; Streams "fill() at the end", "then" |
| 6 | A read calls `fill()`, a subclass's too, when `inf` can make no octet of what it has, and again after a `fill()` that gave it nothing or a stream that answered 0 octets | page, `read` ("block until some input can be decompressed"); Streams "a fill() of the subclass", "a given inflater with input", "a stream beneath that answers no octet" |
| 7 | A read answers what one buffer makes, not all that was asked for | page, `read` ("some input"); Beneath "constructor 2": 4 octets, then 16 |
| 8 | `read(b, off, len)` refuses in this order: a closed stream (`IOException` "Stream closed"), a null array, a range outside it (`IndexOutOfBoundsException`, "Range [0, 0 + 11) out of bounds for length 10"); then `len` 0 answers 0 | page, `read`; Streams "closed: ..."; Checks "read's arguments" |
| 9 | -1 at the end of the compressed data, and where a preset dictionary is needed | page, `read`'s Returns; Streams "a preset dictionary" |
| 10 | After `inf.setDictionary` the next read goes on with the data | Streams "given it: read 100" |
| 11 | Malformed data: `ZipException` with the decoder's words. The octets the same read decoded before the fault are not answered; the next read refuses again | page, `read`'s Throws; Checks "a bad zlib header"; Streams "raw, abc then a bad block", "zlib, a bad check" |
| 12 | Input that ends early: the octets it makes, then row 5's exception at every read | Beneath "zlib, cut"; Checks "nothing, zlib" to "raw cut" |
| 13 | What follows the compressed data is left | Checks "octets behind zlib"; Streams "read 100 -> -1 ... rem=2" |
| 14 | `available()`: closed as row 8; 0 at the end of the data and where a dictionary is needed, else 1. It is 0 as soon as the last octets are out, not only after the -1 | page, `available`; Beneath "constructor 0", "zlib, cut"; Streams "a preset dictionary" |
| 15 | `read()` is `read(b, 0, 1)`, a subclass's too, the octet unsigned | page, `read()`; Streams "read() calls the subclass's ...", "the octet ff read as" |
| 16 | `skip(n)`: under 0 `IllegalArgumentException` "negative skip length", also when closed; closed as row 8, also for 0; reads through `read(b, off, len)`; ends at the end; `Integer.MAX_VALUE` at most | page, `skip`; Streams "closed: skip(-1)", "closed: skip(0)", "with skip(3) 2", "skip past an int", "skip(1) -> 0" |
| 17 | `close()` ends the decompressor the stream made, not one it was given, closes the stream beneath, once | page, constructors; Beneath "close"; Streams "given still open" |
| 18 | `markSupported()` false, `mark` nothing, `reset()` `IOException` "mark/reset not supported" | page; Streams "closed: mark", "closed: reset" |

## `GZIPInputStream`

| # | Behaviour | Ground |
|---|---|---|
| 19 | Two constructors, refusing as rows 1 and 2 | page; Beneath "size -1"; Checks "constructors" |
| 20 | The constructor reads the first member's header: ID1 ID2 CM FLG MTIME XFL OS, then FEXTRA, FNAME, FCOMMENT and FHCRC where FLG says so; time, XFL, OS and the extra field are passed over | RFC 1952 2.3, 2.3.1; Checks "a gzip header" |
| 21 | Its refusals: `ZipException` "Not in GZIP format" (ID1 ID2), "Unsupported compression method" (CM), "Corrupt GZIP header" (FHCRC); a header that is cut, or no octet at all, an `EOFException` without words | page, constructor's Throws; RFC 1952 2.3.1; Checks "a gzip header" |
| 22 | Reserved FLG bits are passed over (RFC 1952 2.3.1.2 wants an error) | Checks "reserved flags 20 40 80" |
| 23 | The trailer's CRC-32 and ISIZE are those of the member's data, else `ZipException` "Corrupt GZIP trailer"; a cut one an `EOFException` without words; cut data row 5's | RFC 1952 2.3.1; Checks "a gzip trailer"; Streams "gzip, a cut body" |
| 24 | A member's data is answered before its trailer is judged: the refusal is the next read's, and every later one's | Streams "gzip, a bad trailer", "gzip, a cut trailer" |
| 25 | A further member's data follows as if it were one stream; a read ends where a member's data does | RFC 1952 2.2; Checks "a second member of three"; Beneath "two members": 5, then 6 |
| 26 | Whether a further member is there: see below | |
| 27 | What follows a member and is no whole, well-formed header -- nothing, other octets, a header cut short, a wrong method or FHCRC, a stream beneath that fails there -- is the end of the data | Members "what follows is no member"; Streams "a second member whose header is malformed", "a stream beneath that throws" at 25 and 27 |
| 28 | A further member whose data or trailer is malformed or cut is refused as the first is | Members "a body cut at 15", "a trailer cut by 2"; Streams "a bad block in the second member"; Checks "the second's CRC-32 wrong" |
| 29 | `available()` is 0 where a member's data is out, a further member or not, else row 14 | Beneath "two members"; Streams "gzip, a bad trailer": available 0 |
| 30 | `crc`'s value is the CRC-32 of the member's octets so far, the last member's after the end and after `close()` | page, `crc`; Streams "GZIPInputStream, what a subclass sees" |
| 31 | `eos` turns true with the -1 | page, `eos`; Streams, the same |
| 32 | `GZIP_MAGIC` is 0x8b1f | page; Checks "GZIP_MAGIC" |
| 33 | A subclass's `fill()` is not called by the constructor | Streams "made ... fills=0" |

### Is there a further member?

`Members.out` holds a JDK's answers: the sizes of the two members, what the stream beneath answers `available()`, the
buffer's size, and the octets that had come past the first trailer ("at hand").

| `available()` beneath | at hand | the further member |
|---|---|---|
| 1 | any, 0 too | read |
| 0 | 0 to 18 | not read, though it is there |
| 0 | 19 and more | read |
| throws | any | the exception |

Neither the buffer (300, 512, 8192) nor the members' sizes (empty, 5, 200 octets) move the boundary. A stream beneath may
answer 0 at any time (page, `InputStream.available`: 0 is what the class itself always answers), so for one file a
JDK's result depends on where the reads of the stream beneath happened to be cut.

**Here the further member is always looked for**: the stream beneath is read until a header is whole, malformed or cut.

- RFC 1952 2.2 puts nothing between the members or after them, so nothing but the octets says whether one follows.
- One answer on the four targets: `System.in.available()` is 0 on wasm, and a rule that asked it would drop the second half
  of `cat a.gz b.gz` wherever 0 to 18 octets of it had come.
- The HTTP client's decoder has the rule already (`.kb/fetch-http.md`, "Decompression"), and it is the same decoder.
- Seen: a file whose further member a JDK drops is read whole. A stream that stays open behind a member and sends nothing
  (a socket) is waited for, where a JDK that got no 19 octets ends; a time-out set on it ends the data (row 27).

## `Inflater`

| # | Behaviour | Ground |
|---|---|---|
| 34 | `Inflater()` reads a zlib stream, `Inflater(true)` raw DEFLATE | page, constructors; RFC 1950, 1951 |
| 35 | `setInput` replaces what is unread, which counts as never read | Inflaters "input replaced by the whole again": rem=21, in=9 |
| 36 | A unit the input ends inside is read, not remaining, and goes on with the next input | Inflaters "7 octets of input", counts "octet by octet"; Checks "needed" |
| 37 | `inflate` into an array the data fills exactly also reads the end: `finished()` is true then | Inflaters "an output array the data fills exactly" |
| 38 | Asked for no octet, `inflate` reads up to the next one and answers 0; a full array is answered with the next symbol read, so a fault in that is told at once, but a distance that reaches too far back only when there is room for its copy. The counts are a JDK's at every size of the array, behind a fault too | Inflaters "no octet asked", "counts octet by octet"; Faults |
| 39 | Output that waits for room comes without further input | Inflaters "output that waits while no input is left" |
| 40 | Malformed data: `DataFormatException` with zlib's words; the octets before the fault are in the array, the counts take them and what was read; again at each call, new input or not, until `reset()` | page, `inflate`; Inflaters "a malformed stream after octets" |
| 41 | At the end `inflate` answers 0 and leaves input | Inflaters "finished", "new input without reset", "two streams back to back" |
| 42 | A dictionary: `inflate` 0, `needsDictionary()`, its id by `getAdler()`; one with another Adler-32 is an `IllegalArgumentException` without words, as is any where none is needed | page, `setDictionary`, `getAdler`; RFC 1950 2.2; Checks "setDictionary" |
| 43 | A raw stream takes a dictionary at any time, unchecked | Inflaters "a dictionary": raw |
| 44 | `getAdler()` is the Adler-32 of the output, the octets before a fault too, 1 at first, 0 of a raw stream | page; RFC 1950 8.2; Inflaters "nothing", "raw 23 of 23", "a bad check into 100" |
| 45 | An input `ByteBuffer`: `getRemaining()` is what it has now, `inflate` moves its position by what it read, a malformed stream too; one that the program moved is read from where it is | page, `setInput(ByteBuffer)`; Inflaters "input as a buffer", "the same, buffers" |
| 46 | An output `ByteBuffer` is filled from its position and moved, a malformed stream too; a read-only one is refused before the rest | page, `inflate(ByteBuffer)`; Inflaters "output buffer from its position", "the same, buffers", "inflate a read-only buffer" |
| 47 | A dictionary `ByteBuffer` ends at its limit, one refused stays | page, `setDictionary(ByteBuffer)`; Checks "another buffer", "the buffer" |
| 48 | Null and ranges: `NullPointerException`; `ArrayIndexOutOfBoundsException` "Range [2, 2 + 2) out of bounds for length 3" | Checks "Inflater's arguments" |
| 49 | Closed: `inflate`, `setDictionary`, `getAdler`, the counts and `reset` are an `IllegalStateException` "Inflater has been closed", after row 48's refusals. `finished()` and `needsDictionary()` answer as before; the input is dropped, and what `setInput` gives then only counted | page, Throws, `end`; Checks "closed"; Inflaters "closed" |
| 50 | `close()` calls `end()`; both may be called again | page, `close`, `end`; Checks "close() calls an overridden end()" |

## Checksums and exceptions

| # | Behaviour | Ground |
|---|---|---|
| 51 | CRC-32 and Adler-32 | RFC 1952 8; RFC 1950 8.2, 9; Checks "CRC32", "Adler32" |
| 52 | `update(int)` takes the low eight bits; `update(ByteBuffer)` moves the position to the limit; ranges as row 48 | pages; Checks, the same |
| 53 | `Checksum`'s default members call `update(b, off, len)`: a buffer's array once, else 4,096 octets at a time | page, `Checksum.update`; Checks "an implementor's ..." |
| 54 | The exceptions' constructors and superclasses | pages; Checks "exceptions" |

## Where the library differs from a JDK

| Here | A JDK | Why |
|---|---|---|
| A further gzip member is always read, `available()` of the stream beneath not asked | by that and the octets at hand | above |
| A zlib stream's wrong check is refused at every read | the second read says "Unexpected end of ZLIB input stream" (Streams "zlib, a bad check") | the malformed stream stays malformed, as row 40 |
| At its end a `GZIPInputStream` refuses a null array and a bad range, and answers 0 to `len` 0 | -1 to all three (Streams "at the end") | page, `read` |
| `available()` is 1 once a needed dictionary is given | 0 for good (Streams "given it") | page, `available`: data follows |
| `close()` counts when the stream beneath fails to close: the next one does nothing and a read says "Stream closed" | closes again; a read says "Inflater has been closed" (Streams "closing") | page, `Closeable.close`: mark it closed before the exception |
| `GZIPInputStream`'s constructor reads one buffer | the header's octets alone (Beneath "make") | the header is the decoder's; the octets behind the constructor are the stream's either way |
| `inf` of a `GZIPInputStream` counts headers and trailers and all members | the current member's data alone (Streams, "GZIPInputStream, what a subclass sees") | the same decoder reads them |
| A needed dictionary is taken when it is set: `getAdler()` is 1 then | its id until the next `inflate` (Inflaters "the dictionary") | page, `getAdler`: the value of the output |
| `crc` behind a malformed further header is the last member's, or that of the header its FHCRC refused | another value (Streams "a second member whose header is malformed") | page, `crc`: of the data |
| A `NullPointerException` has no words | they name its variables (Checks "setInput(null)") | |
| An array is copied by `setInput` | read at each `inflate` (Inflaters "an array changed after setInput") | the decoder keeps its input |
