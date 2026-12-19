"""Constants and instruction masks for the Android CONFIG_USER_NS=n check."""

KNOWN_FUNC = "runtime.memmove"
TARGET_FUNC = "google3/devtools/ai/sandbox/exebox.userNamespacesBlocked"

# len("/proc/sys/user/max_user_namespaces") == 34
MAX_USERNS_PATH_LEN = 34

# AArch64 instruction encodings inside exebox.userNamespacesBlocked
BLR_MASK = 0xFFFFFC1F
BLR_OP = 0xD63F0000
CBZ_X3_PLUS_16 = 0xB4000083
MOV_X1_XZR = 0xAA1F03E1
MOV_X0_XZR = 0xAA1F03E0
CMP_X1_IMM1 = 0xF100043F
B_COND_MASK = 0xFF00001F
B_NE_COND = 0x54000001
LDRB_W2_X0 = 0x39400002
CMP_W2_CHAR_0 = 0x7100C05F
B_UNCOND_OP = 0x14000000
