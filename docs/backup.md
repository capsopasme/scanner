# Backup and restore

Uninstalling the app deletes all scans, and there is no server that has a copy. A backup is one file with everything.
It is **not encrypted**, and the app says so before making one.

## The file

A ZIP file without compression, which any computer can open:

```
scanner.db                     a copy of the database, always first
pages/<page id>/original.jpg   the photo
pages/<page id>/page-2.jpg     the page as it looks now
pages/<page id>/page-2.png     black-and-white pages only
```

The database is copied with `VACUUM INTO`, together with the list of pages, before anything else can be written to it.
Files of pages are not replaced or removed until the backup is done. What was deleted is not in it, even if it could
still be brought back.

## Restoring

- Documents that are here already stay as they are, whatever the backup has. Restoring twice does no harm.
- Folders and tags are matched by name.
- Everything is unpacked into a folder of its own first. Documents are only added once that is done, so cancelling or
  running out of storage changes nothing.
- Backups from older versions are brought up to date by the same migrations as the app's own database. Those from newer
  versions are refused, with the advice to update.
- Each file has a checksum. A damaged one costs a page, not the backup, and the user is told how many pages are missing.
- Names in the file are never used as paths. Only files of pages that are in the database are unpacked, and only if the
  page's id is made of letters, digits and dashes.

Both run while the app is open and keep the screen on. Going on in the background would take another permission.
