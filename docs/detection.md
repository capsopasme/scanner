# How pages are detected

1. **Propose.** The DocAligner LCNet100 network marks likely page corners on a 256 × 256 copy of the
   image. Every way to join four of them is a candidate outline. Four-sided shapes found from edges and
   brightness are candidates too.
2. **Choose.** Each candidate is scored by how much of its sides lies on real edges, how corner-like its
   corners look, and its size (`OutlineFinder.score`).
3. **Refine.** Each side is moved onto the nearest edge with sub-pixel precision, first on a 640-pixel
   copy and, for photos, once more on a 1600-pixel one. The second step may only fine-tune.

The network's four outputs (top-left, top-right, …) are merged into one map. On a page turned by about
45° it cannot tell them apart, and trusting its labels loses the page.

## Accuracy

Measured with the app's own code on the 180 validation photos of
[fairscan-dataset](https://github.com/pynicolas/fairscan-dataset) v2.1, which is deliberately hard: open
books, dark covers, hard shadows, white paper on white tables. The photos (CC BY-NC-SA) were used for
measuring only and are not part of this repository. "Accurate" means that the outline and the true page
overlap by more than 90% (intersection over union).

| | Accurate | Clearly wrong (< 80%) |
|---|---|---|
| Network alone, as published | 62% | 7% |
| Photo, this app | 81% | 9% |
| Live preview, first frame | 67% | 8% |
| Live preview, within four frames | 76% | 13% |

Two findings are built into the code:

- **Looking at the image in four directions** finds pages that are missed in one. A photo is checked in
  all four; the live preview tries the next direction after each miss, which costs nothing extra.
- **The network needs crisp input.** Live frames of 1024 × 768 give 67% where 640 × 480 gives 57%, at the
  same speed, because everything is shrunk before any real work starts.

## Taking photos automatically

`AutoShutter` takes the photo once no corner has moved by more than 1.8% of the picture for 0.8 seconds.
The page must also cover at least 12% of the picture and not be cut off by its edge.

The limits come from a simulation: real photos were moved the way a hand sways and drifts, and the app's
detector ran on every frame (90 photos held still and 30 moving past, three seconds each).

| Movement allowed, for 0.8 s | Taken within 3 s | Outline accurate | Clearly wrong | Taken while moving |
|---|---|---|---|---|
| 1.2% | 28 of 90 | 93% | 7% | 0 of 30 |
| **1.8%** | **54 of 90** | **89%** | **6%** | **0 of 30** |
| 2.5% | 59 of 90 | 86% | 11% | 0 of 30 |
| 1.8%, forgiving one stray outline | 63 of 90 | 82% | 13% | 0 of 30 |

Waiting for stillness also filters out bad outlines, because wrong ones tend to jump around. That is why a
stray outline starts the wait again: forgiving it doubles the share of wrong crops.

After a photo, nothing is taken until the scene has changed, so one page is never taken twice. The scene is
reduced to 16 by 12 brightness averages, corrected for exposure. Hand sway changes them by up to 6 levels;
moving to another page changes them by at least 11, and usually more than 20. The limit is 12.

All of this is calibrated on simulated movement. The constants in `AutoShutter` are the place to adjust how
eager it feels in the hand.

## Staying cool

`AnalysisThrottle` starts at most ten detections a second and rests 1.5 times as long as each one took, so
detection uses at most 40% of its thread. The rate drops as Android reports the phone getting warm, and
detection stops altogether before the system would slow the camera down. Frames that are not analysed are
dropped before their pixels are read, and when the phone stands still one check a second is enough.

The outline itself is animated at the display's rate, so ten updates a second still look smooth.

## True proportions

A tilted phone makes an A4 sheet look too short. `PageGeometry` undoes this using the lens's focal length
from the photo's EXIF data (Zhang and He, 2007), then rounds to A4 or Letter when within 2%.
