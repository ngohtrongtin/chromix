package io.github.chromix.script;

import java.net.URI;
import java.util.Locale;

/** Recognizes navigation destinations, never subresources or a URL hidden in a query. */
public final class ScriptInstallLink {
    public static String address(String value) {
        try {
            if (value == null || value.length() > 4096) return null;
            // A fragment is not sent to the download server. Preserve query parameters verbatim.
            int fragment = value.indexOf('#');
            String address = ScriptRemote.url(fragment < 0 ? value : value.substring(0, fragment));
            String path = URI.create(address).getPath();
            return path != null && path.toLowerCase(Locale.ROOT).endsWith(".user.js") ? address : null;
        } catch (IllegalArgumentException ignored) { return null; }
    }

    public static boolean navigation(boolean mainFrame, boolean sameDocument, boolean rendererInitiated,
            boolean userGesture, boolean hiddenFrame, boolean sandboxed, int transition) {
        int type = transition & 0xff;
        // PageTransition: FORM_SUBMIT=7, RELOAD=8, FORWARD_BACK=0x01000000.
        // This APK optimizes away NavigationHandle.isPost; exclude all form submissions.
        return mainFrame && !sameDocument && !hiddenFrame && !sandboxed
                && (!rendererInitiated || userGesture) && type != 7 && type != 8
                && (transition & 0x01000000) == 0;
    }
}
