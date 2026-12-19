/*
 * liblse_compat.c - Pure ARMv8.0-A trap-and-emulate SIGILL compatibility layer
 * for Antigravity for Android (glibc AArch64 preload).
 *
 * Emulates ARMv8.1-A / v8.2-A / v8.3-A / v8.4-A instructions on ARMv8.0-A SoCs
 * (e.g. Qualcomm bengal / Snapdragon 680/685, Cortex-A53/Kryo without LSE):
 *   - FEAT_LSE    : LDADD/LDCLR/LDEOR/LDSET/LDSMAX/LDSMIN/LDUMAX/LDUMIN/SWP,
 *                   CAS/CASA/CASL/CASAL, CASP/CASPA/CASPL/CASPAL
 *   - FEAT_LRCPC  : LDAPR/LDAPRB/LDAPRH
 *   - FEAT_LRCPC2 : LDAPUR/LDAPURB/LDAPURH/LDAPURSB/LDAPURSH/LDAPURSW/STLUR*
 *   - FEAT_DotProd: SDOT/UDOT (vector & indexed element)
 *   - FEAT_RDM    : SQRDMLAH/SQRDMLSH (vector & indexed element)
 *   - FEAT_FCMA   : FCADD/FCMLA (FP16 software-emulated, FP32, FP64)
 *
 * Hardening for Go + glibc runtimes:
 *   - Installs sigill_handler with SA_SIGINFO | SA_NODEFER | SA_ONSTACK so
 *     SIGILL on 2 KB Go goroutine stacks executes safely on Go's 32 KB gsignal
 *     alternate stack instead of overflowing the goroutine stack.
 *   - Interposes sigaction(), sigprocmask(), and pthread_sigmask() so neither
 *     glibc nor C/cgo threads can overwrite the SIGILL handler OR mask SIGILL
 *     in sa_mask / thread signal masks (Linux force_sig_info_to_task resets
 *     SIGILL to SIG_DFL and kills with code 132 if SIGILL fires while masked).
 *   - Uses 100% software IEEE-754 FP16 <-> FP32 conversion (zero hardware
 *     FEAT_FP16 instructions) and raw Linux AArch64 syscalls (zero glibc calls
 *     on the hot SIGILL emulation path).
 */

#include <stdint.h>
#include <stddef.h>
#include <stdbool.h>

/* ---- Linux AArch64 / glibc ABI definitions (verified with _Static_assert) ---- */

#define SIGILL       4
#define SIG_BLOCK    0
#define SIG_UNBLOCK  1
#define SIG_SETMASK  2

#define SA_SIGINFO   0x00000004UL
#define SA_ONSTACK   0x08000000UL
#define SA_NODEFER   0x40000000UL

#define SIG_DFL_PTR  ((void (*)(int))0)
#define SIG_IGN_PTR  ((void (*)(int))1)

#define SIGILL_MASK_BIT (1ULL << (SIGILL - 1)) /* 0x8 */

#define RTLD_NEXT_PTR ((void *)(intptr_t)-1)

#define SYS_write          64
#define SYS_tgkill         131
#define SYS_rt_sigaction   134
#define SYS_rt_sigprocmask 135
#define SYS_getpid         172
#define SYS_gettid         178

#define FPSIMD_MAGIC 0x46508001U

/* glibc AArch64 sigset_t (128 bytes = 16 x uint64_t) */
typedef struct {
    uint64_t val[16];
} glibc_sigset_t;
_Static_assert(sizeof(glibc_sigset_t) == 128, "glibc_sigset_t must be 128 bytes");

/* glibc AArch64 struct sigaction (152 bytes = 0x98) */
struct glibc_sigaction {
    union {
        void (*sa_handler)(int);
        void (*sa_sigaction)(int, void *, void *);
    } handler;
    glibc_sigset_t sa_mask;
    int sa_flags;
    int _pad;
    void (*sa_restorer)(void);
};
_Static_assert(sizeof(struct glibc_sigaction) == 0x98, "glibc_sigaction must be 0x98 bytes");
_Static_assert(offsetof(struct glibc_sigaction, sa_mask) == 0x08, "sa_mask offset");
_Static_assert(offsetof(struct glibc_sigaction, sa_flags) == 0x88, "sa_flags offset");
_Static_assert(offsetof(struct glibc_sigaction, sa_restorer) == 0x90, "sa_restorer offset");

/* Linux AArch64 kernel_sigaction for SYS_rt_sigaction (134) */
struct kernel_sigaction {
    void (*k_handler)(int, void *, void *);
    unsigned long sa_flags;
    void (*sa_restorer)(void);
    uint64_t sa_mask;
};

/* Linux AArch64 ucontext_t / sigcontext layout (verified against glibc aarch64) */
typedef struct {
    uint64_t fault_address;
    uint64_t regs[31];
    uint64_t sp;
    uint64_t pc;
    uint64_t pstate;
    uint8_t  _pad[8];
    uint8_t  __reserved[4096] __attribute__((aligned(16)));
} aarch64_mcontext_t;

typedef struct {
    unsigned long uc_flags;
    void *uc_link;
    struct {
        void *ss_sp;
        int ss_flags;
        size_t ss_size;
    } uc_stack;
    glibc_sigset_t uc_sigmask;
    uint8_t _pad_align[8];
    aarch64_mcontext_t uc_mcontext;
} aarch64_ucontext_t;

_Static_assert(offsetof(aarch64_ucontext_t, uc_mcontext) == 0xb0, "uc_mcontext offset must be 0xb0");
_Static_assert(offsetof(aarch64_ucontext_t, uc_mcontext.regs) == 0xb8, "regs[0] offset must be 0xb8");
_Static_assert(offsetof(aarch64_ucontext_t, uc_mcontext.sp) == 0x1b0, "sp offset must be 0x1b0");
_Static_assert(offsetof(aarch64_ucontext_t, uc_mcontext.pc) == 0x1b8, "pc offset must be 0x1b8");
_Static_assert(offsetof(aarch64_ucontext_t, uc_mcontext.__reserved) == 0x1d0, "__reserved offset must be 0x1d0");

