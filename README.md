# Scanner 扫描

A document scanner for Android that never goes online. It finds the page in the viewfinder, straightens
it, removes shadows, reads the text and makes a PDF, all on the phone. The only permission it has is the
camera; the build fails if a library tries to add another.

安卓文档扫描应用，所有处理都在手机上完成。唯一的权限是相机，没有联网权限。

## Status

| Phase | Contents | |
|---|---|---|
| 1 | Live edge detection, shutter, light, automatic crop, document list, PDF sharing, CI | ✅ |
| 2 | Auto-capture, batch mode, corner editing with a loupe, retake, gallery import | ✅ |
| 3 | Five filters, brightness, contrast, rotation, automatic straightening | ✅ |
| 4 | Page reordering, folders, tags, search by name, rename, undo | ✅ |
| 5 | On-device OCR for Chinese and English, copying text, search inside pages, turning pages upright | ✅ |
| 6 | Page sizes, quality, JPEG/PNG, searchable PDF, backup, performance and accessibility | ✅ |

## Install

Open the latest green run under **Actions** and download `scanner-<version>.apk`. It is built for
arm64 phones with Android 10 or later.

## Build

JDK 21 and the Android SDK (platform 37.2) are needed.

```sh
./gradlew :app:assembleDebug        # app for a phone or an emulator
./gradlew lint test                 # static checks, unit tests, screenshots
./gradlew connectedDebugAndroidTest # on a connected device
```

Release builds are signed with the key in these repository secrets, and with the debug key when they
are missing: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.

## Structure

```
app               navigation, manifest, signing, permission check
core/model        plain Kotlin types
core/data         database, page files, export, backup
core/vision       page detection, flattening, filters and text recognition (OpenCV)
core/pdf          PDF writer, plain Kotlin
core/ui           theme, icons, names of filters, the page outline, large text
feature/scan      camera screen: auto-capture, batch mode, import
feature/editor    corner editor, filters and rotation
feature/library   document list, search, folders and tags, document and page overview
feature/reader    one page close up, selecting and copying its text
build-logic       settings shared by all modules
```

Features depend on core modules and never on each other. Every screen, and every dialog that does more than ask, has
one view model with one state.

More: [how pages are detected](docs/detection.md), [how they are cleaned up](docs/enhancement.md),
[how text is read](docs/text.md), [how documents are kept](docs/documents.md),
[how they are exported](docs/export.md), [backup and restore](docs/backup.md), [testing](docs/testing.md),
[third-party components](THIRD_PARTY.md).
