"""AArch64 instruction encoding and Go pclntab function resolution."""

import struct

from . import elf as _elf

PCLN_MAGICS = (b"\xf1\xff\xff\xff", b"\xf2\xff\xff\xff", b"\xf0\xff\xff\xff")
R_AARCH64_RELATIVE = 1027
NOP_INSN = struct.pack("<I", 0xD503201F)


def movz_reg(reg, imm):
    return struct.pack("<I", 0xD2800000 | ((imm & 0xFFFF) << 5) | (reg & 31))


def movn_reg(reg, imm):
    return struct.pack("<I", 0x92800000 | ((imm & 0xFFFF) << 5) | (reg & 31))


def movz_x0(imm):
    return movz_reg(0, imm)


def resolve_text_base(data, base, text_off, pcln):
    """Resolve the exact file offset of Go's `runtime.text` (`pclntab.textStart`).

    In Go PIE (`ET_DYN`) binaries linked with CRT stubs before Go code,
    `pclntab.textStart` is 0 on disk and relocated via `.rela.dyn` inside
    `runtime.moduledata`, shifting Go function entry offsets from `.text`
    (e.g. +0xc0). Resolving `runtime.text` dynamically keeps every pclntab
    lookup exact across static and PIE binaries with zero hardcoded deltas.
    """
    secs = _elf.parse_sections(data, base)
    if ".text" not in secs:
        return text_off
    text_va, text_fo, text_sz = secs[".text"]
    pcln_base = pcln["pcln_base"]

    # 1. Direct non-zero textStart in pclntab header (+24)
    if pcln_base + 32 <= len(data):
        text_start = struct.unpack_from("<Q", data, pcln_base + 24)[0]
        if text_va <= text_start < text_va + text_sz:
            return text_fo + (text_start - text_va)

    # 2. PIE relocation in .rela.dyn (moduledata.pcHeader -> moduledata.text)
    if ".rela.dyn" in secs:
        pcln_va = None
        for _sname, (sva, sfo, ssz) in secs.items():
            if sva and sfo <= pcln_base < sfo + ssz:
                pcln_va = sva + (pcln_base - sfo)
                break
        if pcln_va is not None:
            _rva, rfo, rsz = secs[".rela.dyn"]
            mod_off = None
            for pos in range(rfo, rfo + rsz, 24):
                r_offset, r_info, r_addend = struct.unpack_from("<QQq", data, pos)
                if (r_info & 0xFFFFFFFF) == R_AARCH64_RELATIVE and r_addend == pcln_va:
                    mod_off = r_offset
                    break
            if mod_off is not None:
                best = None
                for pos in range(rfo, rfo + rsz, 24):
                    r_offset, r_info, r_addend = struct.unpack_from("<QQq", data, pos)
                    if (
                        (r_info & 0xFFFFFFFF) == R_AARCH64_RELATIVE
                        and mod_off < r_offset <= mod_off + 0x100
                        and text_va <= r_addend < text_va + text_sz
                    ):
                        if best is None or r_offset < best[0]:
                            best = (r_offset, r_addend)
                if best is not None:
                    return text_fo + (best[1] - text_va)

    return text_off


def find_pclntab(data, base, region_end):
    """Locate the Go pclntab belonging to the ELF at `base`."""
    for magic in PCLN_MAGICS:
        pos = base
        while True:
            pos = data.find(magic, pos, region_end)
            if pos < 0:
                break
            if pos + 72 <= len(data):
                try:
                    f = struct.unpack_from("<IBBBBQQQQQQQQ", data, pos)
                except struct.error:
                    f = None
                if f is not None:
                    min_lc, ptr_size, nfunc = f[3], f[4], f[5]
                    funcname_off, pcln_off = f[8], f[12]
                    ft = pos + funcname_off
                    pt = pos + pcln_off
                    if (
                        min_lc == 4
                        and ptr_size == 8
                        and 1 <= nfunc <= 1000000
                        and base <= ft < region_end
                        and base <= pt < region_end
                        and pt + nfunc * 8 <= len(data)
                    ):
                        return {"pcln_base": pos, "funcname_off": funcname_off,
                                "pcln_off": pcln_off, "nfunc": nfunc}
            pos += 4
    return None


def find_function(data, pcln, name):
    """Resolve a function name -> (entry_off, size) via the pclntab."""
    ft = pcln["pcln_base"] + pcln["funcname_off"]
    pt = pcln["pcln_base"] + pcln["pcln_off"]
    nfunc = pcln["nfunc"]
    for i in range(nfunc):
        entry_off, func_off = struct.unpack_from("<II", data, pt + i * 8)
        try:
            _entry, name_off = struct.unpack_from("<Ii", data, pt + func_off)
        except struct.error:
            continue
        if name_off < 0:
            continue
        start = ft + name_off
        if start >= len(data):
            continue
        end = data.find(b"\x00", start)
        if end == -1:
            continue
        if data[start:end].decode("latin1", "ignore") != name:
            continue
        if i + 1 < nfunc:
            next_entry = struct.unpack_from("<II", data, pt + (i + 1) * 8)[0]
            size = next_entry - entry_off
        else:
            size = 0
        return entry_off, size
    return None


def _patch_body(body, old_imm, new_imm, reg=0):
    """Return (status, index, count_old, count_new). status in
    patch/already/ambiguous/empty."""
    old = movz_reg(reg, old_imm)
    new = movz_reg(reg, new_imm)
    c_old = body.count(old)
    c_new = body.count(new)
    if c_old == 1 and c_new == 0:
        return "patch", body.find(old), c_old, c_new
    if c_old == 0 and c_new >= 1:
        return "already", -1, c_old, c_new
    if c_old == 0 and c_new == 0:
        return "empty", -1, c_old, c_new
    return "ambiguous", -1, c_old, c_new