struct _aarch64_ctx_local {
    uint32_t magic;
    uint32_t size;
};

struct fpsimd_ctx_local {
    struct _aarch64_ctx_local head;
    uint32_t fpsr;
    uint32_t fpcr;
    unsigned __int128 vregs[32];
};

extern void *dlsym(void *handle, const char *symbol);

/* ---- Async-signal-safe local memory & raw syscall helpers ---- */

static inline void mem_copy(void *dst, const void *src, size_t n) {
    uint8_t *d = (uint8_t *)dst;
    const uint8_t *s = (const uint8_t *)src;
    for (size_t i = 0; i < n; i++) {
        d[i] = s[i];
    }
}

static inline void mem_zero(void *dst, size_t n) {
    uint8_t *d = (uint8_t *)dst;
    for (size_t i = 0; i < n; i++) {
        d[i] = 0;
    }
}

static inline long raw_syscall0(long num) {
    register long x0 __asm__("x0");
    register long x8 __asm__("x8") = num;
    __asm__ volatile("svc #0" : "=r"(x0) : "r"(x8) : "memory");
    return x0;
}

static inline long raw_syscall3(long num, long a0, long a1, long a2) {
    register long x0 __asm__("x0") = a0;
    register long x1 __asm__("x1") = a1;
    register long x2 __asm__("x2") = a2;
    register long x8 __asm__("x8") = num;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x1), "r"(x2), "r"(x8) : "memory");
    return x0;
}

static inline long raw_syscall4(long num, long a0, long a1, long a2, long a3) {
    register long x0 __asm__("x0") = a0;
    register long x1 __asm__("x1") = a1;
    register long x2 __asm__("x2") = a2;
    register long x3 __asm__("x3") = a3;
    register long x8 __asm__("x8") = num;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x1), "r"(x2), "r"(x3), "r"(x8) : "memory");
    return x0;
}

static void log_raw(const char *s) {
    size_t len = 0;
    while (s[len]) len++;
    (void)raw_syscall3(SYS_write, 2, (long)s, (long)len);
}

static void log_hex(uint64_t val) {
    char buf[18];
    buf[0] = '0';
    buf[1] = 'x';
    for (int i = 15; i >= 0; i--) {
        int nib = (int)((val >> (i * 4)) & 0xF);
        buf[2 + (15 - i)] = (char)((nib < 10) ? ('0' + nib) : ('a' + nib - 10));
    }
    (void)raw_syscall3(SYS_write, 2, (long)buf, 18);
}

static int raw_rt_sigaction(int sig, const struct kernel_sigaction *act, struct kernel_sigaction *oact) {
    return (int)raw_syscall4(SYS_rt_sigaction, sig, (long)act, (long)oact, 8);
}

static int raw_rt_sigprocmask(int how, const uint64_t *set, uint64_t *oldset) {
    return (int)raw_syscall4(SYS_rt_sigprocmask, how, (long)set, (long)oldset, 8);
}

static struct fpsimd_ctx_local *get_fpsimd_ctx(aarch64_ucontext_t *uc) {
    uint8_t *base = uc->uc_mcontext.__reserved;
    uint8_t *end = base + sizeof(uc->uc_mcontext.__reserved) - sizeof(struct _aarch64_ctx_local);
    uint8_t *p = base;
    while (p < end) {
        struct _aarch64_ctx_local *ctx = (struct _aarch64_ctx_local *)p;
        if (ctx->magic == FPSIMD_MAGIC) {
            return (struct fpsimd_ctx_local *)p;
        }
        if (ctx->size == 0) break;
        p += ctx->size;
    }
    return NULL;
}

/* ---- Pure software IEEE-754 binary16 (FP16) <-> binary32 (FP32) ---- */

static inline float fp16_to_fp32(uint16_t h) {
    uint32_t sign = (uint32_t)(h & 0x8000U) << 16;
    uint32_t exp  = (h >> 10) & 0x1FU;
    uint32_t mant = h & 0x03FFU;
    uint32_t f_bits;

    if (exp == 0) {
        if (mant == 0) {
            f_bits = sign;
        } else {
            /* Subnormal binary16 -> normal binary32 */
            exp = 1;
            while ((mant & 0x0400U) == 0) {
                mant <<= 1;
                exp--;
            }
            mant &= 0x03FFU;
            f_bits = sign | ((exp + 112U) << 23) | (mant << 13);
        }
    } else if (exp == 31) {
        /* Inf or NaN */
        f_bits = sign | 0x7F800000U | (mant << 13);
    } else {
        f_bits = sign | ((exp + 112U) << 23) | (mant << 13);
    }

    float out;
    mem_copy(&out, &f_bits, 4);
    return out;
}

static inline uint16_t fp32_to_fp16(float f) {
    uint32_t x;
    mem_copy(&x, &f, 4);
    uint16_t sign = (uint16_t)((x >> 16) & 0x8000U);
    int32_t exp = (int32_t)((x >> 23) & 0xFFU) - 127;
    uint32_t mant = x & 0x007FFFFFU;

    if (exp == 128) {
        /* Inf or NaN */
        if (mant == 0) return (uint16_t)(sign | 0x7C00U);
        return (uint16_t)(sign | 0x7E00U | ((mant >> 13) & 0x03FFU));
    }
    if (exp > 15) {
        /* Overflow -> Inf */
        return (uint16_t)(sign | 0x7C00U);
    }
    if (exp < -14) {
        if (exp < -24) {
            return sign; /* Underflow -> +-0 */
        }
        mant |= 0x00800000U;
        uint32_t shift = (uint32_t)(-14 - exp) + 13U;
        uint32_t round_bit = 1U << (shift - 1U);
        uint32_t half_mant = (mant + round_bit) >> shift;
        return (uint16_t)(sign | half_mant);
    }
    /* Normal number with round-to-nearest-even */
    uint32_t h_exp = (uint32_t)(exp + 15);
    uint32_t round_val = mant + 0x00000FFFU + ((mant >> 13) & 1U);
    if (round_val & 0x00800000U) {
        round_val = 0;
        h_exp++;
        if (h_exp >= 31) return (uint16_t)(sign | 0x7C00U);
    }
    return (uint16_t)(sign | (h_exp << 10) | ((round_val >> 13) & 0x03FFU));
}

