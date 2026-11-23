package ph.gov.pcso.fas.shared.integrity;

import java.util.List;
import java.util.function.Supplier;

/** Builds a {@link RetainedRecords} from a module's fixed query. */
public final class Retained {

    private Retained() {
    }

    public static RetainedRecords of(String family, String name, Supplier<List<RetainedRecords.YearCount>> byYear) {
        return new RetainedRecords() {
            public String family() {
                return family;
            }

            public String name() {
                return name;
            }

            public List<YearCount> byYear() {
                return byYear.get();
            }
        };
    }
}
