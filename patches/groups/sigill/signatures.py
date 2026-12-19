"""Constants and signatures for ARMv8.0-A SIGILL preservation patch.

Protects the LD_PRELOAD liblse_compat.so SIGILL handler across the entire
process lifetime on ARMv8.0-A CPUs (without hardware LSE atomics):

  1. runtime.rt_sigaction:
     Skip Go's rt_sigaction syscall for SIGILL (4) so Go never overwrites
     liblse_compat.so's kernel SIGILL handler.
  2. runtime.setsig:
     Change sa.sa_mask initialization from `mov x3, #-1` (~0ULL) to
     `mov x3, #-9` (~(1ULL << (SIGILL-1))) so Go signal handlers (SIGURG
     10ms async preemption, SIGCHLD, SIGPROF, etc.) never mask SIGILL while
     executing. On Linux, a synchronous SIGILL raised while SIGILL is masked
     causes force_sig_info_to_task() to reset SIGILL to SIG_DFL and kill the
     process immediately with exit code 132 without invoking liblse_compat.so.
  3. runtime.rtsigprocmask:
     Clear the SIGILL bit (bit 3 = 0x8) whenever Go calls rt_sigprocmask with
     SIG_BLOCK (0) or SIG_SETMASK (2) and a non-NULL newset (e.g. runtime.sigblock
     around fork/exec), copying the sanitized mask to the dead scalar stack slot
     [sp, #8] so read-only .rodata sigsets (sigset_all) are never written to.
"""

# 1. runtime.rt_sigaction (32 bytes)
TARGET = bytes.fromhex("e00740f9e10b40f9e20f40f9e31340f9c81080d2010000d4e02b00b9c0035fd6")
REPLACEMENT = bytes.fromhex("e08740a9e28f41a91f1000f1c81080d240000054010000d4ff2b00b9c0035fd6")
EXPECTED = 1

# 2. runtime.setsig: mov x3, #-1 ; str x3, [sp, #0x40] -> mov x3, #-9 ; str x3, [sp, #0x40]
SETSIG_FUNC = "runtime.setsig"
SETSIG_TARGET = bytes.fromhex("03008092e32300f9")
SETSIG_REPLACEMENT = bytes.fromhex("03018092e32300f9")

# 3. runtime.rtsigprocmask (48 bytes): strip SIGILL bit (0x8) on SIG_BLOCK / SIG_SETMASK
RTSIGPROCMASK_FUNC = "runtime.rtsigprocmask"
RTSIGPROCMASK_TARGET = bytes.fromhex(
    "e00b80b9"  # ldrsw x0, [sp, #8]
    "e10b40f9"  # ldr   x1, [sp, #16]
    "e20f40f9"  # ldr   x2, [sp, #24]
    "e32380b9"  # ldrsw x3, [sp, #32]
    "e81080d2"  # mov   x8, #135 (SYS_rt_sigprocmask)
    "010000d4"  # svc   #0
    "1ffc3fb1"  # cmn   x0, #0xfff
    "63000054"  # b.lo  +0xc
    "e0031faa"  # mov   x0, xzr
    "000000f9"  # str   x0, [x0]
    "c0035fd6"  # ret
    "00000000"  # padding
)
RTSIGPROCMASK_REPLACEMENT = bytes.fromhex(
    "e00b80b9"  # ldrsw x0, [sp, #8]
    "e10b41a9"  # ldp   x1, x2, [sp, #16]
    "e32380b9"  # ldrsw x3, [sp, #32]
    "c10000b4"  # cbz   x1, +0x18 (mov x8, #135)
    "a0000037"  # tbnz  w0, #0, +0x14 (skip if SIG_UNBLOCK == 1)
    "290040f9"  # ldr   x9, [x1]
    "29f97c92"  # and   x9, x9, #0xfffffffffffffff7 (clear SIGILL bit 3)
    "e90700f9"  # str   x9, [sp, #8] (dead scalar arg0+pad slot, 8B aligned)
    "e1230091"  # add   x1, sp, #8
    "e81080d2"  # mov   x8, #135 (SYS_rt_sigprocmask)
    "010000d4"  # svc   #0
    "c0035fd6"  # ret
)

assert len(TARGET) == 32
assert len(REPLACEMENT) == 32
assert len(SETSIG_TARGET) == 8
assert len(SETSIG_REPLACEMENT) == 8
assert len(RTSIGPROCMASK_TARGET) == 48
assert len(RTSIGPROCMASK_REPLACEMENT) == 48
