# How text is read

1. **Find lines.** The PP-OCRv6 *small* detection network marks text on a copy of the page 1280 pixels long.
   Each marked area becomes a box, which may be slanted or sideways.
2. **Read lines.** The recognition network reads each box, cut out of the full page. It knows 18,708 characters:
   simplified and traditional Chinese, English, Japanese and most languages with Latin letters. Along with each
   character it says where in the line it is, so words can be marked and selected on the page.
3. **Put them in order.** From top to bottom, except that columns of running text are read one after the other.
   Short entries side by side, as in tables and receipts, stay in their rows (`ReadingOrder`).

Both networks run on OpenCV, like the one that finds pages. Their results are the same as with ONNX Runtime, to
within 0.00002.

## Accuracy

Measured with the app's own code on 68 pages of [OmniDocBench](https://github.com/opendatalab/OmniDocBench),
81,000 characters: books, magazines, newspapers, exam papers, reports and handwritten notes. The pages (for research
only) were used for measuring and are not part of this repository. Spaces and the look of punctuation do not count.

| | Wrong characters |
|---|---|
| All pages | 1.5% |
| Books | 0.4% |
| Handwritten notes in Chinese | 1.7% |
| Chinese newspapers | 3.3%, a good part of which are mistakes in the reference |

Not counting newspapers, 95% of passages follow each other in the right order; with them, 91%.

Looking for lines at 1600 pixels finds a little more small print, but takes 470 MB of memory instead of 290 MB.

## Which way is up

New pages are turned so that their text is upright (`PageOrientation`). The app reads up to six lines both ways round
and compares how sure the network is; when it is not clearly more sure one way, the page stays as it is. Upright pages
are settled after two lines.

| | |
|---|---|
| 68 pages, each turned in all four directions | 272 of 272 right |
| 180 real photos ([fairscan-dataset](https://github.com/pynicolas/fairscan-dataset)) | 105 turned, all of them rightly. A few that should have been turned were left alone, such as sheet music and handwriting. |

Chinese written in columns looks like a page on its side. Single characters tell the difference: on a page that lies
on its side, they do too. Pages in columns that are photographed sideways are not always recognized.

## In the background

Pages are read one at a time after they have been saved, the newest first, and again when they have been cropped or
turned. Another filter does not move the text, so it is not read again. Nothing is read while the camera is open or
the phone is warm, and the networks are let go when there is nothing left to do.

The networks are loaded shortly after the camera opens, so that the first page does not take longer than the others,
and let go 15 seconds after they were last needed. An export reads the pages it needs at once, even on a warm phone.

This only happens while the app is running: Android offers no other way that works without further permissions. What
is left is read when the app is opened next.

## Searching

`FoldedText` leaves out what should make no difference: capitals, accents, the width of characters, line breaks, and
spaces between Chinese characters. A search compares that with every page (`PageTextDao.find`), and with titles,
folders and tags. All words have to be found, but not in the same place.

There is no index, on purpose. An index knows whole words, or their beginnings. It would miss 合同 in the middle of a
sentence, unless every character counted as a word, and "agreement" in "theagreement", which is how recognized text
sometimes comes out. Searching 10,000 pages of 1,500 characters without one takes 40 ms on a computer.
