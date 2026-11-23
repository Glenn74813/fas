package ph.gov.pcso.fas.shared.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ph.gov.pcso.fas.shared.error.Errors;

class PageViewTest {

    static final Map<String, String> SORTABLE = Map.of("date", "x.date", "amount", "x.amount");

    @Test
    void defaultsToTheFirstPageOfFiftyNewestFirst() {
        var r = PageView.request(null, null, null, null, SORTABLE, "date");
        assertThat(r.page()).isZero();
        assertThat(r.size()).isEqualTo(50);
        assertThat(r.column()).isEqualTo("x.date");
        assertThat(r.descending()).isTrue();
        assertThat(PageView.request(2, 20, "amount", null, SORTABLE, "date")).satisfies(x -> {
            assertThat(x.offset()).isEqualTo(40);
            assertThat(x.descending()).isFalse(); // a chosen column sorts up unless told otherwise
        });
        var page = PageView.request(0, 2, "amount", "desc", SORTABLE, "date").of(List.of("a", "b"), 5);
        assertThat(page.total()).isEqualTo(5);
        assertThat(page.direction()).isEqualTo("desc");
    }

    @Test
    void refusesWhatTheListDoesNotAllow() {
        assertThatThrownBy(() -> PageView.request(0, 0, null, null, SORTABLE, "date")).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> PageView.request(0, 201, null, null, SORTABLE, "date")).isInstanceOf(Errors.RuleViolation.class);
        assertThatThrownBy(() -> PageView.request(-1, 10, null, null, SORTABLE, "date")).isInstanceOf(Errors.RuleViolation.class);
        // the column comes only from the list's own keys, never from the request (no SQL from the client)
        assertThatThrownBy(() -> PageView.request(0, 10, "x.date; DROP TABLE y", null, SORTABLE, "date")).isInstanceOf(Errors.RuleViolation.class)
                .hasMessageContaining("amount, date");
        assertThatThrownBy(() -> PageView.request(0, 10, "date", "sideways", SORTABLE, "date")).isInstanceOf(Errors.RuleViolation.class);
    }
}
