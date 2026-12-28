# Testing

| Where | What |
|---|---|
| `src/test` | Logic, database, PDF output (reopened with Apache PDFBox), and screenshots of every screen |
| `core/vision/src/sharedTest` | The whole vision pipeline on drawn photos with known outlines |
| `app/src/androidTest` | A scan from the empty library to a PDF, with an emulated camera |
| `.github/scripts/smoke_test.py` | The same path through the shrunk release build, by tapping the screen |

Screenshots are written to `build/outputs/screenshots` of each feature module and uploaded by CI.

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
