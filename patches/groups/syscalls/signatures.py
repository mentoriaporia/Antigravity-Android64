"""Constants and targets for the Android-seccomp syscall compatibility patch.

Android's seccomp policy TRAPs newer Linux syscalls (killing the process with
SIGSYS instead of returning ENOSYS, preventing Go's runtime fallbacks from
running—especially on Android 7–10 / kernels < 5.3):

  1. Direct syscall-number retargets (MOVZ Xn, #old -> #new):
       syscall.faccessat2  : MOVZ X0, #439 -> #48  (faccessat)
       syscall.fchmodat2   : MOVZ X0, #452 -> #53  (fchmodat)
       x/sys/unix.Faccessat2: MOVZ X1, #439 -> #48 (faccessat)

  2. ENOSYS fallbacks (skip blocked syscall, return syscall.ENOSYS=38 so Go
     automatically uses its built-in POSIX fallback path):
       internal/syscall/unix.PidFDOpen      (434, pidfd_open)
       internal/syscall/unix.CopyFileRange  (285, copy_file_range)
       x/sys/unix.PidfdOpen                 (434, pidfd_open)
"""

FACCESSAT2, FACCESSAT = 439, 48
FCHMODAT2, FCHMODAT = 452, 53
PIDFD_OPEN = 434
COPY_FILE_RANGE = 285
ENOSYS = 38

KNOWN_FUNC = "runtime.memmove"

# (func_name, reg_idx, old_imm, new_imm, required_in_primary)
TARGETS = (
    ("syscall.faccessat2", 0, FACCESSAT2, FACCESSAT, True),
    ("syscall.fchmodat2", 0, FCHMODAT2, FCHMODAT, True),
    ("google3/third_party/golang/go_sys/unix/unix.Faccessat2", 1, FACCESSAT2, FACCESSAT, False),
)

# Functions whose blocked syscall is replaced with an in-place ENOSYS return
# (func_name, kind, syscall_imm, required_in_primary)
ENOSYS_TARGETS = (
    ("internal/syscall/unix.PidFDOpen", "pidfd_open", PIDFD_OPEN, True),
    ("internal/syscall/unix.CopyFileRange", "copy_file_range", COPY_FILE_RANGE, True),
    ("google3/third_party/golang/go_sys/unix/unix.PidfdOpen", "unix_pidfd_open", PIDFD_OPEN, False),
)