/* ---- Register access helpers ---- */

static struct glibc_sigaction old_sigill_act;

static inline uint64_t get_reg(const aarch64_ucontext_t *uc, unsigned reg, bool is_sp) {
    if (reg == 31) {
        return is_sp ? uc->uc_mcontext.sp : 0ULL;
    }
    return uc->uc_mcontext.regs[reg];
}

static inline void set_reg(aarch64_ucontext_t *uc, unsigned reg, uint64_t val, unsigned sz) {
    if (reg == 31) {
        return;
    }
    if (sz == 0) {
        uc->uc_mcontext.regs[reg] = (uint64_t)(uint8_t)val;
    } else if (sz == 1) {
        uc->uc_mcontext.regs[reg] = (uint64_t)(uint16_t)val;
    } else if (sz == 2) {
        uc->uc_mcontext.regs[reg] = (uint64_t)(uint32_t)val;
    } else {
        uc->uc_mcontext.regs[reg] = val;
    }
}

/* ---- ARMv8.1-A LSE & ARMv8.3/8.4-A LRCPC/LRCPC2 emulation ---- */

#define EMULATE_OP(ptr_type, s_type, ptr, s_val, opc, old_out) do { \
    ptr_type *p = (ptr_type *)(ptr); \
    ptr_type s = (ptr_type)(s_val); \
    ptr_type old; \
    switch (opc) { \
        case 0: /* LDADD / STADD */ \
            old = __atomic_fetch_add(p, s, __ATOMIC_SEQ_CST); \
            break; \
        case 1: /* LDCLR / STCLR */ \
            old = __atomic_fetch_and(p, (ptr_type)(~s), __ATOMIC_SEQ_CST); \
            break; \
        case 2: /* LDEOR / STEOR */ \
            old = __atomic_fetch_xor(p, s, __ATOMIC_SEQ_CST); \
            break; \
        case 3: /* LDSET / STSET */ \
            old = __atomic_fetch_or(p, s, __ATOMIC_SEQ_CST); \
            break; \
        case 4: { /* LDSMAX / STSMAX (signed) */ \
            ptr_type cur = __atomic_load_n(p, __ATOMIC_SEQ_CST); \
            while (1) { \
                ptr_type des = ((s_type)cur > (s_type)s) ? cur : s; \
                if (__atomic_compare_exchange_n(p, &cur, des, true, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST)) { \
                    old = cur; \
                    break; \
                } \
            } \
            break; \
        } \
        case 5: { /* LDSMIN / STSMIN (signed) */ \
            ptr_type cur = __atomic_load_n(p, __ATOMIC_SEQ_CST); \
            while (1) { \
                ptr_type des = ((s_type)cur < (s_type)s) ? cur : s; \
                if (__atomic_compare_exchange_n(p, &cur, des, true, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST)) { \
                    old = cur; \
                    break; \
                } \
            } \
            break; \
        } \
        case 6: { /* LDUMAX / STUMAX (unsigned) */ \
            ptr_type cur = __atomic_load_n(p, __ATOMIC_SEQ_CST); \
            while (1) { \
                ptr_type des = (cur > s) ? cur : s; \
                if (__atomic_compare_exchange_n(p, &cur, des, true, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST)) { \
                    old = cur; \
                    break; \
                } \
            } \
            break; \
        } \
        case 7: { /* LDUMIN / STUMIN (unsigned) */ \
            ptr_type cur = __atomic_load_n(p, __ATOMIC_SEQ_CST); \
            while (1) { \
                ptr_type des = (cur < s) ? cur : s; \
                if (__atomic_compare_exchange_n(p, &cur, des, true, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST)) { \
                    old = cur; \
                    break; \
                } \
            } \
            break; \
        } \
        case 8: /* SWP */ \
            old = __atomic_exchange_n(p, s, __ATOMIC_SEQ_CST); \
            break; \
        default: \
            return false; \
    } \
    *(old_out) = (uint64_t)old; \
} while (0)

#define EMULATE_CAS(ptr_type, ptr, compare_val, new_val, old_out) do { \
    ptr_type *p = (ptr_type *)(ptr); \
    ptr_type expected = (ptr_type)(compare_val); \
    ptr_type desired = (ptr_type)(new_val); \
    __atomic_compare_exchange_n(p, &expected, desired, false, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST); \
    *(old_out) = (uint64_t)expected; \
} while (0)

/* Pure ARMv8.0-A 128-bit CAS using LDAXP / STLXP (zero libatomic dependency) */
static inline void cas128_v80(uintptr_t addr, uint64_t *exp_lo, uint64_t *exp_hi, uint64_t new_lo, uint64_t new_hi) {
    uint64_t cur_lo, cur_hi;
    uint32_t status;
    uint64_t want_lo = *exp_lo;
    uint64_t want_hi = *exp_hi;
    __asm__ volatile(
        "1:\n"
        "  ldaxp %[clo], %[chi], [%[addr]]\n"
        "  cmp   %[clo], %[wlo]\n"
        "  ccmp  %[chi], %[whi], #0, eq\n"
        "  b.ne  2f\n"
        "  stlxp %w[st], %[nlo], %[nhi], [%[addr]]\n"
        "  cbnz  %w[st], 1b\n"
        "  b     3f\n"
        "2:\n"
        "  clrex\n"
        "3:\n"
        : [clo] "=&r"(cur_lo), [chi] "=&r"(cur_hi), [st] "=&r"(status)
        : [addr] "r"(addr), [wlo] "r"(want_lo), [whi] "r"(want_hi), [nlo] "r"(new_lo), [nhi] "r"(new_hi)
        : "cc", "memory"
    );
    *exp_lo = cur_lo;
    *exp_hi = cur_hi;
}

