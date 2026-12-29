# Requirements for later phases

## Phase 6: export
- **The invisible text layer must work for Chinese.** Use a Type0 font with a CIDFontType2 descendant,
  Identity-H encoding and a complete `ToUnicode` CMap, so that text can be searched and copied without
  garbled characters. Test it by extracting the text again with PDFBox and pdfium, including characters
  outside the Basic Multilingual Plane. `PageText` has the lines, their boxes and the place of each character.
- Black-and-white pages are already exported as 1-bit images (`PdfWriter.addBilevelPage`). Keep it that way.
- Uninstalling deletes all scans, so this phase adds backup to, and restore from, a file.
