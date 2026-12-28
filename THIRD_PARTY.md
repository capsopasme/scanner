# Third-party components

| Component | License | Used for |
|---|---|---|
| [OpenCV](https://opencv.org) 5.1.0 | Apache-2.0 | Image processing, and running the corner network |
| [DocAligner](https://github.com/DocsaidLab/DocAligner) LCNet100 | Apache-2.0 | Finding page corners |
| [Material Symbols](https://github.com/google/material-design-icons) | Apache-2.0 | Icons |
| AndroidX, Jetpack Compose, CameraX, Room | Apache-2.0 | App framework |
| Dagger Hilt, Coil, Kotlin, kotlinx libraries | Apache-2.0 | App framework |

## The DocAligner model

`core/vision/src/main/assets/models/docaligner_lcnet100.onnx`, 4,767,987 bytes, SHA-256
`f4117b786e3a18470f3865c93f3c2bd69d9b998edd60f385574a5c665e79594e`.

The authors host it on Google Drive. This copy comes from
[kittypdf/DocAligner-ONNX](https://huggingface.co/kittypdf/DocAligner-ONNX), which describes it as an
unmodified mirror. A unit test checks that the file still has this hash.
