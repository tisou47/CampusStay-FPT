package vn.fpt.campusstay.service.setting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

/** The demo route of Admin › Demo data (db/demo/route.csv, spec "demo page redesign" §5.2). */
class DemoRouteTest {

    @Test
    void readsFourteenSteps() {
        List<DemoRoute.Row> rows = DemoRoute.read();
        assertThat(rows).hasSize(14);
        // The demo follows the timeline from stage A: no stage reloads the check-in week (user decision 03/12/2026).
        assertThat(rows).noneMatch(r -> "D".equals(r.stage()) || "B".equals(r.stage()));
        DemoRoute.Row m7 = rows.get(8);
        assertThat(m7.step()).isEqualTo(9);
        assertThat(m7.kind()).isEqualTo("milestone");
        assertThat(m7.term()).isEqualTo("N1");
        assertThat(m7.column()).isEqualTo("fees_due_at");
        assertThat(rows.getFirst().stage()).isEqualTo("0");
        assertThat(rows.getLast().stage()).isEqualTo("E");
    }

    @Test
    void refusesALineWithoutTwelveColumns() {
        assertThatThrownBy(() -> DemoRoute.parse("header\n1|stage|x\n")).hasMessageContaining("line 2");
    }
}
