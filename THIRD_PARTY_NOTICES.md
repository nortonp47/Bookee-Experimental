# Third-party notices

## Zlibrary-API

Bookee's Z-Library client adapts the documented endpoint contract of
[bipinkrish/Zlibrary-API](https://github.com/bipinkrish/Zlibrary-API).

The upstream project is distributed under the MIT License:

MIT License

Copyright (c) [2024] [Bipinkrish]

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.


## NextLib (media3 FFmpeg extensions)

Bookee+ bundles `io.github.anilbeesetti:nextlib-media3ext`, which packages FFmpeg decoders for AndroidX Media3.
NextLib is licensed under the GNU General Public License v3.0 (https://github.com/anilbeesetti/nextlib).
FFmpeg is licensed under the LGPL/GPL (https://ffmpeg.org/legal.html). Because this build includes it, distributing
the app means distributing it under GPL-3.0 terms, including making the corresponding source available.

## Archive extraction
- Apache Commons Compress (Apache-2.0) and XZ for Java (public domain): unpacks 7z archives.
- junrar (UnRAR license, https://github.com/junrar/junrar): unpacks RAR archives. It extracts only; it cannot create RAR files.
