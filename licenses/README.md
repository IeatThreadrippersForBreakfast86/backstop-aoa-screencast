# License texts

The Backstop AOA Screencast project itself is licensed under
**GPL-3.0-or-later**. The full text is in `../LICENSE` (and a copy is in
`GPL-3.0.txt`).

The laptop package ships third-party libraries. Every shipped library is
redistributable: LGPL, MIT/X11, BSD, Apache-2.0, MPL, the FreeType License,
ICU, zlib, public domain / CC0, or the GCC runtime license with its exception.
No GPL-only codec library (libx264, libx265, libxvidcore, ...) is included.

| File | Content |
| --- | --- |
| `THIRD_PARTY.md` | Table of every bundled library, its package and license |
| `NOTICE-Qt.txt` | Qt 6 LGPL-3.0 notice, source offer and relink/replace notice |
| `NOTICE-FFmpeg.txt` | FFmpeg LGPL-3.0-or-later notice and exact build flags |
| `NOTICE-libusb.txt` | libusb LGPL-2.1-or-later notice |
| `NOTICE-GCC-runtime.txt` | GCC runtime libraries and their exception |
| `GPL-3.0.txt`, `LGPL-3.0.txt`, `LGPL-2.1.txt`, `Apache-2.0.txt`, `MPL-2.0.txt` | Standard license texts |
| `MIT.txt`, `BSD-2-Clause.txt`, `BSD-3-Clause.txt` | Standard permissive license texts |
| `packages/<package>.txt` | Debian copyright file for each bundled library package |

The offline laptop package installs this directory as
`/opt/backstop-aoa-screencast/share/licenses/` and the `.deb` installs it as
`/usr/share/doc/backstop-aoa-screencast/licenses/`.
