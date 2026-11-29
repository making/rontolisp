# k92. java.time: the eras and months of a calendar of the program's own in a type a JDK has words for

Difficulty: Medium

**Read `.kb/java-frontend-provenance.md` first**, and `.kb/java-frontend.md`, "java.time: a
calendar of the program's own" and "java.time: the weeks of a calendar of the program's own"
(the weeks, the Julian days and `appendChronologyId` / `appendChronologyText` are done).

A calendar whose `getCalendarType()` is one of the five other types a JDK has CLDR's words for
writes its eras as numbers here (`Texts.eraWords`), where a JDK writes them in that type's words,
and the Islamic types their months too. `.todo/artefacts/k92-weeks-julian-days-chronology-id/Eras.out`
(JDK 25.0.5.1, `en_US` and the root): `buddhist` `BE`/`BC`; `japanese` `Meiji` for era 1 and `CE`
for 0, narrow `M`; `roc` `Minguo`/`B.R.O.C.` in `en_US` but `R.O.C.`/`Before R.O.C.` in the root;
`islamic`, `islamic-umalqura`, `-civil`, `-tbla`, `-rgsa` `AH` and an empty era 0, months
`Muh.`/`Muharram`, narrow and stand-alone as there. `EraRead.out`: a calendar read
(`appendChronologyId`) changes the words the rest of the text is read in.

To do: probe each type's eras over every era value a program's `eraOf` can give (Japanese's
beyond `Meiji`), each style, writing and reading, leniently and case-insensitively, in each kind
of locale the library has (`Texts.kind`) and a foreign one; take the words into the data with
the Unicode (CLDR) entry of `THIRD-PARTY-NOTICES.txt` (`ThirdPartyNoticesTest`); pay only where
a program makes a calendar of its own (`Texts.ownCalendars()`).
