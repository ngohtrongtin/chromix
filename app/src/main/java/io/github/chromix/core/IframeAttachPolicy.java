// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.core;

import java.util.List;
import java.util.Map;

/** Shared compatibility policy: attachment must not suspend a site's iframe execution. */
public final class IframeAttachPolicy {
    public static final Map<String, Object> ENABLE = Map.of("autoAttach", true,
            "waitForDebuggerOnStart", false, "flatten", true,
            "filter", List.of(Map.of("type", "iframe", "exclude", false), Map.of("exclude", true)));
    private IframeAttachPolicy() {}
}
