"""Android-seccomp syscall retarget & ENOSYS fallback patch.

Removes Android-seccomp-trapped syscalls from the Antigravity arm64 Go core
and from every embedded Go helper ELF so Go's built-in POSIX fallbacks work
across Android 7–16 without triggering SIGSYS:

  * ELF64-LE AArch64 header magic scan finds every embedded ELF.
  * Each ELF's `.text` and exact `runtime.text` (`pclntab.textStart`) come
    from its own section headers + `.rela.dyn` (no fixed offsets).
  * Target functions are resolved through Go `pclntab` and patched strictly
    inside each function body:
      - `syscall.faccessat2` (439 -> 48), `syscall.fchmodat2` (452 -> 53),
        and `x/sys/unix.Faccessat2` (439 -> 48)
      - `internal/syscall/unix.PidFDOpen` (434 -> ENOSYS, fixes Android 7–10
        SIGSYS in `os.checkPidfd` / `os.FindProcess`)
      - `internal/syscall/unix.CopyFileRange` (285 -> ENOSYS, fixes Android
        7–10 SIGSYS in `io.Copy` / `internal/poll.CopyFileRange`)
      - `x/sys/unix.PidfdOpen` (434 -> ENOSYS)

Fail-closed: any unexpected or ambiguous body aborts without writing.
"""

import struct
import sys

from patch_lib import cli as _cli
from patch_lib import elf, module_base as mb, scan
from groups.syscalls import signatures as sig

GROUP_ID = "seccomp"
GROUP = "seccomp"
FILE = "syscalls"
DESCRIPTION = (
    "Retarget faccessat2(439)->faccessat(48), fchmodat2(452)->fchmodat(53), "
    "and stub pidfd_open(434)/copy_file_range(285)->ENOSYS for Android 7-10 seccomp."
)
TAG = "patch_syscalls"


def _is_bl(word):
    return (word & 0xFC000000) == 0x94000000


def _is_cbz_reg(word, reg):
    return (word & 0xFF00001F) == (0xB4000000 | (reg & 31))


def _is_cbnz_reg(word, reg):
    return (word & 0xFF00001F) == (0xB5000000 | (reg & 31))


def _is_ldr_sp_reg(word, reg):
    # ldr X<reg>, [sp, #imm]  (Rn=31, 64-bit unsigned offset load: 0xF94003E0)
    return (word & 0xFFC003FF) == (0xF94003E0 | (reg & 31))


