"""Pure signature analysis for the eligibility and voice gate patches."""

from groups.gates import signatures as sig
from patch_lib import elf, scan


def resolve_voice_cfg_s2_target(data):
    """Resolve file offset of buildProductAPICustomAgentSpec via Go pclntab."""
    text = elf.parse_text_section(data, 0)
    if text is None:
        return None
    text_off, text_sz = text
    pcln = scan.find_pclntab(data, 0, len(data))
    if pcln is None:
        return None
    text_base = scan.resolve_text_base(data, 0, text_off, pcln)
    found = scan.find_function(data, pcln, sig.VOICE_CFG_S2_TARGET_FUNC)
    if found is None:
        return None
    entry_off, _ = found
    target = text_base + entry_off
    if not (text_off <= target < text_off + text_sz):
        return None
    return target


def analyze(data):
    """Return a dict with raw/patched site offsets. Pure, no IO."""
    raw_cli = [m.start() for m in sig.SIG_CLI.finditer(data)]
    raw_mgr = [m.start() for m in sig.SIG_MGR.finditer(data)]
    pat_cli = [m.start() for m in sig.PATCHED_CLI.finditer(data)]
    pat_mgr = [m.start() for m in sig.PATCHED_MGR.finditer(data)]
    raw_vrel = [m.start() for m in sig.SIG_VOICE_RELAY.finditer(data)]
    pat_vrel = [m.start() for m in sig.PATCHED_VOICE_RELAY.finditer(data)]
    raw_vall = [m.start() for m in sig.SIG_VOICE_ALLOWED.finditer(data)]
    pat_vall = [m.start() for m in sig.PATCHED_VOICE_ALLOWED.finditer(data)]
    raw_vc1 = [m.start() for m in sig.SIG_VOICE_CFG_S1.finditer(data)]
    pat_vc1 = [m.start() for m in sig.PATCHED_VOICE_CFG_S1.finditer(data)]
    raw_vc2 = [m.start() for m in sig.SIG_VOICE_CFG_S2.finditer(data)]
    vc2_target = resolve_voice_cfg_s2_target(data)
    pat_vc2 = []
    stale_vc2 = []
    for m in sig.PATCHED_VOICE_CFG_S2.finditer(data):
        off = m.start()
        if vc2_target is not None:
            expected = sig.build_voice_cfg_s2_repl(off, vc2_target)
            if bytes(data[off:off + len(expected)]) == expected:
                pat_vc2.append(off)
            else:
                stale_vc2.append(off)
        else:
            pat_vc2.append(off)
    raw_sbox_avail = [m.start() for m in sig.SIG_SBOX_AVAIL.finditer(data)]
    pat_sbox_avail = [m.start() for m in sig.PATCHED_SBOX_AVAIL.finditer(data)]
    raw_sbox_init = [m.start() for m in sig.SIG_SBOX_INIT.finditer(data)]
    pat_sbox_init = [m.start() for m in sig.PATCHED_SBOX_INIT.finditer(data)]
    raw_sbox_prep = [m.start() for m in sig.SIG_SBOX_PREP.finditer(data)]
    pat_sbox_prep = [m.start() for m in sig.PATCHED_SBOX_PREP.finditer(data)]
    return {
        "raw_cli": raw_cli,
        "raw_mgr": raw_mgr,
        "pat_cli": pat_cli,
        "pat_mgr": pat_mgr,
        "raw_vrel": raw_vrel,
        "pat_vrel": pat_vrel,
        "raw_vall": raw_vall,
        "pat_vall": pat_vall,
        "raw_vc1": raw_vc1,
        "pat_vc1": pat_vc1,
        "raw_vc2": raw_vc2,
        "pat_vc2": pat_vc2,
        "stale_vc2": stale_vc2,
        "vc2_target": vc2_target,
        "raw_sbox_avail": raw_sbox_avail,
        "pat_sbox_avail": pat_sbox_avail,
        "raw_sbox_init": raw_sbox_init,
        "pat_sbox_init": pat_sbox_init,
        "raw_sbox_prep": raw_sbox_prep,
        "pat_sbox_prep": pat_sbox_prep,
    }
