// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.chromix;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Typed CDP transport/protocol exceptions and unified error classification shared across subsystems. */
final class CdpErrors {
    private CdpErrors() {}

    static final class ProtocolException extends IOException {
        final int code;
        final String protocolMessage;

        ProtocolException(int code, String protocolMessage) {
            super("Chrome 拒绝协议调用（" + code
                    + (protocolMessage == null || protocolMessage.isEmpty() ? "" : ": " + protocolMessage) + "）");
            this.code = code;
            this.protocolMessage = protocolMessage == null ? "" : protocolMessage;
        }
    }

    static final class SessionDetachedException extends IOException {
        SessionDetachedException() { super("iframe 已分离"); }
    }

    static final class ServiceUnavailableException extends IOException {
        ServiceUnavailableException(String message, Throwable cause) { super(message, cause); }
    }

    static Throwable unwrap(Throwable error) {
        while ((error instanceof ExecutionException || error instanceof CompletionException) && error.getCause() != null) {
            error = error.getCause();
        }
        return error;
    }

    static String message(Throwable failure) {
        if (failure == null) return "";
        failure = unwrap(failure);
        String text = failure.getMessage();
        // WebView can append the failing source line (the entire minified bundle).
        if (text != null) {
            int end = 0;
            while (end < text.length() && end < 500 && text.charAt(end) != '\n' && text.charAt(end) != '\r') end++;
            text = text.substring(0, end).trim();
            if (!text.isEmpty()) return text;
        }
        return failure.getClass().getSimpleName();
    }

    static boolean isGoneTarget(Throwable error) {
        Throwable root = unwrap(error);
        if (root instanceof SessionDetachedException) return true;
        if (root instanceof ProtocolException pe) {
            if (pe.code == -32001) return true;
            String msg = pe.protocolMessage.toLowerCase(Locale.ROOT);
            return msg.contains("session with given id")
                    || msg.contains("no target with given id")
                    || msg.contains("target closed");
        }
        String text = message(root).toLowerCase(Locale.ROOT);
        return text.contains("-32001")
                || text.contains("session with given id")
                || text.contains("no target with given id")
                || text.contains("target closed")
                || text.contains("iframe 已分离");
    }

    static boolean isAlreadyRemoved(Throwable error) {
        if (isGoneTarget(error)) return true;
        Throwable root = unwrap(error);
        String text = (root instanceof ProtocolException pe ? pe.protocolMessage : message(root)).toLowerCase(Locale.ROOT);
        return text.contains("not found")
                || text.contains("does not exist")
                || text.contains("invalid identifier")
                || text.contains("no script");
    }

    static boolean isStaleRequest(Throwable error) {
        if (isGoneTarget(error)) return true;
        Throwable root = unwrap(error);
        String text = (root instanceof ProtocolException pe ? pe.protocolMessage : message(root)).toLowerCase(Locale.ROOT);
        return text.contains("interceptionid")
                || text.contains("not found")
                || text.contains("already")
                || text.contains("invalid state")
                || text.contains("session");
    }
}
