# Third-party components

| Component | License | Used for |
|---|---|---|
| [OpenCV](https://opencv.org) 5.1.0 | Apache-2.0 | Image processing, and running all networks |
| [DocAligner](https://github.com/DocsaidLab/DocAligner) LCNet100 | Apache-2.0 | Finding page corners |
| [PP-OCRv6](https://github.com/PaddlePaddle/PaddleOCR) small | Apache-2.0 | Finding and reading text |
| [Material Symbols](https://github.com/google/material-design-icons) | Apache-2.0 | Icons |
| AndroidX, Jetpack Compose, CameraX, Room | Apache-2.0 | App framework |
| Dagger Hilt, Coil, Kotlin, kotlinx libraries | Apache-2.0 | App framework |

## The DocAligner model

`core/vision/src/main/assets/models/docaligner_lcnet100.onnx`, 4,767,987 bytes, SHA-256
`f4117b786e3a18470f3865c93f3c2bd69d9b998edd60f385574a5c665e79594e`.

The authors host it on Google Drive. This copy comes from
[kittypdf/DocAligner-ONNX](https://huggingface.co/kittypdf/DocAligner-ONNX), which describes it as an
unmodified mirror. A unit test checks that the file still has this hash.

## The PP-OCRv6 models

Unmodified copies of the ONNX files PaddlePaddle publishes, in `core/vision/src/main/assets/models`:

| File | Source | Bytes | SHA-256 |
|---|---|---|---|
| `ppocrv6_small_det.onnx` | [PP-OCRv6_small_det_onnx](https://huggingface.co/PaddlePaddle/PP-OCRv6_small_det_onnx) | 9,880,512 | `d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e` |
| `ppocrv6_small_rec.onnx` | [PP-OCRv6_small_rec_onnx](https://huggingface.co/PaddlePaddle/PP-OCRv6_small_rec_onnx) | 21,159,378 | `5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634` |

`ppocrv6_small_rec.txt` holds the characters from `character_dict` in the second model's `inference.yml`, one after the
other.
