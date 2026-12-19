"""ARMv8.0-A SIGILL preservation patch.

Prevents the Go runtime from either overwriting or masking SIGILL (signal 4),
ensuring that the LD_PRELOAD liblse_compat.so handler remains active and
unblocked across the entire process lifetime (including inside Go signal
handlers like SIGURG/SIGCHLD and across runtime.sigblock / fork-exec).
"""

import sys
from patch_lib import cli as _cli
from patch_lib import elf, scan
from patch_lib import module_base as base
from patch_lib.report import hex_list
from groups.sigill import signatures as sig

GROUP_ID = "sigill"
GROUP = "sigill"
FILE = "sigill"
DESCRIPTION = (
    "Preserve LD_PRELOAD SIGILL handler: skip Go rt_sigaction(SIGILL) and "
    "keep SIGILL unmasked in runtime.setsig and runtime.rtsigprocmask."
)
TAG = "patch_sigill"
EXPECTED = sig.EXPECTED


def _find_in_func(data, pcln, text_base, func_name, raw_pat, repl_pat):
    found = scan.find_function(data, pcln, func_name)
    if found is None:
        return None, [], []
    entry_off, size = found
    f_start = text_base + entry_off
    f_end = f_start + size
    body = data[f_start:f_end]
    raw = []
    repl = []
    pos = 0
    while True:
        idx = body.find(raw_pat, pos)
        if idx == -1:
            break
        raw.append(f_start + idx)
        pos = idx + len(raw_pat)
    pos = 0
    while True:
        idx = body.find(repl_pat, pos)
        if idx == -1:
            break
        repl.append(f_start + idx)
        pos = idx + len(repl_pat)
    return f_start, raw, repl


def run(target_path, verify=False, dry_run=False, allow_missing=False, log=print):
    report = base.new_report(
        GROUP_ID, GROUP, FILE, DESCRIPTION,
        expected_counts={
            "rt_sigaction": EXPECTED,
            "setsig_mask": 1,
            "rtsigprocmask": 1,
        },
        offsets={},
    )

    data = base.read_target(target_path, report)
    if data is None:
        return False, report

    # 1. runtime.rt_sigaction signature scan
    raw_matches = []
    repl_matches = []
    pos = 0
    while True:
        pos = data.find(sig.TARGET, pos)
        if pos == -1:
            break
        raw_matches.append(pos)
        pos += len(sig.TARGET)

    pos = 0
    while True:
        pos = data.find(sig.REPLACEMENT, pos)
        if pos == -1:
            break
        repl_matches.append(pos)
        pos += len(sig.REPLACEMENT)

    # 2 & 3. Resolve runtime.setsig and runtime.rtsigprocmask via Go pclntab
    text = elf.parse_text_section(data, 0)
    pcln = scan.find_pclntab(data, 0, len(data)) if text is not None else None
    if text is None or pcln is None:
        msg = "failed to parse primary Go ELF pclntab for sigill mask patches"
        if not base.run_missing(report, allow_missing, TAG, log, msg):
            return False, report
        setsig_raw, setsig_repl = [], []
        mask_raw, mask_repl = [], []
    else:
        text_off, _ = text
        text_base = scan.resolve_text_base(data, 0, text_off, pcln)
        _, setsig_raw, setsig_repl = _find_in_func(
            data, pcln, text_base, sig.SETSIG_FUNC,
            sig.SETSIG_TARGET, sig.SETSIG_REPLACEMENT,
        )
        _, mask_raw, mask_repl = _find_in_func(
            data, pcln, text_base, sig.RTSIGPROCMASK_FUNC,
            sig.RTSIGPROCMASK_TARGET, sig.RTSIGPROCMASK_REPLACEMENT,
        )

    report["observed_counts"] = {
        "rt_sigaction": {"raw": len(raw_matches), "replacement": len(repl_matches)},
        "setsig_mask": {"raw": len(setsig_raw), "replacement": len(setsig_repl)},
        "rtsigprocmask": {"raw": len(mask_raw), "replacement": len(mask_repl)},
    }
    report["offsets"] = {
        "raw": hex_list(raw_matches),
        "replacement": hex_list(repl_matches),
        "setsig_raw": hex_list(setsig_raw),
        "setsig_replacement": hex_list(setsig_repl),
        "rtsigprocmask_raw": hex_list(mask_raw),
        "rtsigprocmask_replacement": hex_list(mask_repl),
    }

    sites = [
        ("rt_sigaction", raw_matches, repl_matches, EXPECTED, sig.REPLACEMENT),
        ("setsig_mask", setsig_raw, setsig_repl, 1, sig.SETSIG_REPLACEMENT),
        ("rtsigprocmask", mask_raw, mask_repl, 1, sig.RTSIGPROCMASK_REPLACEMENT),
    ]

    for label, raw_list, repl_list, exp, _ in sites:
        total = len(raw_list) + len(repl_list)
        if total == 0:
            msg = "missing %s signature (expected %d)" % (label, exp)
            if not base.run_missing(report, allow_missing, TAG, log, msg):
                return False, report
        elif total != exp:
            report["messages"].append(
                "unexpected %s count %d (expected %d)" % (label, total, exp)
            )
            log("[%s] ERROR: %s" % (TAG, report["messages"][-1]))
            return False, report

    if verify:
        ok = all(
            len(raw_list) == 0 and len(repl_list) == exp
            for _, raw_list, repl_list, exp, _ in sites
        )
        return base.run_verify(
            report, ok, TAG, log,
            detail=" (rt_sigaction=%d setsig=%d rtsigprocmask=%d)" % (
                len(repl_matches), len(setsig_repl), len(mask_repl),
            ),
        ), report

    n_changes = sum(len(raw_list) for _, raw_list, _, _, _ in sites)
    if n_changes == 0:
        return base.run_already(
            report, TAG, log,
            detail=" (rt_sigaction=%d setsig=%d rtsigprocmask=%d)" % (
                len(repl_matches), len(setsig_repl), len(mask_repl),
            ),
        ), report

    for _, raw_list, _, _, repl_bytes in sites:
        for off in raw_list:
            data[off:off + len(repl_bytes)] = repl_bytes

    report["changed"] = n_changes
    report["state"] = "dry-run" if dry_run else "patched"
    if dry_run:
        log("[%s] dry-run: %d site(s) would be patched" % (TAG, n_changes))
        return True, report

    base.commit_write(
        target_path, data, log, TAG,
        "patched %d site(s) (rt_sigaction=%d setsig=%d rtsigprocmask=%d)" % (
            n_changes, len(raw_matches), len(setsig_raw), len(mask_raw),
        ),
    )
    return True, report


if __name__ == "__main__":
    sys.exit(_cli.main(run,
                       usage="Usage: python3 -m groups.sigill.module <binary> "
                             "[--verify|--dry-run|--allow-missing]"))
