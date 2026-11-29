package com.showseat.ratelimit;

import jakarta.servlet.http.HttpServletRequest;

public final class ClientIp {

    private ClientIp() {
    }

    /**
     * @param trustForwardedHeader only true when the app sits behind a proxy that overwrites
     *                             X-Forwarded-For (the bundled nginx does). Otherwise a client could
     *                             send a fake header and dodge its own IP-based limit.
     */
    public static String resolve(HttpServletRequest request, boolean trustForwardedHeader) {
        if (trustForwardedHeader) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
        }
        return request.getRemoteAddr();
    }
}
