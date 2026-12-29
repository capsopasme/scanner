# Testing

| Where | What |
|---|---|
| `src/test` | Logic, database, PDF output (reopened with Apache PDFBox), and screenshots of every screen |
| `core/vision/src/sharedTest` | Detection, filters and straightening on drawn photos where the right answer is known |
| `core/vision/src/sharedTest/.../TextTest` | Text, its places, and orientation on drawn pages |
| `core/vision/src/androidTest` | That previews look like the pages that are saved; Chinese text in rows and columns |
| `core/data/src/test/.../MigrationTest` | Databases exactly as earlier versions left them, built from the recorded schemas |
| `core/data/src/test/.../BackupsTest` | Backups from this and older versions, damaged, cut short, foreign and malicious ones |
| `app/src/androidTest` | Single and batch scans, corners, filters, turns, retake, import, PDF, page order, folders, text recognition, search, copying, undo, export and backup, with an emulated camera |
| `.github/scripts/smoke_test.py` | The same path through the shrunk release build, by tapping the screen |

Screenshots are written to `build/outputs/screenshots` of each feature module and uploaded by CI.

On Android 14 and later, the device tests also run Google's Accessibility Test Framework on every screen they come
across. It looks for missing names, small touch targets and weak contrast, and any error fails the test. Robolectric
cannot do that.

## Vision tests without a phone

OpenCV publishes no desktop build for Java, so on a computer the vision tests are skipped unless you point
them at one:

```sh
curl -L https://github.com/opencv/opencv/archive/refs/tags/5.1.0.tar.gz | tar xz
cmake -S opencv-5.1.0 -B opencv-build -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
  -DBUILD_LIST=core,imgproc,imgcodecs,dnn,java -DBUILD_TESTS=OFF -DBUILD_PERF_TESTS=OFF -DWITH_IPP=OFF
ninja -C opencv-build opencv_java
OPENCV_DESKTOP_LIB=$PWD/opencv-build/lib/libopencv_java510.so ./gradlew :core:vision:testDebugUnitTest
```

CI runs them on emulators with the library the app ships.
