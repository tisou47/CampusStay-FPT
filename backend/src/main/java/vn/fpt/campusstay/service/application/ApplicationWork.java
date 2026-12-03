package vn.fpt.campusstay.service.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import vn.fpt.campusstay.common.work.WorkSource;
import vn.fpt.campusstay.config.TimeConfig;
import vn.fpt.campusstay.service.setting.TermCatalog;

/** Applications waiting for a Manager's review. */
@Component
class ApplicationWork implements WorkSource {

    /** Days before the check-in start, when Applications without a Bed are cancelled (R5). */
    private static final int CLOSING_DAYS = 3;

    private final JdbcClient jdbc;
    private final TermCatalog terms;

    ApplicationWork(JdbcClient jdbc, TermCatalog terms) {
        this.jdbc = jdbc;
        this.terms = terms;
    }

    /** Terms whose check-in starts within {@link #CLOSING_DAYS}: what is undecided there is overdue. */
    private List<Long> closing(Instant now) {
        LocalDate from = LocalDate.ofInstant(now, TimeConfig.CAMPUS_ZONE).plusDays(CLOSING_DAYS);
        List<Long> ids = new ArrayList<>(List.of(-1L));
        terms.publishedTerms().stream().filter(t -> t.checkInStart() != null && !t.checkInStart().isAfter(from))
                .forEach(t -> ids.add(t.id()));
        return ids;
    }

    @Override
    public List<WorkItem> work(Asker asker, Instant now) {
        List<WorkItem> out = new ArrayList<>();
        if (asker.manager()) {
            WorkSource.tally(jdbc, "application", "/manager/applications", """
                    SELECT CASE WHEN term_id IN (:closing) THEN CAST(:now_ AS timestamptz) - interval '1 second' END AS due, submitted_at AS since
                    FROM app_application WHERE status IN ('SUBMITTED', 'UNDER_REVIEW')""",
                    Map.of("closing", closing(now)), now).ifPresent(out::add);
        }
        return out;
    }
}
