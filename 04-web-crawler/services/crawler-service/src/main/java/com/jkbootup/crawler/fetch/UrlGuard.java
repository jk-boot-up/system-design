package com.jkbootup.crawler.fetch;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;

/**
 * Server-side request forgery guard. A crawler fetches whatever URLs strangers hand it, so it must never reach the machine's own
 * services, the private network or a cloud metadata endpoint (169.254.169.254). Every resolved address of the host is checked;
 * the check is repeated for every redirect hop. Residual risk (DNS rebinding between this check and the connection) is closed in
 * production by a network policy denying egress to private ranges (see design/adr/0005).
 */
public final class UrlGuard {
    private final boolean allowPrivate;

    public UrlGuard(boolean allowPrivate) {
        this.allowPrivate = allowPrivate;
    }

    public boolean isAllowed(String url) {
        if (allowPrivate) return true;
        try {
            for (InetAddress a : InetAddress.getAllByName(URI.create(url).getHost())) {
                if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress() || a.isSiteLocalAddress() || a.isMulticastAddress() || isUniqueLocalV6(a)) return false;
            }
            return true;
        } catch (UnknownHostException | RuntimeException e) {
            return false;
        }
    }

    private static boolean isUniqueLocalV6(InetAddress a) {
        byte[] b = a.getAddress();
        return b.length == 16 && (b[0] & 0xfe) == 0xfc;           // fc00::/7
    }
}
