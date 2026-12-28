# Requirements for later phases

## Phase 2: capture and crop
- Auto-capture when the outline is steady: `OutlineTracker` already holds the outline, and needs to report
  for how long it has barely moved.
- Batch mode keeps the camera open and shows a running count.
- Editing corners uses `Page.original` and `Page.outline`; `PageProcessor` needs a variant that takes a given
  outline instead of searching for one.

## Phase 5: OCR and search
- PP-OCRv6 **small**, run by OpenCV like the corner network. Accuracy matters more than size; an APK of about
  48 MB is fine.
- Index Chinese text per character, so that two-character words are found.

## Phase 6: export
- **The invisible text layer must work for Chinese.** Use a Type0 font with a CIDFontType2 descendant,
  Identity-H encoding and a complete `ToUnicode` CMap, so that text can be searched and copied without
  garbled characters. Test it by extracting the text again with PDFBox and pdfium, including characters
  outside the Basic Multilingual Plane.
- Store black-and-white pages as 1-bit images.
- Uninstalling deletes all scans, so this phase adds backup to, and restore from, a file.