static bool emulate_lse(aarch64_ucontext_t *uc, uint32_t insn) {
    unsigned sz = (insn >> 30) & 3;

    /* Pattern 0: Load-Acquire RCpc (LDAPR, LDAPRB, LDAPRH) [ARMv8.3-A / FEAT_LRCPC] */
    if ((insn & 0x3FFFFC00U) == 0x38BFC000U) {
        unsigned rn = (insn >> 5) & 0x1F;
        unsigned rt = insn & 0x1F;
        uintptr_t addr = (uintptr_t)get_reg(uc, rn, true);
        uint64_t val = 0;

        switch (sz) {
            case 0: val = *(const volatile uint8_t *)addr; break;
            case 1: val = *(const volatile uint16_t *)addr; break;
            case 2: val = *(const volatile uint32_t *)addr; break;
            case 3: val = *(const volatile uint64_t *)addr; break;
        }

        __atomic_thread_fence(__ATOMIC_ACQUIRE);
        if (rt != 31) {
            set_reg(uc, rt, val, sz);
        }
        return true;
    }

    /* Pattern 1: Atomic memory ops (LDADD..LDUMIN, SWP) */
    if (((insn >> 24) & 0x3F) == 0x38 && ((insn >> 21) & 1) == 1 && ((insn >> 10) & 3) == 0) {
        unsigned rs = (insn >> 16) & 0x1F;
        unsigned rn = (insn >> 5) & 0x1F;
        unsigned rt = insn & 0x1F;
        unsigned op_bits = (insn >> 12) & 0xF;

        uintptr_t addr = (uintptr_t)get_reg(uc, rn, true);
        uint64_t s_val = get_reg(uc, rs, false);
        uint64_t old_val = 0;

        switch (sz) {
            case 0: EMULATE_OP(uint8_t, int8_t, addr, s_val, op_bits, &old_val); break;
            case 1: EMULATE_OP(uint16_t, int16_t, addr, s_val, op_bits, &old_val); break;
            case 2: EMULATE_OP(uint32_t, int32_t, addr, s_val, op_bits, &old_val); break;
            case 3: EMULATE_OP(uint64_t, int64_t, addr, s_val, op_bits, &old_val); break;
            default: return false;
        }

        if (rt != 31) {
            set_reg(uc, rt, old_val, sz);
        }
        return true;
    }

    /* Pattern 2: Compare and Swap (CAS, CASA, CASL, CASAL) */
    if (((insn >> 24) & 0x3F) == 0x08 && ((insn >> 23) & 1) == 1 && ((insn >> 21) & 1) == 1 && ((insn >> 10) & 0x1F) == 0x1F) {
        unsigned rs = (insn >> 16) & 0x1F;
        unsigned rn = (insn >> 5) & 0x1F;
        unsigned rt = insn & 0x1F;

        uintptr_t addr = (uintptr_t)get_reg(uc, rn, true);
        uint64_t compare_val = get_reg(uc, rs, false);
        uint64_t new_val = get_reg(uc, rt, false);
        uint64_t old_val = 0;

        switch (sz) {
            case 0: EMULATE_CAS(uint8_t, addr, compare_val, new_val, &old_val); break;
            case 1: EMULATE_CAS(uint16_t, addr, compare_val, new_val, &old_val); break;
            case 2: EMULATE_CAS(uint32_t, addr, compare_val, new_val, &old_val); break;
            case 3: EMULATE_CAS(uint64_t, addr, compare_val, new_val, &old_val); break;
            default: return false;
        }

        if (rs != 31) {
            set_reg(uc, rs, old_val, sz);
        }
        return true;
    }

    /* Pattern 3: Compare and Swap Pair (CASP, CASPA, CASPL, CASPAL) */
    if (((insn >> 24) & 0x3F) == 0x08 && ((insn >> 23) & 1) == 0 && ((insn >> 21) & 1) == 1 && ((insn >> 10) & 0x1F) == 0x1F) {
        unsigned rs = ((insn >> 16) & 0x1F) & ~1U;
        unsigned rn = (insn >> 5) & 0x1F;
        unsigned rt = (insn & 0x1F) & ~1U;

        uintptr_t addr = (uintptr_t)get_reg(uc, rn, true);
        unsigned bit30 = (insn >> 30) & 1;

        if (bit30 == 0) {
            uint64_t compare_val = (get_reg(uc, rs + 1, false) << 32) | (get_reg(uc, rs, false) & 0xFFFFFFFFULL);
            uint64_t new_val = (get_reg(uc, rt + 1, false) << 32) | (get_reg(uc, rt, false) & 0xFFFFFFFFULL);
            uint64_t old_val = 0;
            EMULATE_CAS(uint64_t, addr, compare_val, new_val, &old_val);
            set_reg(uc, rs, old_val & 0xFFFFFFFFULL, 2);
            set_reg(uc, rs + 1, (old_val >> 32) & 0xFFFFFFFFULL, 2);
            return true;
        } else {
            uint64_t exp_lo = get_reg(uc, rs, false);
            uint64_t exp_hi = get_reg(uc, rs + 1, false);
            uint64_t new_lo = get_reg(uc, rt, false);
            uint64_t new_hi = get_reg(uc, rt + 1, false);
            cas128_v80(addr, &exp_lo, &exp_hi, new_lo, new_hi);
            set_reg(uc, rs, exp_lo, 3);
            set_reg(uc, rs + 1, exp_hi, 3);
            return true;
        }
    }

    /* Pattern 4: RCpc2 unscaled loads & stores (LDAPUR*, STLUR*) [ARMv8.4-A] */
    if (((insn >> 24) & 0x3F) == 0x19 && ((insn >> 21) & 1) == 0 && ((insn >> 10) & 3) == 0) {
        unsigned opc = (insn >> 22) & 3;
        int32_t simm9 = (int32_t)((insn >> 12) & 0x1FF);
        if (simm9 & 0x100) {
            simm9 |= ~0x1FF;
        }
        unsigned rn = (insn >> 5) & 0x1F;
        unsigned rt = insn & 0x1F;
        uintptr_t addr = (uintptr_t)(get_reg(uc, rn, true) + (int64_t)simm9);

        if (opc == 0) {
            uint64_t s_val = get_reg(uc, rt, false);
            __atomic_thread_fence(__ATOMIC_RELEASE);
            switch (sz) {
                case 0: *(volatile uint8_t *)addr = (uint8_t)s_val; break;
                case 1: *(volatile uint16_t *)addr = (uint16_t)s_val; break;
                case 2: *(volatile uint32_t *)addr = (uint32_t)s_val; break;
                case 3: *(volatile uint64_t *)addr = (uint64_t)s_val; break;
            }
            return true;
        } else if (opc == 1) {
            uint64_t val = 0;
            switch (sz) {
                case 0: val = *(const volatile uint8_t *)addr; break;
                case 1: val = *(const volatile uint16_t *)addr; break;
                case 2: val = *(const volatile uint32_t *)addr; break;
                case 3: val = *(const volatile uint64_t *)addr; break;
            }
            __atomic_thread_fence(__ATOMIC_ACQUIRE);
            if (rt != 31) set_reg(uc, rt, val, sz);
            return true;
        } else if (opc == 2) {
            uint64_t val = 0;
            switch (sz) {
                case 0: val = (uint64_t)(int64_t)(*(const volatile int8_t *)addr); break;
                case 1: val = (uint64_t)(int64_t)(*(const volatile int16_t *)addr); break;
                case 2: val = (uint64_t)(int64_t)(*(const volatile int32_t *)addr); break;
                default: return false;
            }
            __atomic_thread_fence(__ATOMIC_ACQUIRE);
            if (rt != 31) set_reg(uc, rt, val, 3);
            return true;
        } else if (opc == 3) {
            uint64_t val = 0;
            switch (sz) {
                case 0: val = (uint64_t)(uint32_t)(int32_t)(*(const volatile int8_t *)addr); break;
                case 1: val = (uint64_t)(uint32_t)(int32_t)(*(const volatile int16_t *)addr); break;
                default: return false;
            }
            __atomic_thread_fence(__ATOMIC_ACQUIRE);
            if (rt != 31) set_reg(uc, rt, val, 2);
            return true;
        }
    }

    return false;
}

