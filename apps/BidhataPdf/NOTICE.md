# Bidhata PDF – third-party code

## android-pagecurl (page curl effect)

- Source: https://github.com/harism/android-pagecurl (commit 7a2c8f152bb4f1b0de3b1aa72b3cb79e1fe8e3bd, June 2012)
- Author: Harri Smått (harism)
- Licence: Apache License 2.0 (repository `LICENSE` file, the repository's own `NOTICE`,
  and the header of every source file); full text: http://www.apache.org/licenses/LICENSE-2.0
- Upstream NOTICE: "Copyright 2011 Harri Smått. Licensed under the Apache License, Version 2.0."
  Its exceptions (demo images and the app icon) concern files that are not used here.

Files taken, under `src/fi/harism/curl/`, with their original headers:

| File | Changes |
| --- | --- |
| `CurlMesh.java` | none |
| `CurlRenderer.java` | none |
| `CurlPage.java` | page bitmaps are not recycled (they belong to the page cache); optional colour filter (night mode) when the texture copy is made |
| `CurlView.java` | touch is fed in by the reader (no own listener); animated page turn from code; page-changed callback; curl state guarded by the renderer lock; refresh, busy check, animation length; EGL context kept across pause |

Changed files say so in their header, as section 4(b) of the licence asks.
Not taken: `CurlActivity.java` (demo), images, icon, manifest.

## Everything else

Android's own `android.graphics.pdf.PdfRenderer` (PDFium) draws the pages; no other library.
The back-arrow icon is Material Design's `arrow_back` (Apache 2.0), as in Bidhata Home.
