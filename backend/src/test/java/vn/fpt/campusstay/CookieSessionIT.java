package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static vn.fpt.campusstay.TestAuth.MANAGER_A;
import static vn.fpt.campusstay.TestAuth.STAFF_A;

import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import vn.fpt.campusstay.security.SessionCookies;

/** The web's session cookie: out of the page's reach, one per sign-in, and useless without the header (ADR-32). */
@SpringBootTest(properties = "campusstay.cors.allowed-origins=https://web.test")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CookieSessionIT {

    @Autowired
    MockMvc mvc;

    private MvcResult signIn(String email, boolean remember, boolean cookie) throws Exception {
        var request = post("/auth/sign-in").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\",\"remember\":%s}".formatted(email, TestAuth.PASSWORD, remember));
        return mvc.perform(cookie ? request.header(SessionCookies.HEADER, "new") : request).andExpect(status().isOk())
                .andReturn();
    }

    private static String session(MvcResult r) throws Exception {
        return JsonPath.read(r.getResponse().getContentAsString(), "$.session");
    }

    private static Cookie cookie(MvcResult r) throws Exception {
        Cookie c = r.getResponse().getCookie(SessionCookies.PREFIX + session(r));
        assertThat(c).isNotNull();
        return c;
    }

    /** TC-AUT-240: the cookie is out of scripts' reach, and only asked-for; "Remember me" outlives the browser. */
    @Test
    void cookieAttributes() throws Exception {
        assertThat(signIn(STAFF_A, true, true).getResponse().getHeader(HttpHeaders.SET_COOKIE))
                .contains("HttpOnly", "Secure", "SameSite=None", "Partitioned", "Path=/", "Max-Age=");
        assertThat(signIn(STAFF_A, false, true).getResponse().getHeader(HttpHeaders.SET_COOKIE)).doesNotContain("Max-Age");
        MvcResult mobile = signIn(STAFF_A, true, false);
        assertThat(mobile.getResponse().getHeader(HttpHeaders.SET_COOKIE)).isNull();
        assertThat(mobile.getResponse().getContentAsString()).contains("\"token\"");
    }

    /** TC-AUT-241: two accounts in two tabs keep their own sessions; the header says which. */
    @Test
    void twoSessionsInOneBrowser() throws Exception {
        MvcResult staff = signIn(STAFF_A, false, true);
        MvcResult manager = signIn(MANAGER_A, false, true);
        mvc.perform(get("/auth/me").cookie(cookie(staff), cookie(manager)).header(SessionCookies.HEADER, session(staff)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(STAFF_A));
        mvc.perform(get("/auth/me").cookie(cookie(staff), cookie(manager)).header(SessionCookies.HEADER, session(manager)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(MANAGER_A));
    }

    /** TC-AUT-242: the cookie alone (a form on another site) is nobody; another site may not send the header. */
    @Test
    void cookieAloneIsNotEnough() throws Exception {
        MvcResult r = signIn(STAFF_A, false, true);
        mvc.perform(get("/auth/me").cookie(cookie(r))).andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").cookie(cookie(r)).header(SessionCookies.HEADER, "00000000")).andExpect(status().isUnauthorized());
        mvc.perform(options("/auth/me").header("Origin", "https://evil.test").header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", SessionCookies.HEADER)).andExpect(status().isForbidden());
        mvc.perform(options("/auth/me").header("Origin", "https://web.test").header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", SessionCookies.HEADER)).andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    /** TC-AUT-244: a browser keeps ten sign-ins; the next one removes the oldest. */
    @Test
    void keepsTenSignIns() throws Exception {
        Cookie[] ten = java.util.stream.IntStream.range(0, 10)
                .mapToObj(i -> new Cookie(SessionCookies.PREFIX + "00000000000" + i, "x")).toArray(Cookie[]::new);
        var headers = mvc.perform(post("/auth/sign-in").cookie(ten).header(SessionCookies.HEADER, "new")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(STAFF_A, TestAuth.PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeaders(HttpHeaders.SET_COOKIE);
        assertThat(headers).hasSize(2);
        assertThat(headers.getFirst()).contains(SessionCookies.PREFIX + "000000000000=;", "Max-Age=0");
    }

    /** TC-AUT-243: signing out ends the session and removes its cookie. */
    @Test
    void signOutRemovesTheCookie() throws Exception {
        MvcResult r = signIn(STAFF_A, true, true);
        String cleared = mvc.perform(post("/auth/sign-out").cookie(cookie(r)).header(SessionCookies.HEADER, session(r)))
                .andExpect(status().isNoContent()).andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(cleared).contains(SessionCookies.PREFIX + session(r) + "=;", "Max-Age=0");
        mvc.perform(get("/auth/me").cookie(cookie(r)).header(SessionCookies.HEADER, session(r)))
                .andExpect(status().isUnauthorized());
    }
}