def _analyze_enosys_body(body, kind, syscall_imm):
    """Analyze a function body for an ENOSYS stub patch.

    Returns (status, edits, c_old, c_new) where `edits` is a list of
    (rel_offset, replacement_bytes). status in patch/already/empty/ambiguous.
    """
    if kind == "pidfd_open":
        # Raw:     movz x0, #434 ; bl syscall.Syscall ; cbz x2, ...
        # Patched: movz x2, #38  ; nop                ; cbz x2, ...
        old_mov = scan.movz_reg(0, syscall_imm)
        pat_seq = scan.movz_reg(2, sig.ENOSYS) + scan.NOP_INSN
        raw_hits = []
        pat_hits = []
        for off in range(0, len(body) - 12 + 1, 4):
            w2 = struct.unpack_from("<I", body, off + 8)[0]
            if not _is_cbz_reg(w2, 2):
                continue
            if body[off:off + 4] == old_mov and _is_bl(struct.unpack_from("<I", body, off + 4)[0]):
                raw_hits.append(off)
            elif body[off:off + 8] == pat_seq:
                pat_hits.append(off)
        if len(raw_hits) == 1 and len(pat_hits) == 0 and body.count(old_mov) == 1:
            return "patch", [(raw_hits[0], pat_seq)], 1, 0
        if len(raw_hits) == 0 and len(pat_hits) == 1 and body.count(old_mov) == 0:
            return "already", [], 0, 1
        if len(raw_hits) == 0 and len(pat_hits) == 0:
            return "empty", [], body.count(old_mov), 0
        return "ambiguous", [], len(raw_hits), len(pat_hits)

    if kind == "copy_file_range":
        # Raw:     movz x0, #285 ; ... ; bl syscall.Syscall6 ; cbnz x2, ...
        # Patched: movz x0, #0   ; ... ; movz x2, #38        ; cbnz x2, ...
        old_mov = scan.movz_reg(0, syscall_imm)
        new_x0 = scan.movz_reg(0, 0)
        new_x2 = scan.movz_reg(2, sig.ENOSYS)
        raw_hits = []
        pat_hits = []
        for off in range(0, len(body) - 8 + 1, 4):
            if body[off:off + 4] == old_mov:
                for bl_off in range(off + 4, min(off + 36, len(body) - 4), 4):
                    w_bl = struct.unpack_from("<I", body, bl_off)[0]
                    w_nx = struct.unpack_from("<I", body, bl_off + 4)[0]
                    if _is_bl(w_bl) and _is_cbnz_reg(w_nx, 2):
                        raw_hits.append((off, bl_off))
                        break
            elif body[off:off + 4] == new_x0:
                for m_off in range(off + 4, min(off + 36, len(body) - 4), 4):
                    w_nx = struct.unpack_from("<I", body, m_off + 4)[0]
                    if body[m_off:m_off + 4] == new_x2 and _is_cbnz_reg(w_nx, 2):
                        pat_hits.append((off, m_off))
                        break
        if len(raw_hits) == 1 and len(pat_hits) == 0 and body.count(old_mov) == 1:
            mov_off, bl_off = raw_hits[0]
            return "patch", [(mov_off, new_x0), (bl_off, new_x2)], 1, 0
        if len(raw_hits) == 0 and len(pat_hits) == 1 and body.count(old_mov) == 0:
            return "already", [], 0, 1
        if len(raw_hits) == 0 and len(pat_hits) == 0:
            return "empty", [], body.count(old_mov), 0
        return "ambiguous", [], len(raw_hits), len(pat_hits)

    if kind == "unix_pidfd_open":
        # Raw:     movz x2, #434 ; ... ; bl unix.Syscall ; ldr x0,[sp,#..] ; ldr x1,[sp,#..] ; cbz x1, ...
        # Patched: nop           ; ... ; movn x0, #0     ; movz x1, #38    ; nop             ; cbz x1, ...
        old_mov = scan.movz_reg(2, syscall_imm)
        pat_seq = scan.movn_reg(0, 0) + scan.movz_reg(1, sig.ENOSYS) + scan.NOP_INSN
        raw_hits = []
        pat_hits = []
        for off in range(0, len(body) - 16 + 1, 4):
            w_cbz = struct.unpack_from("<I", body, off + 12)[0]
            if not _is_cbz_reg(w_cbz, 1):
                continue
            w0 = struct.unpack_from("<I", body, off)[0]
            w1 = struct.unpack_from("<I", body, off + 4)[0]
            w2 = struct.unpack_from("<I", body, off + 8)[0]
            if _is_bl(w0) and _is_ldr_sp_reg(w1, 0) and _is_ldr_sp_reg(w2, 1):
                # Find matching movz x2, #434 shortly before BL
                m_off = body.rfind(old_mov, max(0, off - 24), off)
                if m_off >= 0:
                    raw_hits.append((m_off, off))
            elif body[off:off + 12] == pat_seq:
                pat_hits.append(off)
        if len(raw_hits) == 1 and len(pat_hits) == 0 and body.count(old_mov) == 1:
            m_off, bl_off = raw_hits[0]
            return "patch", [(m_off, scan.NOP_INSN), (bl_off, pat_seq)], 1, 0
        if len(raw_hits) == 0 and len(pat_hits) == 1 and body.count(old_mov) == 0:
            return "already", [], 0, 1
        if len(raw_hits) == 0 and len(pat_hits) == 0:
            return "empty", [], body.count(old_mov), 0
        return "ambiguous", [], len(raw_hits), len(pat_hits)

    raise ValueError("unknown ENOSYS patch kind: %r" % (kind,))


