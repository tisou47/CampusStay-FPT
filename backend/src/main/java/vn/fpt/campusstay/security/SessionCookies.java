package vn.fpt.campusstay.security;

import java.time.Duration;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.http.ResponseCookie;

/**
 * The web's session cookie (ADR-32): scripts cannot read it. Each sign-in has its own cookie, so two tabs keep two
 * accounts; the request names its session in {@value #HEADER}. A cookie without that header is nobody: only origins
 * CORS admits can send it, which is the protection against forged requests.
 */
public final class SessionCookies {

    /** At sign-in {@code new} asks for a cookie; afterwards the session's id. */
    public static final String HEADER = "X-Session-Cookie";
    public static final String PREFIX = "cs_session_";

    private SessionCookies() {
    }

    /** Names the session without giving it away: the start of the token's hash. */
    public static String id(String token) {
        return Tokens.sha256Hex(token).substring(0, 12);
    }

    /** @param remember how long it outlives the browser; null: not at all */
    public static ResponseCookie of(String token, Duration remember) {
        return base(id(token), token).maxAge(remember == null ? Duration.ofSeconds(-1) : remember).build();
    }

    /** Removes the cookie of this request's session, or null when it came without one. */
    public static ResponseCookie cleared(HttpServletRequest request) {
        String token = token(request);
        return token == null ? null : base(id(token), "").maxAge(0).build();
    }

    /** The session token of this request's cookie, or null. */
    static String token(HttpServletRequest request) {
        String id = request.getHeader(HEADER);
        if (id == null || request.getCookies() == null) {
            return null;
        }
        for (Cookie cookie : request.getCookies()) {
            if (cookie.getName().equals(PREFIX + id)) {
                return cookie.getValue();
            }
        }
        return null;
    }

    // The web and the API are different sites: SameSite=None, kept per top-level site (Partitioned).
    private static ResponseCookie.ResponseCookieBuilder base(String id, String value) {
        return ResponseCookie.from(PREFIX + id, value).httpOnly(true).secure(true).sameSite("None").partitioned(true)
                .path("/");
    }
}
