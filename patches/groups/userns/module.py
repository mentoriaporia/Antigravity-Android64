"""Android kernel CONFIG_USER_NS=n detection fix for exebox.userNamespacesBlocked.

Upstream exebox.userNamespacesBlocked checks whether /proc/sys/user/max_user_namespaces
equals "0", but ignores ENOENT when the file does not exist at all (which is the
case on every Android kernel compiled with CONFIG_USER_NS=n). As a result,
exebox.Availability() falsely reports sandboxAvailable=true on Android, causing
maybeEnrollNewUserInAutoMode and Default/Auto presets to invoke clone(CLONE_NEWUSER)
and fail with EINVAL ("fork/exec .../libloader.so: invalid argument", Issue #6).

This patch redirects the ENOENT branch of the max_user_namespaces check inside
exebox.userNamespacesBlocked (resolved dynamically via Go pclntab) directly to the
existing "user namespaces are disabled" return block, while leaving kernels that
actually expose /proc/sys/user/max_user_namespaces > 0 untouched.
"""

import sys

from patch_lib import cli as _cli
from patch_lib import module_base as mb
from groups.userns import analyze as _analyze, signatures as sig

GROUP_ID = "userns"
GROUP = "userns"
FILE = "userns"
DESCRIPTION = (
    "Treat missing /proc/sys/user/max_user_namespaces (CONFIG_USER_NS=n on Android) "
    "as unavailable in exebox.userNamespacesBlocked."
)
TAG = "patch_userns"


def run(target_path, verify=False, dry_run=False, allow_missing=False, log=print):
    report = mb.new_report(
        GROUP_ID,
        GROUP,
        FILE,
        DESCRIPTION,
        expected_counts={"max_user_namespaces_enoent": 1},
        observed_counts={},
        offsets={},
    )

    data = mb.read_target(target_path, report)
    if data is None:
        return False, report

    res = _analyze.analyze(data)
    if "error" in res:
        if res.get("missing"):
            return mb.run_missing(report, allow_missing, TAG, log, res["error"]), report
        report["state"] = "error"
        report["messages"].append(res["error"])
        log("[%s] ERROR: %s" % (TAG, res["error"]))
        return False, report

    raw_sites = res["raw"]
    pat_sites = res["patched"]
    report["observed_counts"] = {
        "raw": len(raw_sites),
        "patched": len(pat_sites),
    }
    report["offsets"] = {
        "function": hex(res["fn_entry"]),
        "raw": [hex(off) for off, _ in raw_sites],
        "patched": [hex(off) for off, _ in pat_sites],
    }

    if verify:
        ok = len(raw_sites) == 0 and len(pat_sites) == 1
        return mb.run_verify(report, ok, TAG, log), report

    total = len(raw_sites) + len(pat_sites)
    if total == 0:
        return mb.run_missing(
            report,
            allow_missing,
            TAG,
            log,
            "max_user_namespaces ENOENT site not found in %s" % sig.TARGET_FUNC,
        ), report
    if total != 1:
        report["state"] = "error"
        msg = "expected 1 site in %s, got raw=%d patched=%d" % (
            sig.TARGET_FUNC,
            len(raw_sites),
            len(pat_sites),
        )
        report["messages"].append(msg)
        log("[%s] ERROR: %s" % (TAG, msg))
        return False, report

    if len(pat_sites) == 1:
        return mb.run_already(
            report,
            TAG,
            log,
            message="already patched (%s @%s)" % (sig.TARGET_FUNC, hex(pat_sites[0][0])),
        ), report

    file_off, pat_bytes = raw_sites[0]
    if dry_run:
        report["state"] = "dry-run"
        report["changed"] = 0
        report["would_change"] = 1
        msg = "would patch %s @%s" % (sig.TARGET_FUNC, hex(file_off))
        report["messages"].append(msg)
        log("[%s] %s" % (TAG, msg))
        return True, report

    data[file_off:file_off + 4] = pat_bytes
    report["state"] = "patched"
    report["changed"] = 1
    msg = "patched %s @%s" % (sig.TARGET_FUNC, hex(file_off))
    report["messages"].append(msg)
    mb.commit_write(target_path, data, log, TAG, msg)
    return True, report


if __name__ == "__main__":
    sys.exit(_cli.main(run, as_json=True))
