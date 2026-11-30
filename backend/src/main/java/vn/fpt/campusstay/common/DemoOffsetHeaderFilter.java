package vn.fpt.campusstay.common;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import vn.fpt.campusstay.config.DemoClock;

/**
 * Tells the web and mobile apps how far the demo clock runs ahead ({@code X-Demo-Offset}, seconds), so their
 * countdowns match the server (spec "demo clock" §5.4). Sent only while the offset is not zero.
 */
// Before Spring Security, so a refused request (401, 403) carries the offset too.
@org.springframework.core.annotation.Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE)
@Component
class DemoOffsetHeaderFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Demo-Offset";

    private final DemoClock clock;

    DemoOffsetHeaderFilter(DemoClock clock) {
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long seconds = clock.offset().toSeconds();
        if (seconds != 0) {
            response.setHeader(HEADER, Long.toString(seconds));
        }
        chain.doFilter(request, response);
    }
}
