# QuickDocuments (`QDocs`)

A fast, 100% offline, privacy-first Android document scanner and universal multi-format document reader — zero internet permission, zero trackers, and zero Google Play Services dependencies.

- **Package ID:** `com.meatproxy.quickdocuments`
- **Launcher Label:** `QDocs`
- **Themes:** White, **Black (default)**, and pure `#000000` AMOLED
- **Min SDK:** Android 8.0 (API 26) · **Target SDK:** Android 35

## Features

### Universal Offline Document Reader
- **Office & Presentations:** `PDF`, `DOCX`, `PPTX`, `XLSX`, `RTF`
- **Linux / OpenDocument:** `ODT`, `FODT`, `ODP`, `FODP`, `ODS`, `FODS`
- **E-Books & Comics:** `EPUB`, `FB2` / `FB2.ZIP`, `CBZ`
- **Markup, Web & Code:** `Markdown`, `Org-mode`, `reStructuredText`, `LaTeX`, `HTML` / `MHTML`, `CSV` / `TSV`, `JSON`, `XML`, `YAML`, `TXT`
- **Zoom & Navigation:** Pinch, double-tap, slider, and pill controls from **25% to 400%**, free 2D panning & inertial fling when zoomed > 100% to reach every document edge, single-tap immersive chrome toggle, Table of Contents outline, and **bright yellow in-document search highlighting** (including PDF coordinate highlights).

### Offline Camera Document Scanner & OCR
- On-device **neural document auto-cropping** powered by **DocAligner (PP-LCNet-100 + BiFPN, Apache-2.0)** running offline on ONNX Runtime CPU: predicts 4 per-corner Gaussian heatmaps with sub-pixel centroid extraction, 3-corner occlusion recovery, multi-view framing (full frame, square center-crop, aspect-preserving letterbox, and 90° test-time rotation), velocity-adaptive temporal smoothing, classical CV fallback, and an **Auto Crop On/Off** toggle.
- Manual 4-corner perspective editor with a live **2.6× precision magnifier loupe** and live **90° rotation** synced with crop handles.
- Image filters: **Original**, **Magic Clean**, **Grayscale**, and **B&W Ink** (Sauvola adaptive binarization).
- Offline **Tesseract 5** OCR bundled with English (`eng.traineddata`) plus custom `.traineddata` import in Settings.
- Export scans as **Searchable PDF**, **Image PDF**, **ODT**, **DOCX**, **Markdown**, **TXT**, **PNG**, or **JPEG**.

### Library & Fast Device File Search
- Main hub with **Add** & **Scan** quick tiles, horizontally scrollable tabs/custom tags (long-press custom tags to delete with >5-file confirmation), instant search, **Name / Type / Time / Size** sorting (`↓`/`↑`), and lazy page/snippet previews.
- Bounded anti-lag device file browser supporting **All Files Access** or **Folder-Only (SAF)** mode, configurable file cap, and a quick `+` file picker.
- Document tools: Favorite, Rename, Manage Tags, Share, and a Settings toggle between **Remove** (from QDocs only) and **Delete** (permanently from device storage).

## Download APK

Grab the latest R8-optimized release APK from the [Releases](../../releases) page or directly from [`releases/QuickDocuments-v1.0.0-release.apk`](releases/QuickDocuments-v1.0.0-release.apk).

## Building from Source

```bash
./gradlew testDebugUnitTest :app:assembleRelease
```

## Contributing

Contributions, bug reports, and feature requests are welcome! See [CONTRIBUTING.md](CONTRIBUTING.md) for guidelines on building locally, running tests, and submitting pull requests.

## License

Licensed under the [MIT License](LICENSE).
