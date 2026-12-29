# How documents are exported

| | PDF | JPEG, PNG |
|---|---|---|
| Files | one for each document | one for each page |
| Page size | as scanned, A4 or Letter; turned for pages that are wider than high | – |
| High | the stored files, unchanged | JPEG: unchanged. PNG: the same pixels |
| Medium | at most 2340 pixels long (200 dpi on A4), JPEG 80 | the same |
| Small | at most 1640 pixels long (140 dpi), JPEG 60 | the same |
| Black-and-white pages | always 1 bit per pixel, which is sharp and small as it is | PNG: 1 bit |

On 17 pages from books, papers and newspapers, a page took 530 KB in High, 380 KB in Medium and 170 KB in Small.
A smaller copy that turns out larger than the stored page is thrown away.

Shared files are in the cache for at least a day, because the app that gets them may read them later. Saving needs no
permission: PDFs go where the user says, and pictures into `Pictures/Scanner` through the media store.

## Text that can be searched

The text is written over each page in rendering mode 3, which draws nothing. This is what makes it work for Chinese:

- One Type 0 font with a `CIDFontType2` descendant and `Identity-H` encoding is used for every script. Characters are
  numbered in the order in which they first appear, so there is no table that could lack one.
- `ToUnicode` says which character each number stands for, in UTF-16, so characters outside the Basic Multilingual
  Plane work as well.
- The font is embedded and has two glyphs (`GlyphlessFont`, less than 1 KB). Its glyph for text has an outline without
  an area: PDFium skips characters that have no size at all.
- Each word, and each run of Chinese characters, is placed by itself and stretched to where the recognition found it.
  Marks therefore lie on the print, also on pages where it runs sideways.

Pages that have not been read yet are read before the export, ahead of all others.

On the same 17 pages, Poppler returned all 30,511 characters without a difference. PDFium, which Chrome and Android
use, differed in 27: hyphens at line ends, which it treats in its own way, and two changes of order. The tests extract
text with PDFBox, and on a phone or emulator with Android 15 or later with Android's own reader.
