#!/usr/bin/env python3
"""Apply API 21 and per-ABI CMake build fixes to the pinned upstream sources."""
from pathlib import Path
import sys

source = Path(sys.argv[1]) / "swig/deps/libtorrent/deps/libdatachannel"
jam = source / "Jamfile"
text = jam.read_text()
if "PLAN0_ANDROID_ABI" not in text:
    text = "import os ;\nPLAN0_ABI = [ os.environ PLAN0_ANDROID_ABI ] ;\n" + text
    text = text.replace('"build-$(VARIANT)"', '"build-$(VARIANT)-$(PLAN0_ABI)"')
    text = text.replace('"build-openssl-$(VARIANT)"', '"build-openssl-$(VARIANT)-$(PLAN0_ABI)"')
    jam.write_text(text)

tls = source / "src/impl/tls.cpp"
text = tls.read_text()
if not text.startswith("/* Android API 21"):
    # libc++'s fstream needs the 32-bit stdio declarations on API 21.
    # This file reads certificates, so it does not need 64-bit stdio offsets.
    tls.write_text("""/* Android API 21: use the available 32-bit stdio declarations. */
#if defined(__ANDROID__) && __ANDROID_API__ < 24 && !defined(__LP64__)
#undef _FILE_OFFSET_BITS
#undef __USE_FILE_OFFSET64
#endif
""" + text)
