package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import com.jayway.jsonpath.JsonPath;

import tools.jackson.databind.json.JsonMapper;

/**
 * Every endpoint of the running application on a demo stage, with the values its own screens show (ids, codes,
 * statuses), missing values and nonsense: whatever is sent, the answer is never a server error, and a refusal always
 * carries a message. Each call runs in a transaction that is rolled back, so the calls do not depend on each other.
 */
@SpringBootTest(properties = { "spring.flyway.locations=classpath:db/migration,classpath:db/seed",
        "spring.datasource.hikari.connection-init-sql=SET lock_timeout = '2s'" })
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PostgresTestcontainer.class)
@TestPropertySource(properties = "campusstay.demo.tools=true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EndpointFuzzIT {

    private static final int BODIES = 14;
    private static final Set<String> SKIP = Set.of("/auth/sign-in", "/auth/sign-out", "/auth/google", "/error");
    /** Each item of these is decided in its own transaction, so one refusal does not undo the others. */
    private static final Set<String> DECIDES_EACH_ALONE = Set.of("/next-term-requests/decision");
    private static final byte[] PNG = { (byte) 0x89, 'P', 'N', 'G', 0x0d, 0x0a, 0x1a, 0x0a, 0, 0, 0, 13, 'I', 'H', 'D', 'R' };

    @Autowired
    MockMvc mvc;

    @Autowired
    PlatformTransactionManager txManager;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Autowired
    JsonMapper json;

    private record Endpoint(String method, String pattern, HandlerMethod handler) {
    }

    private final Random random = new Random(20261204);
    /** Values seen in answers, by field name; ids also by the list's path ("/invoices#id"). */
    private final Map<String, Set<Object>> seen = new HashMap<>();
    private final Map<String, String> tokens = new LinkedHashMap<>();
    private final Map<String, String> problems = new TreeMap<>();
    private final Set<String> answered = new TreeSet<>();

    /** TC-API-001: no endpoint answers 5xx, and every refusal has a message, on the stages of the demo timeline. */
    @ParameterizedTest
    @ValueSource(strings = { "A", "C", "D" })
    void neverAServerError(String stage) throws Exception {
        seen.clear();
        tokens.clear();
        load(stage);
        for (String account : List.of("admin01", "manager01", "staffa01", "staffb01", "se210001", "se210002", "se210004", "se210006",
                "se210007", "se220001", "se220006")) {
            try {
                tokens.put(account, TestAuth.bearer(mvc, account + "@fpt.edu.vn", "123"));
            } catch (AssertionError | com.jayway.jsonpath.PathNotFoundException e) {
                // this stage has no such account
            }
        }
        List<Endpoint> all = new ArrayList<>();
        mapping.getHandlerMethods().forEach((info, handler) -> {
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                for (RequestMethod m : info.getMethodsCondition().getMethods()) {
                    if (!SKIP.contains(pattern) && !pattern.startsWith("/admin/demo") && !pattern.contains("api-docs")
                            && !pattern.contains("swagger")) {
                        all.add(new Endpoint(m.name(), pattern, handler));
                    }
                }
            }
        });
        all.sort(java.util.Comparator.comparing((Endpoint e) -> e.pattern()).thenComparing(Endpoint::method));
        List<Endpoint> gets = all.stream().filter(e -> e.method().equals("GET")).toList();
        for (int round = 0; round < 3; round++) {
            for (Endpoint e : gets) {
                for (String account : tokens.keySet()) {
                    call(e, account, round);
                }
            }
        }
        for (Endpoint e : all) {
            if (!e.method().equals("GET")) {
                for (String account : tokens.keySet()) {
                    for (int i = 0; i < BODIES; i++) {
                        if (call(e, account, i) == 403 && i > 0) {
                            break; // not this role's
                        }
                    }
                }
            }
        }
        System.out.println("FUZZ " + stage + " endpoints " + all.size() + " answered 2xx " + answered.size());
        problems.forEach((k, v) -> System.out.println("FUZZ PROBLEM " + stage + " " + k + " -> " + v));
        assertThat(problems).isEmpty();
        assertThat(answered.size()).as("endpoints that did their work at least once").isGreaterThan(180);
    }

    private void load(String stage) throws Exception {
        String admin = TestAuth.bearer(mvc, "admin01@fpt.edu.vn", "123");
        mvc.perform(MockMvcRequestBuilders.post("/admin/demo/reset").header(HttpHeaders.AUTHORIZATION, admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"stage\":\"" + stage + "\",\"confirm\":\"RESET\"}"));
        long until = System.currentTimeMillis() + 240_000;
        Object ok = null;
        while (ok == null && System.currentTimeMillis() < until) {
            Thread.sleep(500);
            try {
                String clock = mvc.perform(MockMvcRequestBuilders.get("/admin/demo/clock").header(HttpHeaders.AUTHORIZATION,
                        TestAuth.bearer(mvc, "admin01@fpt.edu.vn", "123"))).andReturn().getResponse().getContentAsString();
                ok = JsonPath.read(clock, "$.load.finishedAt") == null ? null : JsonPath.read(clock, "$.load.ok");
            } catch (AssertionError | com.jayway.jsonpath.PathNotFoundException | IllegalArgumentException e) {
                // the reset signs everyone out while it runs
            }
        }
        assertThat(ok).as("demo stage " + stage).isEqualTo(true);
    }

    private int call(Endpoint e, String account, int variant) throws Exception {
        String url = path(e, variant);
        if (url == null) {
            return 0;
        }
        TransactionTemplate tx = new TransactionTemplate(txManager);
        MvcResult[] out = new MvcResult[1];
        boolean[] broken = new boolean[1];
        String[] sent = { "" };
        tx.executeWithoutResult(status -> {
            status.setRollbackOnly();
            try {
                out[0] = mvc.perform(request(e, url, variant, sent).header(HttpHeaders.AUTHORIZATION, tokens.get(account)))
                        .andReturn();
                broken[0] = ((DefaultTransactionStatus) status).isGlobalRollbackOnly();
            } catch (Exception ex) {
                problems.putIfAbsent(e.method() + " " + e.pattern(), account + " " + url + " " + sent[0] + " " + ex);
            }
        });
        if (out[0] == null) {
            return 0;
        }
        int code = out[0].getResponse().getStatus();
        String body = out[0].getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        if (code >= 500 && code != 503 && !(out[0].getResolvedException() instanceof PessimisticLockingFailureException)) {
            problems.putIfAbsent(e.method() + " " + e.pattern(),
                    account + " " + url + " " + sent[0] + " " + code + " " + out[0].getResolvedException());
        } else if (body.contains("\"DATA_CONFLICT\"")) { // the database refused what no check had refused first
            problems.putIfAbsent(e.method() + " " + e.pattern(),
                    account + " " + url + " " + sent[0] + " " + code + " " + out[0].getResolvedException());
        } else if (code >= 400 && code != 404 && !body.contains("\"message\"")) {
            problems.putIfAbsent(e.method() + " " + e.pattern(), account + " " + url + " " + code + " without a message: " + body);
        } else if (code < 300 && broken[0] && !DECIDES_EACH_ALONE.contains(e.pattern())) { // a refusal caught inside its transaction
            problems.putIfAbsent(e.method() + " " + e.pattern(), account + " " + url + " " + sent[0] + " " + code
                    + " but its transaction cannot commit");
        } else if (code < 300) {
            answered.add(e.method() + " " + e.pattern());
            if (body.startsWith("{") || body.startsWith("[")) {
                Object doc = JsonPath.parse(body).json();
                harvest(doc, null);
                if (e.method().equals("GET")) {
                    ids(doc, e.pattern());
                }
            }
        }
        return code;
    }

    // ---------------------------------------------------------------- requests

    private String path(Endpoint e, int variant) {
        String url = e.pattern();
        while (url.contains("{")) {
            int from = url.indexOf('{');
            String name = url.substring(from + 1, url.indexOf('}'));
            String list = e.pattern().substring(0, Math.max(1, e.pattern().indexOf('{') - 1));
            Set<Object> values = seen.containsKey(list + "#id") && e.pattern().indexOf('{') == from ? seen.get(list + "#id")
                    : seen.getOrDefault(name, seen.getOrDefault("id", Set.of()));
            Object value = variant == 1 ? "999999999" : variant == 2 ? "x-1" : pick(values);
            if (value == null) {
                value = "1";
            }
            url = url.substring(0, from) + String.valueOf(value).replaceAll("[^A-Za-z0-9._-]", "") + url.substring(url.indexOf('}') + 1);
        }
        return url.contains("//") ? null : url;
    }

    private AbstractMockHttpServletRequestBuilder<?> request(Endpoint e, String url, int variant, String[] sent) {
        HttpMethod method = HttpMethod.valueOf(e.method());
        Map<String, String> params = new LinkedHashMap<>();
        List<MockMultipartFile> files = new ArrayList<>();
        Object body = null;
        var names = new DefaultParameterNameDiscoverer().getParameterNames(e.handler().getMethod());
        for (MethodParameter p : e.handler().getMethodParameters()) {
            String name = names[p.getParameterIndex()];
            Type type = p.getGenericParameterType();
            if (p.hasParameterAnnotation(PathVariable.class)) {
                continue;
            }
            RequestPart part = p.getParameterAnnotation(RequestPart.class);
            if (part != null) {
                if (variant != 0) {
                    files.add(file(part.name().isEmpty() ? part.value().isEmpty() ? name : part.value() : part.name()));
                }
            } else if (p.hasParameterAnnotation(RequestBody.class)) {
                body = variant == 0 ? Map.of() : value(name, type, 0);
            } else if (p.hasParameterAnnotation(RequestParam.class)) {
                if (p.getParameterType().getName().contains("MultipartFile")) {
                    files.add(file(name));
                } else if (variant != 0 || p.getParameterAnnotation(RequestParam.class).required()) {
                    Object v = value(name, type, 0);
                    if (v != null && (variant != 1 || random.nextBoolean())) {
                        params.put(name, v instanceof List<?> l ? l.stream().map(String::valueOf).reduce((a, b) -> a + "," + b)
                                .orElse("") : String.valueOf(v));
                    }
                }
            } else if (p.getParameterType().isRecord()) { // page queries bound from parameters
                for (RecordComponent c : p.getParameterType().getRecordComponents()) {
                    Object v = variant == 0 ? null : value(c.getName(), c.getGenericType(), 0);
                    if (v != null) {
                        params.put(c.getName(), String.valueOf(v));
                    }
                }
            }
        }
        if (e.method().equals("GET") && variant > 0) {
            params.put("page", String.valueOf(1 + random.nextInt(2)));
            params.put("pageSize", "20");
        }
        AbstractMockHttpServletRequestBuilder<?> r;
        if (!files.isEmpty()) {
            var multipart = MockMvcRequestBuilders.multipart(method, url);
            files.forEach(multipart::file);
            r = multipart;
        } else {
            r = MockMvcRequestBuilders.request(method, url);
            if (!e.method().equals("GET")) {
                sent[0] = json.writeValueAsString(body == null ? Map.of() : body);
                r.contentType(MediaType.APPLICATION_JSON).content(sent[0]);
            }
        }
        params.forEach(r::param);
        sent[0] += params;
        return r;
    }

    private MockMultipartFile file(String part) {
        return switch (random.nextInt(4)) {
            case 0 -> new MockMultipartFile(part, "photo.png", "image/png", PNG);
            case 1 -> new MockMultipartFile(part, "list.csv", "text/csv",
                    ("room,electricity,water,student code,full name,reason\n" + pick(seen.getOrDefault("room", Set.of())) + ",99990,9999,"
                            + pick(seen.getOrDefault("studentCode", Set.of())) + ",Name,Withdrawn\n").getBytes());
            case 2 -> new MockMultipartFile(part, "broken.xlsx", "application/octet-stream", new byte[] { 'P', 'K', 3, 4, 1 });
            default -> new MockMultipartFile(part, "empty.csv", "text/csv", new byte[0]);
        };
    }

    private Object value(String name, Type type, int depth) {
        if (random.nextInt(12) == 0) {
            return null;
        }
        Set<Object> known = seen.getOrDefault(name, Set.of());
        if (type instanceof ParameterizedType pt) {
            List<Object> list = new ArrayList<>();
            if (Map.class.isAssignableFrom((Class<?>) pt.getRawType())) {
                return Map.of();
            }
            String one = name.endsWith("ies") ? name.substring(0, name.length() - 3) + "y" : name.endsWith("s") ? name.substring(0, name.length() - 1) : name;
            for (int i = random.nextInt(4); i > 0 && depth < 4; i--) {
                list.add(value(name.endsWith("Ids") || name.equals("ids") ? List.of(one, "id", "itemId").get(random.nextInt(3)) : one,
                        pt.getActualTypeArguments()[0], depth + 1));
            }
            return list;
        }
        Class<?> c = (Class<?>) type;
        if (c.isRecord()) {
            Map<String, Object> object = new LinkedHashMap<>();
            for (RecordComponent rc : c.getRecordComponents()) {
                object.put(rc.getName(), depth > 4 ? null : value(rc.getName(), rc.getGenericType(), depth + 1));
            }
            return object;
        }
        if (c.isEnum()) {
            return pick(List.of(c.getEnumConstants())).toString();
        }
        if (c == Boolean.class || c == boolean.class) {
            return random.nextBoolean();
        }
        if (c == Instant.class) {
            return Instant.now().plus(random.nextInt(-40, 60), ChronoUnit.DAYS).truncatedTo(ChronoUnit.MINUTES).toString();
        }
        if (c == LocalDate.class) {
            return LocalDate.now().plusDays(random.nextInt(-40, 60)).toString();
        }
        if (c == LocalDateTime.class) {
            return LocalDateTime.now().plusDays(random.nextInt(-40, 60)).truncatedTo(ChronoUnit.MINUTES).toString();
        }
        if (c == LocalTime.class) {
            return LocalTime.of(random.nextInt(24), 0).toString();
        }
        if (c == String.class) {
            int r = random.nextInt(10);
            if (!known.isEmpty() && r < 7) {
                Object k = pick(known);
                return k instanceof String || k instanceof Number ? String.valueOf(k) : "A reason that is long enough";
            }
            return r == 7 ? "x".repeat(700) : r == 8 ? "Không có 'gì' %_\\" : name.toLowerCase().endsWith("id") ? String.valueOf(pick(seen.getOrDefault("id", Set.of())))
                    : name.toLowerCase().contains("at") || name.toLowerCase().contains("date") ? LocalDate.now().plusDays(random.nextInt(-5, 30)).toString()
                    : "A reason that is long enough";
        }
        if (Number.class.isAssignableFrom(c) || c.isPrimitive()) {
            Object k = pick(known);
            int r = random.nextInt(10);
            if (k != null && r < 6) {
                try {
                    BigDecimal n = new BigDecimal(String.valueOf(k)).add(BigDecimal.valueOf(r < 3 ? 0 : 1 + random.nextInt(50)));
                    return c == BigDecimal.class || c == Double.class || c == double.class ? n : n.longValue();
                } catch (NumberFormatException e) {
                    // not a number in the answers
                }
            }
            return r == 6 ? -1 : r == 7 ? 0 : r == 8 ? 2_000_000_000 : 1 + random.nextInt(30);
        }
        return null;
    }

    private Object pick(java.util.Collection<?> values) {
        if (values.isEmpty()) {
            return null;
        }
        int i = random.nextInt(values.size());
        for (Object v : values) {
            if (i-- == 0) {
                return v;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- values seen

    private void harvest(Object node, String name) {
        if (node instanceof Map<?, ?> map) {
            map.forEach((k, v) -> harvest(v, String.valueOf(k)));
        } else if (node instanceof List<?> list) {
            String one = name == null ? null : name.endsWith("s") ? name.substring(0, name.length() - 1) : name;
            list.stream().limit(40).forEach(v -> harvest(v, v instanceof Map ? null : one));
        } else if (name != null && node != null) {
            add(name, node);
        }
    }

    /** The ids of a list's items, under its path: what "/{id}" of that path takes. */
    private void ids(Object doc, String pattern) {
        List<?> lists = doc instanceof Map<?, ?> m ? List.copyOf(m.values().stream().filter(v -> v instanceof List).toList())
                : List.of(doc);
        for (Object l : lists) {
            if (l instanceof List<?> items) {
                for (Object i : items) {
                    if (i instanceof Map<?, ?> m) {
                        Object id = m.get("id") != null ? m.get("id") : m.get("allocationId") != null ? m.get("allocationId") : m.get("code");
                        if (id != null) {
                            add(pattern + "#id", id);
                        }
                    }
                }
            }
        }
    }

    private void add(String key, Object value) {
        Set<Object> set = seen.computeIfAbsent(key, k -> new LinkedHashSet<>());
        if (set.size() < 40) {
            set.add(value);
        }
    }
}
