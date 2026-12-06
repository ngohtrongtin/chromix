// SPDX-License-Identifier: GPL-3.0-or-later
#pragma once

#include "devtools_locator.h"

#include <array>
#include <cerrno>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <sys/auxv.h>
#include <sys/mman.h>
#include <unistd.h>

#ifndef MAP_FIXED_NOREPLACE
#define MAP_FIXED_NOREPLACE 0x100000
#endif

namespace chromix::devtools {

inline bool relative32(uintptr_t base, uintptr_t target, int32_t& out) {
    if (target >= base) {
        if (target - base > static_cast<uint64_t>(INT32_MAX)) return false;
        out = static_cast<int32_t>(target - base);
    } else {
        if (base - target > static_cast<uint64_t>(INT32_MAX) + 1u) return false;
        out = static_cast<int32_t>(-static_cast<int64_t>(base - target));
    }
    return true;
}

inline int btiProtection() {
#if defined(__aarch64__)
    return (getauxval(AT_HWCAP2) & (1ul << 17)) ? 0x10 : 0;
#else
    return 0;
#endif
}

// Emits a 32-byte BTI tail-branch relay:
//   bti c
//   ldr x16, .+12
//   br  x16
//   nop
//   .quad target
inline void emitTailRelay(uint8_t* dst, uintptr_t target) {
    constexpr uint32_t code[4] = {
        0xd503245fu,  // bti c
        0x58000070u,  // ldr x16, #12
        0xd61f0200u,  // br  x16
        0xd503201fu,  // nop
    };
    std::memcpy(dst, code, sizeof(code));
    const uint64_t t = target;
    std::memcpy(dst + 16, &t, sizeof(t));
    std::memset(dst + 24, 0, 8);
}

// Emits a 16-byte BTI noop (`bti c; ret`) or return-false (`bti c; mov w0, #0; ret`).
inline void emitReturnConst(uint8_t* dst, bool zero_w0) {
    const uint32_t code[4] = {
        0xd503245fu,                          // bti c
        zero_w0 ? 0x52800000u : 0xd503201fu,  // mov w0, #0  OR  nop
        0xd65f03c0u,                          // ret
        0xd503201fu,                          // nop
    };
    std::memcpy(dst, code, sizeof(code));
}

// Emits a 96-byte AAPCS64 pre-call wrapper preserving ALL argument registers x0..x7 AND
// indirect-result register x8 + x30, calling `void pre_fn(void* x0)`, then tail-branching
// to `original_target` with every register intact.
// Safe for virtual methods returning std::string by hidden x8 pointer (e.g. GetTitle).
inline void emitPreCallWrapper(uint8_t* dst, uintptr_t pre_fn, uintptr_t original_target) {
    // Layout:
    //  +0x00: bti c
    //  +0x04: stp x29, x30, [sp, #-0x60]!
    //  +0x08: mov x29, sp
    //  +0x0c: stp x0, x1, [sp, #0x10]
    //  +0x10: stp x2, x3, [sp, #0x20]
    //  +0x14: stp x4, x5, [sp, #0x30]
    //  +0x18: stp x6, x7, [sp, #0x40]
    //  +0x1c: str x8, [sp, #0x50]
    //  +0x20: ldr x16, #48          ; literal at +0x50 (pre_fn)
    //  +0x24: blr x16
    //  +0x28: ldr x8, [sp, #0x50]
    //  +0x2c: ldp x6, x7, [sp, #0x40]
    //  +0x30: ldp x4, x5, [sp, #0x30]
    //  +0x34: ldp x2, x3, [sp, #0x20]
    //  +0x38: ldp x0, x1, [sp, #0x10]
    //  +0x3c: ldp x29, x30, [sp], #0x60
    //  +0x40: ldr x16, #24          ; literal at +0x58 (original_target)
    //  +0x44: br  x16
    //  +0x48: nop
    //  +0x4c: nop
    //  +0x50: .quad pre_fn
    //  +0x58: .quad original_target
    constexpr uint32_t code[20] = {
        0xd503245fu,  // +0x00 bti c
        0xa9ba7bfdu,  // +0x04 stp x29, x30, [sp, #-0x60]!
        0x910003fdu,  // +0x08 mov x29, sp
        0xa90107e0u,  // +0x0c stp x0, x1, [sp, #0x10]
        0xa9020fe2u,  // +0x10 stp x2, x3, [sp, #0x20]
        0xa90317e4u,  // +0x14 stp x4, x5, [sp, #0x30]
        0xa9041fe6u,  // +0x18 stp x6, x7, [sp, #0x40]
        0xf9002be8u,  // +0x1c str x8, [sp, #0x50]
        0x58000190u,  // +0x20 ldr x16, +0x30 -> +0x50
        0xd63f0200u,  // +0x24 blr x16
        0xf9402be8u,  // +0x28 ldr x8, [sp, #0x50]
        0xa9441fe6u,  // +0x2c ldp x6, x7, [sp, #0x40]
        0xa94317e4u,  // +0x30 ldp x4, x5, [sp, #0x30]
        0xa9420fe2u,  // +0x34 ldp x2, x3, [sp, #0x20]
        0xa94107e0u,  // +0x38 ldp x0, x1, [sp, #0x10]
        0xa8c67bfdu,  // +0x3c ldp x29, x30, [sp], #0x60
        0x580000d0u,  // +0x40 ldr x16, +0x18 -> +0x58
        0xd61f0200u,  // +0x44 br  x16
        0xd503201fu,  // +0x48 nop
        0xd503201fu,  // +0x4c nop
    };
    std::memcpy(dst, code, sizeof(code));
    const uint64_t p = pre_fn;
    const uint64_t o = original_target;
    std::memcpy(dst + 0x50, &p, sizeof(p));
    std::memcpy(dst + 0x58, &o, sizeof(o));
}

struct ShadowBlock {
    void* mapping = MAP_FAILED;
    size_t mapping_size = 0;
    uintptr_t rfh_shadow_vtable = 0;
    uintptr_t observer_vtable = 0;

