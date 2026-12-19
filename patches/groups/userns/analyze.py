"""Dynamic Go pclntab analyzer for exebox.userNamespacesBlocked."""

import struct

from patch_lib import elf, scan
from groups.userns import signatures as sig


def _encode_b(delta_bytes):
    return struct.pack("<I", sig.B_UNCOND_OP | ((delta_bytes // 4) & 0x3FFFFFF))


def analyze(data):
    """Locate the /proc/sys/user/max_user_namespaces ENOENT branch in primary Go ELF."""
    secs = elf.parse_sections(data, 0)
    if ".text" not in secs:
        return {"error": "missing .text section"}
    _, text_off, _ = secs[".text"]
    pcln = scan.find_pclntab(data, 0, len(data))
    if pcln is None:
        return {"error": "missing Go pclntab"}
    if scan.find_function(data, pcln, sig.KNOWN_FUNC) is None:
        return {"error": "pclntab validation failed on %s" % sig.KNOWN_FUNC}

    text_base = scan.resolve_text_base(data, 0, text_off, pcln)
    found = scan.find_function(data, pcln, sig.TARGET_FUNC)
    if found is None:
        return {"error": "missing %s" % sig.TARGET_FUNC, "missing": True}

    entry_off, size = found
    if size <= 0 or text_base + entry_off + size > len(data):
        return {"error": "invalid bounds for %s" % sig.TARGET_FUNC}

    fn_start = text_base + entry_off
    body = bytes(data[fn_start:fn_start + size])
    mov_len = scan.movz_reg(1, sig.MAX_USERNS_PATH_LEN)

    raw_sites = []
    pat_sites = []
    for off in range(16, len(body) - 48, 4):
        w_blr, w_cbz, w_m1, w_m0, w_b = struct.unpack_from("<5I", body, off)
        if not (
            mov_len in body[off - 16:off]
            and (w_blr & sig.BLR_MASK) == sig.BLR_OP
            and w_cbz == sig.CBZ_X3_PLUS_16
            and w_m1 == sig.MOV_X1_XZR
            and w_m0 == sig.MOV_X0_XZR
        ):
            continue
        b_off = off + 16
        cmp_off = b_off + 0x18
        if cmp_off + 24 > len(body):
            continue
        c0, c1, c2, c3, c4 = struct.unpack_from("<5I", body, cmp_off)
        if not (
            c0 == sig.CMP_X1_IMM1
            and (c1 & sig.B_COND_MASK) == sig.B_NE_COND
            and c2 == sig.LDRB_W2_X0
            and c3 == sig.CMP_W2_CHAR_0
            and (c4 & sig.B_COND_MASK) == sig.B_NE_COND
        ):
            continue
        ret_block_off = cmp_off + 20
        raw_bytes = _encode_b(cmp_off - b_off)
        pat_bytes = _encode_b(ret_block_off - b_off)
        cur_bytes = struct.pack("<I", w_b)
        file_off = fn_start + b_off
        if cur_bytes == raw_bytes:
            raw_sites.append((file_off, pat_bytes))
        elif cur_bytes == pat_bytes:
            pat_sites.append((file_off, pat_bytes))

    return {
        "fn_entry": fn_start,
        "fn_size": size,
        "raw": raw_sites,
        "patched": pat_sites,
    }