/* ---- FEAT_DotProd (SDOT / UDOT) emulation ---- */

static bool emulate_dotprod(aarch64_ucontext_t *uc, uint32_t insn) {
    bool is_vec = ((insn & 0x9fe0fc00U) == 0x0e809400U);
    bool is_elem = ((insn & 0x9fc0f400U) == 0x0f80e000U);
    if (!is_vec && !is_elem) return false;

    struct fpsimd_ctx_local *fpsimd = get_fpsimd_ctx(uc);
    if (!fpsimd) return false;

    unsigned q = (insn >> 30) & 1;
    unsigned u = (insn >> 29) & 1;
    unsigned rm = (insn >> 16) & 0x1F;
    unsigned rn = (insn >> 5) & 0x1F;
    unsigned rd = insn & 0x1F;

    uint8_t vd_copy[16], vn_copy[16], vm_copy[16];
    mem_copy(vd_copy, &fpsimd->vregs[rd], 16);
    mem_copy(vn_copy, &fpsimd->vregs[rn], 16);
    mem_copy(vm_copy, &fpsimd->vregs[rm], 16);

    uint32_t *vd32 = (uint32_t *)vd_copy;
    int num_lanes = q ? 4 : 2;

    if (is_vec) {
        for (int i = 0; i < num_lanes; i++) {
            if (u) {
                uint32_t sum = 0;
                for (int k = 0; k < 4; k++)
                    sum += (uint32_t)vn_copy[4 * i + k] * (uint32_t)vm_copy[4 * i + k];
                vd32[i] += sum;
            } else {
                int32_t sum = 0;
                const int8_t *vn_s = (const int8_t *)vn_copy;
                const int8_t *vm_s = (const int8_t *)vm_copy;
                for (int k = 0; k < 4; k++)
                    sum += (int32_t)vn_s[4 * i + k] * (int32_t)vm_s[4 * i + k];
                ((int32_t *)vd32)[i] += sum;
            }
        }
    } else {
        unsigned h = (insn >> 11) & 1;
        unsigned l = (insn >> 21) & 1;
        int m_offset = (int)(((h << 1) | l) * 4);
        for (int i = 0; i < num_lanes; i++) {
            if (u) {
                uint32_t sum = 0;
                for (int k = 0; k < 4; k++)
                    sum += (uint32_t)vn_copy[4 * i + k] * (uint32_t)vm_copy[m_offset + k];
                vd32[i] += sum;
            } else {
                int32_t sum = 0;
                const int8_t *vn_s = (const int8_t *)vn_copy;
                const int8_t *vm_s = (const int8_t *)vm_copy;
                for (int k = 0; k < 4; k++)
                    sum += (int32_t)vn_s[4 * i + k] * (int32_t)vm_s[m_offset + k];
                ((int32_t *)vd32)[i] += sum;
            }
        }
    }

    if (!q) mem_zero(vd_copy + 8, 8);
    mem_copy(&fpsimd->vregs[rd], vd_copy, 16);
    return true;
}

/* ---- FEAT_RDM (SQRDMLAH / SQRDMLSH) emulation ---- */

static inline int16_t do_sqrdmlah_h(int16_t src1, int16_t src2, int16_t src3, bool sub) {
    int32_t prod = (int32_t)src1 * (int32_t)src2;
    if (sub) prod = -prod;
    int32_t ret = (prod + ((int32_t)src3 << 15) + (1 << 14)) >> 15;
    if (ret > 32767) return 32767;
    if (ret < -32768) return -32768;
    return (int16_t)ret;
}

static inline int32_t do_sqrdmlah_s(int32_t src1, int32_t src2, int32_t src3, bool sub) {
    __int128 prod = (__int128)src1 * (__int128)src2;
    if (sub) prod = -prod;
    __int128 ret = (prod + ((__int128)src3 << 31) + ((__int128)1 << 30)) >> 31;
    if (ret > 2147483647LL) return 2147483647;
    if (ret < -2147483648LL) return -2147483648;
    return (int32_t)ret;
}

