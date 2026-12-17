# Third-party libraries in the offline laptop package

This table lists every shared library in the offline package
(Backstop-AOA-Screencast-1.2.0-linux-x64-offline.tar.gz) and the .deb.
The Debian copyright file for each package is in `packages/<package>.txt`.
The Qt, FFmpeg, libusb and GCC runtime notices are in `NOTICE-*.txt`.
No GPL-only codec library is shipped.

| Library | Source package | License |
| --- | --- | --- |
| libavcodec.so.60 | FFmpeg 6.1.2, built from source | LGPL-3.0-or-later (see NOTICE-FFmpeg.txt) |
| libavutil.so.58 | FFmpeg 6.1.2, built from source | LGPL-3.0-or-later (see NOTICE-FFmpeg.txt) |
| libswscale.so.7 | FFmpeg 6.1.2, built from source | LGPL-3.0-or-later (see NOTICE-FFmpeg.txt) |
| libEGL.so.1 | libegl1 | MIT |
| libGLX.so.0 | libglx0 | MIT |
| libGLdispatch.so.0 | libglvnd0 | MIT |
| libICE.so.6 | libice6 | MIT |
| libOpenGL.so.0 | libopengl0 | MIT |
| libQt6Core.so.6 | libqt6core6t64 | LGPL-3.0 or GPL-2.0-or-later (used under LGPL-3.0) |
| libQt6DBus.so.6 | libqt6dbus6t64 | LGPL-3.0 or GPL-2.0-or-later (used under LGPL-3.0) |
| libQt6Gui.so.6 | libqt6gui6t64 | LGPL-3.0 or GPL-2.0-or-later (used under LGPL-3.0) |
| libQt6Widgets.so.6 | libqt6widgets6t64 | LGPL-3.0 or GPL-2.0-or-later (used under LGPL-3.0) |
| libQt6XcbQpa.so.6 | libqt6gui6t64 | LGPL-3.0 or GPL-2.0-or-later (used under LGPL-3.0) |
| libSM.so.6 | libsm6 | MIT |
| libX11-xcb.so.1 | libx11-xcb1 | MIT |
| libX11.so.6 | libx11-6 | MIT |
| libXau.so.6 | libxau6 | MIT |
| libXdmcp.so.6 | libxdmcp6 | MIT |
| libb2.so.1 | libb2-1 | CC0 |
| libbrotlicommon.so.1 | libbrotli1 | MIT |
| libbrotlidec.so.1 | libbrotli1 | MIT |
| libbsd.so.0 | libbsd0 | BSD-3-clause |
| libbz2.so.1.0 | libbz2-1.0 | bzip2 license (BSD-like) |
| libcap.so.2 | libcap2 | BSD-3-clause or GPL-2.0 |
| libdbus-1.so.3 | libdbus-1-3 | AFL-2.1 or GPL-2.0-or-later |
| libdouble-conversion.so.3 | libdouble-conversion3 | BSD-3-clause |
| libexpat.so.1 | libexpat1 | MIT |
| libfontconfig.so.1 | libfontconfig1 | MIT-style (fontconfig) |
| libfreetype.so.6 | libfreetype6 | FTL (FreeType License) |
| libgcc_s.so.1 | libgcc-s1 | GPL-3.0-or-later WITH GCC Runtime Library Exception |
| libgcrypt.so.20 | libgcrypt20 | LGPL-2.1-or-later |
| libglib-2.0.so.0 | libglib2.0-0t64 | LGPL-2.1-or-later |
| libgomp.so.1 | libgomp1 | GPL-3.0-or-later WITH GCC Runtime Library Exception |
| libgpg-error.so.0 | libgpg-error0 | LGPL-2.1-or-later |
| libgraphite2.so.3 | libgraphite2-3 | LGPL-2.1+ or MPL-1.1 or GPL-2+ |
| libharfbuzz.so.0 | libharfbuzz0b | MIT |
| libicudata.so.74 | libicu74 | ICU license (MIT-style) |
| libicui18n.so.74 | libicu74 | ICU license (MIT-style) |
| libicuuc.so.74 | libicu74 | ICU license (MIT-style) |
| liblz4.so.1 | liblz4-1 | BSD-2-clause |
| liblzma.so.5 | liblzma5 | Public domain |
| libmd.so.0 | libmd0 | BSD-3-clause |
| libmd4c.so.0 | libmd4c0 | MIT |
| libpcre2-16.so.0 | libpcre2-16-0 | BSD-3-clause |
| libpcre2-8.so.0 | libpcre2-8-0 | BSD-3-clause |
| libpng16.so.16 | libpng16-16t64 | libpng license (zlib-like) |
| libstdc++.so.6 | libstdc++6 | GPL-3.0-or-later WITH GCC Runtime Library Exception |
| libsystemd.so.0 | libsystemd0 | LGPL-2.1-or-later |
| libudev.so.1 | libudev1 | LGPL-2.1-or-later |
| libusb-1.0.so.0 | libusb-1.0-0 | LGPL-2.1-or-later |
| libuuid.so.1 | libuuid1 | BSD-3-clause |
| libxcb-glx.so.0 | libxcb-glx0 | MIT |
| libxcb-icccm.so.4 | libxcb-icccm4 | MIT/X Consortium License |
| libxcb-image.so.0 | libxcb-image0 | MIT/X11 |
| libxcb-keysyms.so.1 | libxcb-keysyms1 | MIT/X11 |
| libxcb-randr.so.0 | libxcb-randr0 | MIT |
| libxcb-render-util.so.0 | libxcb-render-util0 | MIT/X Consortium License |
| libxcb-render.so.0 | libxcb-render0 | MIT |
| libxcb-shape.so.0 | libxcb-shape0 | MIT |
| libxcb-shm.so.0 | libxcb-shm0 | MIT |
| libxcb-sync.so.1 | libxcb-sync1 | MIT |
| libxcb-util.so.1 | libxcb-util1 | MIT |
| libxcb-xfixes.so.0 | libxcb-xfixes0 | MIT |
| libxcb-xkb.so.1 | libxcb-xkb1 | MIT |
| libxcb.so.1 | libxcb1 | MIT |
| libxkbcommon-x11.so.0 | libxkbcommon-x11-0 | MIT |
| libxkbcommon.so.0 | libxkbcommon0 | MIT |
| libz.so.1 | zlib1g | Zlib |
| libzstd.so.1 | libzstd1 | BSD-3-clause or GPL-2.0 |