    void release() {
        if (mapping != MAP_FAILED && mapping_size) {
            munmap(mapping, mapping_size);
        }
        mapping = MAP_FAILED;
        mapping_size = 0;
        rfh_shadow_vtable = 0;
        observer_vtable = 0;
    }
};

struct ShadowCallbacks {
    uintptr_t attach_session_hook = 0;
    uintptr_t get_title_pre_hook = 0;
    uintptr_t observer_seen = 0;
    uintptr_t observer_attached = 0;
    uintptr_t observer_destroyed = 0;
};

struct ShadowDiag {
    const char* stage = "ok";
    int err = 0;
    uintptr_t addr = 0;
};

inline bool allSlotsInRange(const Image& image, const Located& loc, uintptr_t vt_base) {
    for (uint32_t s = 0; s < loc.rfh_vtable_slots; ++s) {
        int32_t d = 0;
        const uintptr_t fn = image.entry(loc.rfh_vtable, s);
        if (!fn || !relative32(vt_base, fn, d)) return false;
    }
    return true;
}

inline void* allocateNearRange(const Image& image, const Located& loc, size_t page_size, size_t total,
                               ShadowDiag* diag) {
    uintptr_t min_fn = UINTPTR_MAX;
    uintptr_t max_fn = 0;
    for (uint32_t s = 0; s < loc.rfh_vtable_slots; ++s) {
        const uintptr_t fn = image.entry(loc.rfh_vtable, s);
        if (!fn) {
            if (diag) { diag->stage = "zero_slot"; diag->addr = s; }
            return MAP_FAILED;
        }
        if (fn < min_fn) min_fn = fn;
        if (fn > max_fn) max_fn = fn;
    }
    constexpr uintptr_t kMaxDelta = static_cast<uintptr_t>(INT32_MAX) - 0x100000u;
    const uintptr_t lo = max_fn > kMaxDelta
            ? ((max_fn - kMaxDelta + page_size - 1) & ~(page_size - 1))
            : page_size;
    const uintptr_t hi = (UINTPTR_MAX - min_fn > kMaxDelta ? min_fn + kMaxDelta : UINTPTR_MAX - total)
            & ~(page_size - 1);
    if (lo >= hi || hi - lo < total) {
        if (diag) { diag->stage = "span_too_wide"; diag->addr = max_fn - min_fn; }
        return MAP_FAILED;
    }

    auto tryFixed = [&](uintptr_t cand) -> void* {
        cand &= ~(page_size - 1);
        if (cand < lo || cand + total > hi) return MAP_FAILED;
        void* p = mmap(reinterpret_cast<void*>(cand), total, PROT_READ | PROT_WRITE,
                       MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED_NOREPLACE, -1, 0);
        if (p == MAP_FAILED) return MAP_FAILED;
        if (reinterpret_cast<uintptr_t>(p) != cand || !allSlotsInRange(image, loc, reinterpret_cast<uintptr_t>(p) + 0x100)) {
            munmap(p, total);
            return MAP_FAILED;
        }
        return p;
    };

    // 1. Scan /proc/self/maps for an actual unmapped gap inside [lo, hi].
    if (FILE* fp = std::fopen("/proc/self/maps", "r")) {
        char line[512];
        uintptr_t prev_end = lo;
        while (std::fgets(line, sizeof(line), fp)) {
            unsigned long long start = 0, end = 0;
            if (std::sscanf(line, "%llx-%llx", &start, &end) != 2) continue;
            if (end <= lo) continue;
            const uintptr_t gap_start = prev_end > lo ? prev_end : lo;
            const uintptr_t gap_end = start < hi ? static_cast<uintptr_t>(start) : hi;
            if (gap_end > gap_start && gap_end - gap_start >= total) {
                const uintptr_t pad = (gap_end - gap_start >= total + 0x20000u) ? 0x10000u : 0u;
                const uintptr_t cand = (gap_start + pad + page_size - 1) & ~(page_size - 1);
                if (void* p = tryFixed(cand); p != MAP_FAILED) {
                    std::fclose(fp);
                    return p;
                }
            }
            if (start >= hi) break;
            if (static_cast<uintptr_t>(end) > prev_end) prev_end = static_cast<uintptr_t>(end);
        }
        if (prev_end < hi && hi - prev_end >= total) {
            const uintptr_t cand = (prev_end + page_size - 1) & ~(page_size - 1);
            if (void* p = tryFixed(cand); p != MAP_FAILED) {
                std::fclose(fp);
                return p;
            }
        }
        std::fclose(fp);
    }

    // 2. Fallback: page-aligned probes around rfh_vtable.
    int last_err = 0;
    for (unsigned attempt = 0; attempt < 128; ++attempt) {
        const int64_t dist = static_cast<int64_t>((attempt + 1) / 2) * 16 * 1024 * 1024;
        const uintptr_t raw_hint = attempt ? addSigned(loc.rfh_vtable, (attempt & 1u) ? dist : -dist) : 0;
        const uintptr_t hint = raw_hint & ~(page_size - 1);
        if (attempt && (!hint || hint < lo || hint + total > hi)) continue;
        void* cand = mmap(reinterpret_cast<void*>(hint), total, PROT_READ | PROT_WRITE,
                          MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (cand == MAP_FAILED) {
            last_err = errno;
            continue;
        }
        if (allSlotsInRange(image, loc, reinterpret_cast<uintptr_t>(cand) + 0x100)) {
            return cand;
        }
        if (diag) diag->addr = reinterpret_cast<uintptr_t>(cand);
        munmap(cand, total);
    }
    if (diag) {
        diag->stage = "mmap_range";
        diag->err = last_err;
    }
    return MAP_FAILED;
}

// Allocates two adjacent anonymous pages within +-2 GiB of libchrome.so:
//   Page 0 (PROT_READ only):     rfh_shadow_vtable + observer_vtable (no RWX, zero apk_data_file writes!)
//   Page 1 (PROT_READ|PROT_EXEC|BTI): BTI relay stubs & GetTitle pre-call wrapper.
inline bool buildShadowBlock(const Image& image, const Located& loc, const ShadowCallbacks& cb,
                             size_t page_size, int bti, ShadowBlock& out, ShadowDiag* diag = nullptr) {
    out = ShadowBlock{};
    if (diag) *diag = ShadowDiag{};
    if (page_size < 4096 || page_size > 65536 || (page_size & (page_size - 1))) {
        if (diag) diag->stage = "bad_pagesize";
        return false;
    }
    if (loc.rfh_vtable_slots < 38 || loc.rfh_vtable_slots > 128) {
        if (diag) { diag->stage = "bad_slots"; diag->addr = loc.rfh_vtable_slots; }
        return false;
    }

    const size_t total = page_size * 2;
    void* mem = allocateNearRange(image, loc, page_size, total, diag);
    if (mem == MAP_FAILED) return false;

    auto* data_page = static_cast<uint8_t*>(mem);
    auto* code_page = data_page + page_size;
    const uintptr_t code_base = reinterpret_cast<uintptr_t>(code_page);

    // Emit relays onto code_page.
    constexpr size_t kOffNoop = 0x00;
    constexpr size_t kOffRetFalse = 0x10;
    constexpr size_t kOffAttachSess = 0x20;
    constexpr size_t kOffObsSeen = 0x40;
    constexpr size_t kOffObsAttached = 0x60;
    constexpr size_t kOffObsDestroyed = 0x80;
    constexpr size_t kOffGetTitleWrap = 0x100;

    emitReturnConst(code_page + kOffNoop, false);
    emitReturnConst(code_page + kOffRetFalse, true);
    emitTailRelay(code_page + kOffAttachSess, cb.attach_session_hook);
    emitTailRelay(code_page + kOffObsSeen, cb.observer_seen);
    emitTailRelay(code_page + kOffObsAttached, cb.observer_attached);
    emitTailRelay(code_page + kOffObsDestroyed, cb.observer_destroyed);
    emitPreCallWrapper(code_page + kOffGetTitleWrap, cb.get_title_pre_hook, loc.rfh_get_title);

    // Build RenderFrameDevToolsAgentHost shadow relative vtable at data_page + 0x100.
    // Preserve negative-offset Clang whole-program virtual constant propagation metadata
    // (e.g. GetSessionMode() at [vptr, #-0xc]) by copying the preceding 64 bytes verbatim.
    std::memset(data_page, 0, page_size);
    constexpr size_t kRfhVtOffset = 0x100;
    constexpr size_t kVtableMetaBytes = 64;
    const uintptr_t rfh_vt = reinterpret_cast<uintptr_t>(data_page) + kRfhVtOffset;
    for (size_t off = 4; off <= kVtableMetaBytes; off += 4) {
        uint32_t meta = 0;
        if (image.read(loc.rfh_vtable - off, meta)) {
            std::memcpy(data_page + kRfhVtOffset - off, &meta, sizeof(meta));
        }
    }
    auto* rfh_slots = reinterpret_cast<int32_t*>(rfh_vt);
    const uint32_t attach_slot = loc.attach_session_offset / 4u;
    const uint32_t title_slot = loc.get_title_offset / 4u;
    for (uint32_t s = 0; s < loc.rfh_vtable_slots; ++s) {
        uintptr_t target = image.entry(loc.rfh_vtable, s);
        if (s == attach_slot) target = code_base + kOffAttachSess;
        else if (s == title_slot) target = code_base + kOffGetTitleWrap;
        if (!relative32(rfh_vt, target, rfh_slots[s])) {
            munmap(mem, total);
            return false;
        }
    }

    // Build DevToolsAgentHostObserver relative vtable (10 slots) at data_page + 0x500.
    const uintptr_t obs_vt = reinterpret_cast<uintptr_t>(data_page) + 0x500;
    auto* obs_slots = reinterpret_cast<int32_t*>(obs_vt);
    const uintptr_t obs_targets[10] = {
        code_base + kOffNoop,          // slot 0: ~dtor
        code_base + kOffNoop,          // slot 1: deleting ~dtor
        code_base + kOffRetFalse,      // slot 2 (+0x08): ShouldForceDevToolsAgentHostCreation() -> false
        code_base + kOffObsSeen,       // slot 3 (+0x0c): DevToolsAgentHostCreated(host)
        code_base + kOffObsSeen,       // slot 4 (+0x10): DevToolsAgentHostNavigated(host)
        code_base + kOffNoop,          // slot 5 (+0x14): DevToolsAgentHostProcessChanged(host)
        code_base + kOffObsAttached,   // slot 6 (+0x18): DevToolsAgentHostAttached(host)
        code_base + kOffNoop,          // slot 7 (+0x1c): DevToolsAgentHostDetached(host)
        code_base + kOffNoop,          // slot 8 (+0x20): DevToolsAgentHostCrashed(host, status)
        code_base + kOffObsDestroyed,  // slot 9 (+0x24): DevToolsAgentHostDestroyed(host)
    };
    for (size_t s = 0; s < 10; ++s) {
        if (!relative32(obs_vt, obs_targets[s], obs_slots[s])) {
            munmap(mem, total);
            return false;
        }
    }

    __builtin___clear_cache(reinterpret_cast<char*>(code_page),
                            reinterpret_cast<char*>(code_page + 0x180));

    if (mprotect(data_page, page_size, PROT_READ) != 0) {
        if (diag) { diag->stage = "mprotect_data"; diag->err = errno; diag->addr = reinterpret_cast<uintptr_t>(data_page); }
        munmap(mem, total);
        return false;
    }
    if (mprotect(code_page, page_size, PROT_READ | PROT_EXEC | bti) != 0) {
        const int first_err = errno;
        if (bti == 0 || mprotect(code_page, page_size, PROT_READ | PROT_EXEC) != 0) {
            if (diag) { diag->stage = "mprotect_code"; diag->err = first_err; diag->addr = code_base; }
            munmap(mem, total);
            return false;
        }
    }

    out.mapping = mem;
    out.mapping_size = total;
    out.rfh_shadow_vtable = rfh_vt;
    out.observer_vtable = obs_vt;
    return true;
}

}  // namespace chromix::devtools
