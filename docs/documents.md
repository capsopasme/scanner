# How documents are kept

## Folders and tags
A document is in one folder at most and can have any number of tags. Deleting either never deletes a document.
Names are unique regardless of case, and making one that exists already returns the existing one.

While a folder is chosen in the library, new scans and imports go into it. The scan button says so.

## Search
All words must be found somewhere in the title, the folder's name or the tags; parts of words count, so Chinese
needs no word boundaries. Accents, capitals and full-width letters make no difference. This runs in memory on the
list that is on the screen anyway.

## Order of pages
Pages have a position within their document. Dragging changes a local copy of the order, which is saved once when
the page is let go. Pages that are not in the saved list, because they arrived from the camera or were deleted in
the meantime, keep their places.

Screen readers offer "Move earlier" and "Move later" for each page instead of dragging.

## Deleting
Nothing asks "are you sure?". What is deleted disappears at once and can be brought back for 8 seconds, or longer if
the phone's accessibility settings ask for more time.

1. `deleted_at` is set. All queries skip such rows, and the files stay.
2. Rows and files are removed when the time is up, when something else is deleted, or when the app starts next.

The app being closed in between therefore loses nothing by accident, and leaves nothing behind either.
Deleting the only page of a document deletes the document.
