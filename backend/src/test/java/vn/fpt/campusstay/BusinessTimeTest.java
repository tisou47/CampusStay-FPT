package vn.fpt.campusstay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Business time comes from the application's clock, never from the database (spec "demo clock" §5.2): on a demo
 * server the clock runs ahead of real time, and the database's {@code now()} does not; SQL uses {@code app_now()} or a
 * parameter from the {@code Clock}.
 */
class BusinessTimeTest {

    private static final Path SOURCES = Path.of("src/main/java/vn/fpt/campusstay");
    private static final Path DEMO_SCRIPTS = Path.of("src/main/resources/db/demo");
    private static final Pattern DB_TIME = Pattern.compile("(?i)\\bnow\\(\\)|current_date|current_timestamp|localtimestamp");

    @Test
    void noDatabaseTimeInBusinessSql() throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String layer : List.of("service", "repository", "common")) {
            try (Stream<Path> files = Files.walk(SOURCES.resolve(layer))) {
                for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    boolean inSql = false;
                    List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                    for (int i = 0; i < lines.size(); i++) {
                        String line = lines.get(i);
                        int quotes = count(line, "\"\"\"");
                        // Only the SQL part of a line: before a closing """, after an opening one.
                        String sql = quotes == 0 ? (inSql ? line : "")
                                : inSql ? line.substring(0, line.indexOf("\"\"\""))
                                : line.substring(line.lastIndexOf("\"\"\"") + 3);
                        if (offends(sql)) {
                            offenders.add(SOURCES.relativize(f) + ":" + (i + 1));
                        }
                        if (quotes % 2 == 1) {
                            inSql = !inSql;
                        }
                    }
                }
            }
        }
        try (Stream<Path> files = Files.walk(DEMO_SCRIPTS)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".sql")).toList()) {
                List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
                for (int i = 0; i < lines.size(); i++) {
                    if (!lines.get(i).strip().startsWith("--") && offends(lines.get(i))) {
                        offenders.add("db/demo/" + f.getFileName() + ":" + (i + 1));
                    }
                }
            }
        }
        assertThat(offenders).isEmpty();
    }

    /** Entities stamp {@code updatedAt} with the application's clock (they cannot inject it: {@code DemoClock.current()}). */
    @Test
    void entitiesUseTheApplicationClock() throws IOException {
        try (Stream<Path> files = Files.walk(SOURCES.resolve("entity"))) {
            List<String> offenders = files.filter(f -> f.toString().endsWith(".java")).filter(f -> {
                try {
                    return Files.readString(f, StandardCharsets.UTF_8).contains("Instant.now()");
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).map(f -> SOURCES.relativize(f).toString()).toList();
            assertThat(offenders).isEmpty();
        }
    }

    /** New columns take their time from app_now() (V153), never from now(), which ignores the demo clock. */
    @Test
    void newMigrationsDefaultToAppNow() throws IOException {
        Pattern version = Pattern.compile("V(\\d+)__.*\\.sql");
        try (Stream<Path> files = Files.list(Path.of("src/main/resources/db/migration"))) {
            List<String> offenders = files.filter(f -> {
                var m = version.matcher(f.getFileName().toString());
                return m.matches() && Integer.parseInt(m.group(1)) > 153;
            }).filter(f -> {
                try {
                    return Pattern.compile("(?i)DEFAULT\\s+now\\(\\)").matcher(Files.readString(f, StandardCharsets.UTF_8)).find();
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }).map(f -> f.getFileName().toString()).toList();
            assertThat(offenders).isEmpty();
        }
    }

    private static boolean offends(String line) {
        return DB_TIME.matcher(line).find();
    }

    private static int count(String line, String token) {
        int n = 0;
        for (int at = line.indexOf(token); at >= 0; at = line.indexOf(token, at + token.length())) {
            n++;
        }
        return n;
    }
}
