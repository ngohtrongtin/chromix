// SPDX-License-Identifier: GPL-3.0-or-later
// uBO hashFromStr, Copyright (C) Raymond Hill. Keep in sync with pinned cosmetic engine.
export function cosmeticHash(type, text) {
    const length = text.length;
    const step = (length + 7) >>> 3;
    let hash = ((type << 5) + type) ^ length;
    for (let i = 0; i < length; i += step) hash = ((hash << 5) + hash) ^ text.charCodeAt(i);
    return hash & 0xFFFFFF;
}
