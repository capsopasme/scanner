# How pages are cleaned up

A page is always made from the untouched photo, in one go: perspective, straightening and quarter turns
in a single resampling step (`PageWarp`), then the filter (`PageEnhancer`), then brightness and contrast.
All of it is stored as settings (`PageEdit`), so any of it can be changed or undone later.

| Filter | What it does |
|---|---|
| Original | The photo's colours |
| Magic color | Even light, white paper, dark ink, strong colours, a little sharpening |
| No shadows | Even light, and the paper keeps its colour |
| Grayscale | Even light, without colour |
| B&W | Ink or paper, nothing in between |

## Even light

All filters but the first divide the page by the brightness and colour that blank paper has at each spot
(`Lighting`). The hard part is telling a shadow from something dark that is printed. Two facts do it:

- **Shadows come in from outside.** Pictures and boxes have paper all around them. Filling every enclosed
  dark area up to its rim (`fillBasins`) removes print and leaves shadows.
- **Light differs from blue to yellow, never towards green or magenta.** A shadow lit by the sky is
  bluish, one lit by a lamp is yellowish. An area that is off that line is printed, even at the edge of
  the page.

Where no paper is visible, its colour is continued from the surroundings. With less than about a third of
the page blank, it is taken for a picture and only one white level is used.

**Reflections** add light instead of taking it away, so they grey the ink. Where the paper is unusually
bright and even the darkest strokes are not dark, that much is subtracted. Print that is completely
blown out cannot be brought back.

### How well it works

Measured on [fairscan-dataset](https://github.com/pynicolas/fairscan-dataset) v2.1 (CC BY-NC-SA, used for
measuring only, not part of this repository). It has the same pages photographed in different light. After
aligning them, two photos of one page should look the same. This is how far they are apart on average, in
steps of 256, over 44 pairs:

| | Mean | Median |
|---|---|---|
| Photo, white-balanced | 33.8 | 25.5 |
| Magic color | 14.0 | 13.8 |
| No shadows | 14.5 | 12.5 |
| Grayscale | 13.6 | 12.8 |

Part of what remains is imperfect alignment. The largest differences are headings so deep in shadow that
the camera recorded black.

Known limits: a shadow that crosses a printed colour stays visible inside that colour, and a dark, grey
photograph without a white border can be taken for a shadowed page. "Original" is one tap away.

## Black and white

The limit between ink and paper is set halfway between the paper and the darkest ink nearby, which is
where the edge of a blurred stroke really is, so bold print does not get bolder. Around that:

- Light text on dark areas, and dark text on coloured boxes, are recognised by what most of the
  surroundings look like.
- Pale lines next to dark text are kept if they are darker than what is right beside them. That keeps
  small grey print and staves, and also the grid of squared paper. The brightness slider moves this limit.
- In a shadow a mark has to be stronger, because brightening a shadow brightens its noise.

The decision is made at twice the resolution where memory allows. The screen shows it scaled down, with
smooth edges. The full detail goes to a PNG with one bit per pixel, which the PDF takes over without
recompressing it.

## Straightening

Text is projected at many angles; along its lines it falls into sharp bands (`TextSkew`). Turning straight
pages by known angles, the median error is 0.02° and 95% are within 0.3°. Sideways pages work as well.

New pages are only turned when the bands are very clear and the text is off by at least 0.5°: 82 of the
633 test pages. Curved book pages and drawings stay as they are. **Auto-straighten** in the editor
accepts weaker evidence, because the user sees the result.

Which way is up is not detected yet.

## Memory and speed

Pages go through floating point in strips of 256 rows. In one piece, a 12-megapixel page would take
350 MB. Only one photo is open at a time in the whole app.

An A4 page of 8.7 megapixels takes 0.1 to 0.2 s in colour and 0.4 s in black and white on the two-core
machine used for development. It has not been measured on a phone.
