# Requirements for later phases

## Phase 3: enhancement
- Filters and sliders are settings on the page, like its outline. `DocumentRepository.setOutline` shows the
  pattern: write a new image file under the next revision, point the database to it, delete the old one.
- `PageProcessor.crop` is the place to add them, after flattening.

## Phase 4: documents
- Deleting pages and documents already works, with a question first. This phase replaces the question with
  undo.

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
