// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix.core;

/** Marker interface for exceptions carrying an HTTP status code for diagnostic formatting. */
public interface HttpStatusCarrier {
    int httpStatus();
}
