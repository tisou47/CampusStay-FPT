package vn.fpt.campusstay.service.setting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The demo route of Admin › Demo data (db/demo/route.csv, spec "demo page redesign" §5.2). */
class DemoRouteTest {

    @Test
    void readsSeventeenSteps() {
        List<DemoRoute.Row> rows = DemoRoute.read();
        assertThat(rows).hasSize(17);
        DemoRoute.Row m7 = rows.get(7);
        assertThat(m7.step()).isEqualTo(8);
        assertThat(m7.kind()).isEqualTo("milestone");
        assertThat(m7.term()).isEqualTo("N1");
        assertThat(m7.column()).isEqualTo("fees_due_at");
        // two rounds (spec 2026-12-04 §4): M7 <= Round 1 results < Round 2 registration closes < Round 2 results
        assertThat(rows.subList(8, 11)).extracting(DemoRoute.Row::column)
                .containsExactly("results_published_at", "round2_closes_at", "round2_results_by");
        assertThat(rows.getFirst().stage()).isEqualTo("0");
        assertThat(rows.getLast().stage()).isEqualTo("E");
    }

    @Test
    void refusesALineWithoutTwelveColumns() {
        assertThatThrownBy(() -> DemoRoute.parse("header\n1|stage|x\n")).hasMessageContaining("line 2");
    }
}
