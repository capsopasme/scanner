# Requirements for later phases

## Phase 5: OCR and search
- PP-OCRv6 **small**, run by OpenCV like the corner network. Accuracy matters more than size; an APK of about
  48 MB is fine.
- Index Chinese text per character, so that two-character words are found.
- The search field looks at titles, folders and tags, and compares them in memory (`DocumentSearch.kt`). Recognized
  text is too much for that and needs an index, but the same words should find both.
- Pages are often photographed sideways or upside down. The text model can tell which way is up; use it to
  set `PageEdit.quarterTurns` for new pages.

## Phase 6: export
- **The invisible text layer must work for Chinese.** Use a Type0 font with a CIDFontType2 descendant,
  Identity-H encoding and a complete `ToUnicode` CMap, so that text can be searched and copied without
  garbled characters. Test it by extracting the text again with PDFBox and pdfium, including characters
  outside the Basic Multilingual Plane.
- Black-and-white pages are already exported as 1-bit images (`PdfWriter.addBilevelPage`). Keep it that way.
- Uninstalling deletes all scans, so this phase adds backup to, and restore from, a file.