def run(target_path, verify=False, dry_run=False, allow_missing=False, log=print):
    report = mb.new_report(
        GROUP_ID, GROUP, FILE, DESCRIPTION,
        expected={
            "main": {
                "faccessat2": 1,
                "fchmodat2": 1,
                "pidfd_open": 1,
                "copy_file_range": 1,
            },
            "helper_go_elfs": {"faccessat2": 1},
        },
        elves=[], offsets={})

    data = mb.read_target(target_path, report)
    if data is None:
        return False, report

    bases = elf.find_elf_headers(data)
    if not bases:
        report["messages"].append("no valid AArch64 ELF found")
        return False, report
    if 0 not in bases:
        report["messages"].append("primary ELF at offset 0 not detected")
        return False, report

    go_elves = 0
    to_patch = 0
    changed = 0
    ok = True

    for idx, base in enumerate(bases):
        region_end = bases[idx + 1] if idx + 1 < len(bases) else len(data)
        entry = {"elf_base": hex(base), "region_end": hex(region_end), "is_primary": base == 0}
        text = elf.parse_text_section(data, base)
        if text is None:
            entry["kind"] = "non-go (no .text)"
            report["elves"].append(entry)
            continue
        text_off, text_sz = text
        entry["text"] = {"offset": hex(text_off), "size": hex(text_sz)}
        pcln = scan.find_pclntab(data, base, region_end)
        if pcln is None:
            entry["kind"] = "elf, no Go pclntab (skipped)"
            report["elves"].append(entry)
            continue

        go_elves += 1
        text_base = scan.resolve_text_base(data, base, text_off, pcln)
        entry["kind"] = "go"
        entry["pclntab"] = {
            "offset": hex(pcln["pcln_base"]),
            "nfunc": pcln["nfunc"],
            "text_base": hex(text_base),
        }
        report["messages"].append(
            "go elf @%s: .text@%s rt_text@%s pclntab@%s nfunc=%d"
            % (entry["elf_base"], hex(text_off), hex(text_base), hex(pcln["pcln_base"]), pcln["nfunc"]))

        # Sanity: pclntab parser must resolve a known runtime symbol.
        if scan.find_function(data, pcln, sig.KNOWN_FUNC) is None:
            entry["error"] = "pclntab parser failed to resolve %s" % sig.KNOWN_FUNC
            report["messages"].append("ERROR: %s" % entry["error"])
            ok = False
            report["elves"].append(entry)
            continue

        entry["functions"] = {}

        # 1. Syscall-number retargets (MOVZ X<reg>, #old -> #new)
        for fname, reg, old_imm, new_imm, req_primary in sig.TARGETS:
            found = scan.find_function(data, pcln, fname)
            if found is None:
                entry["functions"][fname] = {"present": False}
                must_exist = (base == 0 and req_primary) or fname == "syscall.faccessat2"
                if must_exist:
                    msg = "missing %s in %s" % (fname, entry["elf_base"])
                    if allow_missing:
                        entry["functions"][fname]["state"] = "missing-allowed"
                        report["messages"].append("SKIP: " + msg)
                    else:
                        entry["functions"][fname]["state"] = "missing"
                        report["messages"].append("ERROR: " + msg)
                        ok = False
                else:
                    entry["functions"][fname]["state"] = "absent"
                continue

            entry_off, size = found
            if size <= 0:
                entry["functions"][fname] = {"present": True, "error": "no size"}
                report["messages"].append("ERROR: %s has no resolvable size" % fname)
                ok = False
                continue
            start = text_base + entry_off
            end = start + size
            if end > len(data):
                entry["functions"][fname] = {"present": True, "error": "body out of file"}
                report["messages"].append("ERROR: %s body out of file" % fname)
                ok = False
                continue
            body = bytes(data[start:end])
            status, index, c_old, c_new = scan._patch_body(body, old_imm, new_imm, reg=reg)
            info = {
                "present": True,
                "entry": hex(start),
                "size": size,
                "old_count": c_old,
                "new_count": c_new,
                "state": status,
            }
            if status == "patch":
                file_off = start + index
                info["mov_offset"] = hex(file_off)
                report["offsets"].setdefault(
                    "elf_%s" % entry["elf_base"], {})[fname] = hex(file_off)
                to_patch += 1
                if not verify and not dry_run:
                    data[file_off:file_off + 4] = scan.movz_reg(reg, new_imm)
                    changed += 1
                entry["functions"][fname] = info
                report["messages"].append(
                    "%s @%s: %s %d -> %d" % (
                        fname, hex(file_off),
                        "patched" if (changed and not verify and not dry_run) else "would patch",
                        old_imm, new_imm))
            elif status == "already":
                entry["functions"][fname] = info
                report["messages"].append("%s: already patched (%d)" % (fname, new_imm))
            else:
                entry["functions"][fname] = info
                report["messages"].append(
                    "ERROR: %s ambiguous/empty (old=%d new=%d)" % (fname, c_old, c_new))
                ok = False

        # 2. ENOSYS fallback stubs (pidfd_open 434, copy_file_range 285)
        for fname, kind, syscall_imm, req_primary in sig.ENOSYS_TARGETS:
            found = scan.find_function(data, pcln, fname)
            if found is None:
                entry["functions"][fname] = {"present": False}
                if base == 0 and req_primary:
                    msg = "missing %s in %s" % (fname, entry["elf_base"])
                    if allow_missing:
                        entry["functions"][fname]["state"] = "missing-allowed"
                        report["messages"].append("SKIP: " + msg)
                    else:
                        entry["functions"][fname]["state"] = "missing"
                        report["messages"].append("ERROR: " + msg)
                        ok = False
                else:
                    entry["functions"][fname]["state"] = "absent"
                continue

            entry_off, size = found
            if size <= 0:
                entry["functions"][fname] = {"present": True, "error": "no size"}
                report["messages"].append("ERROR: %s has no resolvable size" % fname)
                ok = False
                continue
            start = text_base + entry_off
            end = start + size
            if end > len(data):
                entry["functions"][fname] = {"present": True, "error": "body out of file"}
                report["messages"].append("ERROR: %s body out of file" % fname)
                ok = False
                continue
            body = bytes(data[start:end])
            status, edits, c_old, c_new = _analyze_enosys_body(body, kind, syscall_imm)
            info = {
                "present": True,
                "entry": hex(start),
                "size": size,
                "old_count": c_old,
                "new_count": c_new,
                "state": status,
            }
            if status == "patch":
                offs = [hex(start + rel) for rel, _ in edits]
                info["patch_offsets"] = offs
                report["offsets"].setdefault(
                    "elf_%s" % entry["elf_base"], {})[fname] = offs[0] if len(offs) == 1 else offs
                to_patch += 1
                if not verify and not dry_run:
                    for rel, repl in edits:
                        data[start + rel:start + rel + len(repl)] = repl
                    changed += 1
                entry["functions"][fname] = info
                report["messages"].append(
                    "%s @%s: %s syscall %d -> ENOSYS(%d)" % (
                        fname, ",".join(offs),
                        "patched" if (changed and not verify and not dry_run) else "would patch",
                        syscall_imm, sig.ENOSYS))
            elif status == "already":
                entry["functions"][fname] = info
                report["messages"].append("%s: already patched (ENOSYS)" % fname)
            else:
                entry["functions"][fname] = info
                report["messages"].append(
                    "ERROR: %s ambiguous/empty (old=%d new=%d)" % (fname, c_old, c_new))
                ok = False

        report["elves"].append(entry)

    if go_elves == 0:
        report["messages"].append("no Go ELF (with pclntab) found")
        ok = False

    if not ok:
        report["state"] = "error"
        return False, report

    if verify:
        v_ok = True
        for entry in report["elves"]:
            if entry.get("kind") != "go":
                continue
            for fname, info in entry.get("functions", {}).items():
                if not info.get("present"):
                    continue
                if info["old_count"] != 0 or info["new_count"] < 1:
                    v_ok = False
        report["state"] = "verified" if v_ok else "mismatch"
        report["messages"].append("verify " + ("OK" if v_ok else "FAIL"))
        return v_ok, report

    if to_patch:
        if dry_run:
            report["state"] = "dry-run"
            report["changed"] = 0
            report["would_change"] = to_patch
        else:
            with open(target_path, "wb") as f:
                f.write(data)
            report["state"] = "patched"
            report["changed"] = changed
    else:
        report["state"] = "already"
        report["changed"] = 0
    return True, report


if __name__ == "__main__":
    sys.exit(_cli.main(run, as_json=True))