static bool emulate_rdm(aarch64_ucontext_t *uc, uint32_t insn) {
    bool is_vec = ((insn & 0xbf20f400U) == 0x2e008400U);
    bool is_elem = ((insn & 0xbf00d400U) == 0x2f00d000U);
    if (!is_vec && !is_elem) return false;

    unsigned sz = (insn >> 22) & 3;
    if (sz != 1 && sz != 2) return false;

    struct fpsimd_ctx_local *fpsimd = get_fpsimd_ctx(uc);
    if (!fpsimd) return false;

    unsigned q = (insn >> 30) & 1;
    unsigned rn = (insn >> 5) & 0x1F;
    unsigned rd = insn & 0x1F;
    bool sub = is_vec ? (((insn >> 11) & 1) != 0) : (((insn >> 13) & 1) != 0);

    uint8_t vd_copy[16], vn_copy[16];
    mem_copy(vd_copy, &fpsimd->vregs[rd], 16);
    mem_copy(vn_copy, &fpsimd->vregs[rn], 16);

    if (sz == 1) {
        int num_lanes = q ? 8 : 4;
        int16_t *vd16 = (int16_t *)vd_copy;
        const int16_t *vn16 = (const int16_t *)vn_copy;
        if (is_vec) {
            unsigned rm = (insn >> 16) & 0x1F;
            uint8_t vm_copy[16];
            mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
            const int16_t *vm16 = (const int16_t *)vm_copy;
            for (int i = 0; i < num_lanes; i++)
                vd16[i] = do_sqrdmlah_h(vn16[i], vm16[i], vd16[i], sub);
        } else {
            unsigned rm = (insn >> 16) & 0xF;
            unsigned index = (((insn >> 11) & 1) << 2) | (((insn >> 21) & 1) << 1) | ((insn >> 20) & 1);
            uint8_t vm_copy[16];
            mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
            int16_t m_elem = ((const int16_t *)vm_copy)[index];
            for (int i = 0; i < num_lanes; i++)
                vd16[i] = do_sqrdmlah_h(vn16[i], m_elem, vd16[i], sub);
        }
    } else {
        int num_lanes = q ? 4 : 2;
        int32_t *vd32 = (int32_t *)vd_copy;
        const int32_t *vn32 = (const int32_t *)vn_copy;
        if (is_vec) {
            unsigned rm = (insn >> 16) & 0x1F;
            uint8_t vm_copy[16];
            mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
            const int32_t *vm32 = (const int32_t *)vm_copy;
            for (int i = 0; i < num_lanes; i++)
                vd32[i] = do_sqrdmlah_s(vn32[i], vm32[i], vd32[i], sub);
        } else {
            unsigned rm = (insn >> 16) & 0x1F;
            unsigned index = (((insn >> 11) & 1) << 1) | ((insn >> 21) & 1);
            uint8_t vm_copy[16];
            mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
            int32_t m_elem = ((const int32_t *)vm_copy)[index];
            for (int i = 0; i < num_lanes; i++)
                vd32[i] = do_sqrdmlah_s(vn32[i], m_elem, vd32[i], sub);
        }
    }

    if (!q) mem_zero(vd_copy + 8, 8);
    mem_copy(&fpsimd->vregs[rd], vd_copy, 16);
    return true;
}

/* ---- FEAT_FCMA (FCADD / FCMLA) emulation with pure software FP16 ---- */

