package vn.fpt.campusstay.service.setting;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.springframework.core.io.ClassPathResource;

/**
 * The demo route of Admin › Demo data ({@code db/demo/route.csv}, spec "demo page redesign" §5.2): the steps of a demo
 * through one Term, each a stage to load or a milestone of Term N or N+1 to jump to.
 */
final class DemoRoute {

    /**
     * @param kind   {@code stage} (load {@code stage}) or {@code milestone} (jump to {@code column} of {@code term})
     * @param term   {@code N} (the Term in stay) or {@code N1} (the next Term); empty for a stage
     * @param column a date column of {@code cfg_term}; empty for a stage
     */
    record Row(int step, String kind, String term, String column, String stage, String title, String titleVi,
            String happens, String happensVi, String see, String seeVi, String scenarios) {
    }

    private DemoRoute() {
    }

    static List<Row> read() {
        try (InputStream in = new ClassPathResource("db/demo/route.csv").getInputStream()) {
            return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A header line, then one step per line, twelve columns split on "|" (the texts use ";" and ","). */
    static List<Row> parse(String csv) {
        String[] lines = csv.split("\\R");
        List<Row> rows = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            if (lines[i].isBlank()) {
                continue;
            }
            String[] f = lines[i].split("\\|", -1);
            if (f.length != 12) {
                throw new IllegalStateException("db/demo/route.csv line " + (i + 1) + " has " + f.length
                        + " columns instead of 12.");
            }
            rows.add(new Row(Integer.parseInt(f[0].trim()), f[1], f[2], f[3], f[4], f[5], f[6], f[7], f[8], f[9],
                    f[10], f[11]));
        }
        return rows;
    }
}
