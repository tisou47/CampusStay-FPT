package vn.fpt.campusstay;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

/** Jumps of the demo clock in tests: they run in the background, so a test starts one and waits for it to end. */
final class DemoJumps {

    private DemoJumps() {
    }

    /** POST /admin/demo/clock (expects 202) and waits for the jump to end; returns the jump of the log. */
    static Map<String, Object> run(MockMvc mvc, String auth, String body) throws Exception {
        String started = mvc.perform(post("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, auth)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return await(mvc, auth, JsonPath.read(started, "$.jumpId"));
    }

    /** Waits (60 s at most) until the jump {@code id} no longer runs; returns it from the jump log. */
    static Map<String, Object> await(MockMvc mvc, String auth, String id) throws Exception {
        long deadline = System.currentTimeMillis() + 60_000;
        while (true) {
            String json = clockStatus(mvc, auth);
            List<Map<String, Object>> found = JsonPath.read(json, "$.jumps[?(@.id == '" + id + "')]");
            Map<String, Object> now = JsonPath.read(json, "$.running");
            String running = now == null ? null : (String) now.get("id");
            if (!id.equals(running) && !found.isEmpty()) {
                return found.getFirst();
            }
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("The demo jump " + id + " did not end within 60 s: " + json);
            }
            Thread.sleep(200);
        }
    }

    /** Waits (60 s at most) until no jump runs. */
    static void awaitIdle(MockMvc mvc, String auth) throws Exception {
        long deadline = System.currentTimeMillis() + 60_000;
        while (JsonPath.read(clockStatus(mvc, auth), "$.running") != null) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("A demo jump still runs after 60 s");
            }
            Thread.sleep(200);
        }
    }

    /** Waits (60 s at most) until the stage load of the clock's status ends; returns it. */
    static Map<String, Object> awaitLoad(MockMvc mvc, String auth) throws Exception {
        long deadline = System.currentTimeMillis() + 60_000;
        while (true) {
            Map<String, Object> load = JsonPath.read(clockStatus(mvc, auth), "$.load");
            if (load != null && load.get("finishedAt") != null) {
                return load;
            }
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("The stage load did not end within 60 s: " + load);
            }
            Thread.sleep(200);
        }
    }

    /** The result of {@code job} in a jump of the log. */
    static Map<String, Object> result(Map<String, Object> jump, String job) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> results = (List<Map<String, Object>>) jump.get("results");
        return results.stream().filter(r -> job.equals(r.get("job"))).findFirst()
                .orElseThrow(() -> new AssertionError("No result for " + job + " in " + jump));
    }

    static String clockStatus(MockMvc mvc, String auth) throws Exception {
        return mvc.perform(get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION, auth)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