static bool emulate_fcma(aarch64_ucontext_t *uc, uint32_t insn) {
    bool is_fcadd = ((insn & 0xbf20ec00U) == 0x2e00e400U);
    bool is_fcmla_vec = ((insn & 0xbf20e400U) == 0x2e00c400U);
    bool is_fcmla_elem = ((insn & 0xbf009400U) == 0x2f001000U);
    if (!is_fcadd && !is_fcmla_vec && !is_fcmla_elem) return false;

    unsigned sz = (insn >> 22) & 3;
    if (sz == 0) return false;
    unsigned q = (insn >> 30) & 1;
    if (sz == 3 && !q) return false;

    struct fpsimd_ctx_local *fpsimd = get_fpsimd_ctx(uc);
    if (!fpsimd) return false;

    unsigned rn = (insn >> 5) & 0x1F;
    unsigned rd = insn & 0x1F;

    uint8_t vd_copy[16], vn_copy[16];
    mem_copy(vd_copy, &fpsimd->vregs[rd], 16);
    mem_copy(vn_copy, &fpsimd->vregs[rn], 16);

    int elements = (sz == 1) ? (q ? 8 : 4) : (sz == 2 ? (q ? 4 : 2) : 2);

    if (is_fcadd) {
        unsigned rm = (insn >> 16) & 0x1F;
        uint8_t vm_copy[16];
        mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
        unsigned rot = (insn >> 12) & 1;

        if (sz == 1) {
            uint16_t *d = (uint16_t *)vd_copy;
            const uint16_t *n = (const uint16_t *)vn_copy;
            const uint16_t *m = (const uint16_t *)vm_copy;
            for (int i = 0; i < elements; i += 2) {
                float e0 = fp16_to_fp32(n[i]);
                float m1 = fp16_to_fp32(m[i + 1]);
                float e1 = rot ? m1 : -m1;
                float e2 = fp16_to_fp32(n[i + 1]);
                float m0 = fp16_to_fp32(m[i]);
                float e3 = rot ? -m0 : m0;
                d[i]     = fp32_to_fp16(e0 + e1);
                d[i + 1] = fp32_to_fp16(e2 + e3);
            }
        } else if (sz == 2) {
            float *d = (float *)vd_copy;
            const float *n = (const float *)vn_copy;
            const float *m = (const float *)vm_copy;
            for (int i = 0; i < elements; i += 2) {
                float e0 = n[i];
                float e1 = rot ? m[i + 1] : -m[i + 1];
                float e2 = n[i + 1];
                float e3 = rot ? -m[i] : m[i];
                d[i]     = e0 + e1;
                d[i + 1] = e2 + e3;
            }
        } else {
            double *d = (double *)vd_copy;
            const double *n = (const double *)vn_copy;
            const double *m = (const double *)vm_copy;
            for (int i = 0; i < elements; i += 2) {
                double e0 = n[i];
                double e1 = rot ? m[i + 1] : -m[i + 1];
                double e2 = n[i + 1];
                double e3 = rot ? -m[i] : m[i];
                d[i]     = e0 + e1;
                d[i + 1] = e2 + e3;
            }
        }
    } else if (is_fcmla_vec) {
        unsigned rm = (insn >> 16) & 0x1F;
        uint8_t vm_copy[16];
        mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
        unsigned rot = (insn >> 11) & 3;
        int flip = rot & 1;
        int neg_imag = (rot >> 1) & 1;
        int neg_real = flip ^ neg_imag;

        if (sz == 1) {
            uint16_t *d = (uint16_t *)vd_copy;
            const uint16_t *n = (const uint16_t *)vn_copy;
            const uint16_t *m = (const uint16_t *)vm_copy;
            for (int i = 0; i < elements; i += 2) {
                float e2 = fp16_to_fp32(n[i + flip]);
                float mf = fp16_to_fp32(m[i + flip]);
                float e1 = neg_real ? -mf : mf;
                float mo = fp16_to_fp32(m[i + 1 - flip]);
                float e3 = neg_imag ? -mo : mo;
                d[i]     = fp32_to_fp16(fp16_to_fp32(d[i]) + e2 * e1);
                d[i + 1] = fp32_to_fp16(fp16_to_fp32(d[i + 1]) + e2 * e3);
            }
        } else if (sz == 2) {
            float *d = (float *)vd_copy;
            const float *n = (const float *)vn_copy;
            const float *m = (const float *)vm_copy;
            for (int i = 0; i < elements; i += 2) {
                float e2 = n[i + flip];
                float e1 = neg_real ? -m[i + flip] : m[i + flip];
                float e3 = neg_imag ? -m[i + 1 - flip] : m[i + 1 - flip];
                d[i]     += e2 * e1;
                d[i + 1] += e2 * e3;
            }
        } else {
            double *d = (double *)vd_copy;
            const double *n = (const double *)vn_copy;
            const double *m = (const double *)vm_copy;
            for (int i = 0; i < elements; i += 2) {
                double e2 = n[i + flip];
                double e1 = neg_real ? -m[i + flip] : m[i + flip];
                double e3 = neg_imag ? -m[i + 1 - flip] : m[i + 1 - flip];
                d[i]     += e2 * e1;
                d[i + 1] += e2 * e3;
            }
        }
    } else {
        unsigned rot = (insn >> 13) & 3;
        int flip = rot & 1;
        int neg_imag = (rot >> 1) & 1;
        int neg_real = flip ^ neg_imag;

        if (sz == 1) {
            unsigned rm = (insn >> 16) & 0x1F;
            unsigned index = (((insn >> 11) & 1) << 1) | ((insn >> 21) & 1);
            uint8_t vm_copy[16];
            mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
            const uint16_t *m = (const uint16_t *)vm_copy;
            float mr = fp16_to_fp32(m[2 * index + 0]);
            float mi = fp16_to_fp32(m[2 * index + 1]);
            float e1 = flip ? mi : mr;
            if (neg_real) e1 = -e1;
            float e3 = flip ? mr : mi;
            if (neg_imag) e3 = -e3;

            uint16_t *d = (uint16_t *)vd_copy;
            const uint16_t *n = (const uint16_t *)vn_copy;
            for (int i = 0; i < elements; i += 2) {
                float e2 = fp16_to_fp32(n[i + flip]);
                d[i]     = fp32_to_fp16(fp16_to_fp32(d[i]) + e2 * e1);
                d[i + 1] = fp32_to_fp16(fp16_to_fp32(d[i + 1]) + e2 * e3);
            }
        } else if (sz == 2) {
            unsigned rm = (insn >> 16) & 0x1F;
            unsigned index = (insn >> 11) & 1;
            uint8_t vm_copy[16];
            mem_copy(vm_copy, &fpsimd->vregs[rm], 16);
            const float *m = (const float *)vm_copy;
            float mr = m[2 * index + 0];
            float mi = m[2 * index + 1];
            float e1 = flip ? mi : mr;
            if (neg_real) e1 = -e1;
            float e3 = flip ? mr : mi;
            if (neg_imag) e3 = -e3;

            float *d = (float *)vd_copy;
            const float *n = (const float *)vn_copy;
            for (int i = 0; i < elements; i += 2) {
                float e2 = n[i + flip];
                d[i]     += e2 * e1;
                d[i + 1] += e2 * e3;
            }
        } else {
            return false;
        }
    }

    if (!q) mem_zero(vd_copy + 8, 8);
    mem_copy(&fpsimd->vregs[rd], vd_copy, 16);
    return true;
}

/* ---- SIGILL trap handler ---- */

static void sigill_handler(int sig, void *info, void *ucontext) {
    aarch64_ucontext_t *uc = (aarch64_ucontext_t *)ucontext;
    uintptr_t pc = (uintptr_t)uc->uc_mcontext.pc;
    uint32_t insn = *(const uint32_t *)pc;

    if (emulate_lse(uc, insn) || emulate_dotprod(uc, insn) || emulate_rdm(uc, insn) || emulate_fcma(uc, insn)) {
        uc->uc_mcontext.pc += 4;
        return;
    }

    log_raw("[lse_compat] FATAL: unhandled SIGILL at PC=");
    log_hex((uint64_t)pc);
    log_raw(" INSN=");
    log_hex((uint64_t)insn);
    log_raw("\n");

    if ((unsigned long)old_sigill_act.sa_flags & SA_SIGINFO) {
        if (old_sigill_act.handler.sa_sigaction) {
            old_sigill_act.handler.sa_sigaction(sig, info, ucontext);
            return;
        }
    } else if (old_sigill_act.handler.sa_handler &&
               old_sigill_act.handler.sa_handler != SIG_DFL_PTR &&
               old_sigill_act.handler.sa_handler != SIG_IGN_PTR) {
        old_sigill_act.handler.sa_handler(sig);
        return;
    }

    /* Reset SIGILL to SIG_DFL, ensure unblocked, and re-raise via tgkill */
    struct kernel_sigaction dfl;
    mem_zero(&dfl, sizeof(dfl));
    raw_rt_sigaction(SIGILL, &dfl, NULL);
    uint64_t unblock_mask = SIGILL_MASK_BIT;
    raw_rt_sigprocmask(SIG_UNBLOCK, &unblock_mask, NULL);
    long pid = raw_syscall0(SYS_getpid);
    long tid = raw_syscall0(SYS_gettid);
    raw_syscall3(SYS_tgkill, pid, tid, SIGILL);
}

