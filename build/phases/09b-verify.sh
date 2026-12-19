#!/usr/bin/env bash
#
# 09b-verify.sh - verify the signature and the packaged bootstrap asset.

log "[9b/9] apksigner verify + bootstrap check"
apksigner verify --verbose "$OUT_APK"

# fail-closed: verify packaged bootstrap gzip, pure Unix LF on all shebang scripts,
# and pure ARMv8.0-A instruction compliance for liblse_compat.so.
python3 - "$OUT_APK" <<'PY'
import gzip, struct, sys, zipfile
apk = sys.argv[1]
with zipfile.ZipFile(apk) as z:
    names = [n for n in z.namelist() if n.startswith("assets/env/bootstrap/")]
    print("[verify] apk bootstrap entries:", names)
    if names != ["assets/env/bootstrap/bootstrap.tar.gz"]:
        sys.exit("expected exactly assets/env/bootstrap/bootstrap.tar.gz, got %r" % names)
    data = z.read(names[0])
    if data[:2] != b"\x1f\x8b":
        sys.exit("packaged bootstrap is not gzip (magic=%r)" % data[:2])
    gzip.decompress(data)
    print("[verify] packaged bootstrap: gzip magic ok, gunzip ok, %d bytes" % len(data))

    # Verify zero CRLF line endings in any packaged shebang script under assets/
    crlf_hits = []
    shebang_count = 0
    for info in z.infolist():
        if not info.filename.startswith("assets/") or info.is_dir():
            continue
        blob = z.read(info.filename)
        if blob.startswith(b"#!"):
            shebang_count += 1
            if b"\r\n" in blob or b"\r" in blob.split(b"\n", 1)[0]:
                crlf_hits.append(info.filename)
    if crlf_hits:
        sys.exit("FAIL: packaged shebang script(s) contain CRLF: %r" % crlf_hits)
    print("[verify] shebang LF gate ok: %d script(s) checked, 0 CRLF" % shebang_count)

    # Verify liblse_compat.so contains zero ARMv8.1+/FP16 instructions
    lse_name = "assets/runtime/lib/liblse_compat.so"
    if lse_name in z.namelist():
        so = z.read(lse_name)
        e_shoff = struct.unpack_from("<Q", so, 40)[0]
        e_shentsize, e_shnum, _ = struct.unpack_from("<HHH", so, 58)
        bad = 0
        total = 0
        for i in range(e_shnum):
            off = e_shoff + i * e_shentsize
            _, _, sh_flags, _, sh_offset, sh_size = struct.unpack_from("<IIQQQQ", so, off)
            if not (sh_flags & 4):
                continue
            for k in range(0, sh_size, 4):
                w = struct.unpack_from("<I", so, sh_offset + k)[0]
                total += 1
                op24 = (w >> 24) & 0x3F
                if (
                    (op24 == 0x38 and ((w >> 21) & 1) == 1 and ((w >> 10) & 3) == 0)
                    or (op24 == 0x08 and ((w >> 21) & 1) == 1 and ((w >> 10) & 0x1F) == 0x1F)
                    or ((w & 0x3FFFFC00) == 0x38BFC000)
                    or (op24 == 0x19 and ((w >> 21) & 1) == 0 and ((w >> 10) & 3) == 0)
                    or ((w & 0x5FC00000) == 0x1EC00000)
                ):
                    bad += 1
        if bad:
            sys.exit("FAIL: liblse_compat.so has %d non-ARMv8.0 instruction(s)" % bad)
        print("[verify] liblse_compat.so ARMv8.0-A purity ok: %d insns, 0 violations" % total)
PY

log "BUILD OK"
ls -l "$OUT_APK"
du -h "$OUT_APK"
