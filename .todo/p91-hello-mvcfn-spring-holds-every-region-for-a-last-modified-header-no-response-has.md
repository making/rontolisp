# p91. hello-mvcfn-spring holds every region for a `Last-Modified` header no response has

Difficulty: High

Found while measuring p77 (2026-12-25; `.kb/startup-image.md`, "The tz data is whole although no
request names a region" and "What the regions cost the three"). The Worker of
`examples/cloudflare-workers/hello-mvcfn-spring` holds every region of the tz database: 31,428 B raw / 28,092
gzip -9 against a build noting none, about 27,800 / 24,700 since the tables got smaller, of a
module of some 600,000 / 386,000. After the start-up's fold one chain reaches them:
`AbstractServerResponse.writeTo` asks `headers().getLastModified()`, and
`HttpHeaders.getFirstZonedDateTime` reads the header by patterns naming `zzz`. The other two
Spring Workers hold them for tables asked for a type (`PropertyEditor`, `Converter`, Jackson's
deserializers) and are not this item's.

- **The whole of it** needs the fold to know that the map of a response's `HttpHeaders` is never
  given the key. Every `HttpHeaders` map is one to it (`DEPTH`), and a request's are given keys
  the host names. Measure first what telling the maps apart by the place that makes them costs
  the walk (contexts, joins, wall time: `.fold.stats`), and what else it would drop: the ETag's
  and the ranges' reading hang on the same maps.
- **The names in full** (`ZoneNames.fulls0`, 22,954 characters, 5,214 B of the packed data) are
  a table of their own, and the reached patterns read short names alone, but the fold does not
  know the style `ZoneName.read` is asked for: the start-up does not initialize `HttpHeaders`,
  the first request does and makes its formatters there. Either way in is a question of its own:
  what a start-up may initialize ahead of its first use, or a note that tells `zzzz` from `zzz`
  where no pattern of the program is computed (`JavaLowering.namesPattern`).
- Whether a table is in a module is looked for in its memory after the start
  (`Central European Summer Time`), since the data is packed.