/* ---- glibc signal interposition: protect SIGILL handler AND keep SIGILL unmasked ---- */

int sigaction(int signum, const struct glibc_sigaction *act, struct glibc_sigaction *oldact) {
    if (signum == SIGILL) {
        if (oldact) {
            mem_copy(oldact, &old_sigill_act, sizeof(old_sigill_act));
        }
        if (act) {
            mem_copy(&old_sigill_act, act, sizeof(old_sigill_act));
        }
        return 0;
    }

    typedef int (*sigaction_fn)(int, const struct glibc_sigaction *, struct glibc_sigaction *);
    static sigaction_fn real_sigaction = NULL;
    if (!real_sigaction) {
        real_sigaction = (sigaction_fn)dlsym(RTLD_NEXT_PTR, "sigaction");
    }

    struct glibc_sigaction clean_act;
    const struct glibc_sigaction *pass_act = act;
    if (act && (act->sa_mask.val[0] & SIGILL_MASK_BIT)) {
        mem_copy(&clean_act, act, sizeof(clean_act));
        clean_act.sa_mask.val[0] &= ~SIGILL_MASK_BIT;
        pass_act = &clean_act;
    }

    if (real_sigaction) {
        return real_sigaction(signum, pass_act, oldact);
    }
    return 0;
}

int sigprocmask(int how, const glibc_sigset_t *set, glibc_sigset_t *oldset) {
    typedef int (*sigprocmask_fn)(int, const glibc_sigset_t *, glibc_sigset_t *);
    static sigprocmask_fn real_sigprocmask = NULL;
    if (!real_sigprocmask) {
        real_sigprocmask = (sigprocmask_fn)dlsym(RTLD_NEXT_PTR, "sigprocmask");
    }

    glibc_sigset_t clean_set;
    const glibc_sigset_t *pass_set = set;
    if (set && (how == SIG_BLOCK || how == SIG_SETMASK) && (set->val[0] & SIGILL_MASK_BIT)) {
        mem_copy(&clean_set, set, sizeof(clean_set));
        clean_set.val[0] &= ~SIGILL_MASK_BIT;
        pass_set = &clean_set;
    }

    if (real_sigprocmask) {
        return real_sigprocmask(how, pass_set, oldset);
    }
    uint64_t old_k = 0;
    int r = raw_rt_sigprocmask(how, pass_set ? &pass_set->val[0] : NULL, oldset ? &old_k : NULL);
    if (r == 0 && oldset) {
        mem_zero(oldset, sizeof(*oldset));
        oldset->val[0] = old_k;
    }
    return r < 0 ? -1 : 0;
}

int pthread_sigmask(int how, const glibc_sigset_t *set, glibc_sigset_t *oldset) {
    typedef int (*pthread_sigmask_fn)(int, const glibc_sigset_t *, glibc_sigset_t *);
    static pthread_sigmask_fn real_pthread_sigmask = NULL;
    if (!real_pthread_sigmask) {
        real_pthread_sigmask = (pthread_sigmask_fn)dlsym(RTLD_NEXT_PTR, "pthread_sigmask");
    }

    glibc_sigset_t clean_set;
    const glibc_sigset_t *pass_set = set;
    if (set && (how == SIG_BLOCK || how == SIG_SETMASK) && (set->val[0] & SIGILL_MASK_BIT)) {
        mem_copy(&clean_set, set, sizeof(clean_set));
        clean_set.val[0] &= ~SIGILL_MASK_BIT;
        pass_set = &clean_set;
    }

    if (real_pthread_sigmask) {
        return real_pthread_sigmask(how, pass_set, oldset);
    }
    uint64_t old_k = 0;
    int r = raw_rt_sigprocmask(how, pass_set ? &pass_set->val[0] : NULL, oldset ? &old_k : NULL);
    if (r == 0 && oldset) {
        mem_zero(oldset, sizeof(*oldset));
        oldset->val[0] = old_k;
    }
    return r < 0 ? -r : 0;
}

__attribute__((constructor(101))) static void init_lse_compat(void) {
    log_raw("[lse_compat] INIT: installing kernel SIGILL handler (SA_ONSTACK)\n");

    /* Ensure SIGILL is unblocked in this thread's signal mask */
    uint64_t unblock_mask = SIGILL_MASK_BIT;
    (void)raw_rt_sigprocmask(SIG_UNBLOCK, &unblock_mask, NULL);

    struct kernel_sigaction ksa;
    mem_zero(&ksa, sizeof(ksa));
    ksa.k_handler = sigill_handler;
    ksa.sa_flags = SA_SIGINFO | SA_NODEFER | SA_ONSTACK;
    ksa.sa_restorer = NULL;
    ksa.sa_mask = 0;

    struct kernel_sigaction old_ksa;
    mem_zero(&old_ksa, sizeof(old_ksa));

    int ret = raw_rt_sigaction(SIGILL, &ksa, &old_ksa);
    if (ret != 0) {
        log_raw("[lse_compat] ERROR: raw_rt_sigaction failed with code: ");
        log_hex((uint64_t)(int64_t)ret);
        log_raw("\n");
    } else {
        log_raw("[lse_compat] SUCCESS: SIGILL handler active in Linux kernel\n");
    }
}
