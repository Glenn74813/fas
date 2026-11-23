package ph.gov.pcso.fas.notifications;

import java.time.LocalDate;
import java.util.List;

/**
 * A condition a module watches for scheduled alerts (TOR 22.2.4), e.g. warranties ending within a number of days. Users
 * who hold {@link #permission()} may subscribe and choose how often to be told; a run lists the matching items in one
 * notice. Items say what needs attention without sensitive data; the link opens the FAS page where permissions apply.
 */
public interface AlertSource {

    record Item(String text, String link) {
    }

    /** A stable code, e.g. {@code FA_WARRANTY}. */
    String code();

    /** The name shown to users, e.g. "Property warranties ending". */
    String name();

    /** What is listed, e.g. "property whose warranty ends within the chosen number of days". */
    String description();

    /** The permission a subscriber needs; checked again at every run. */
    String permission();

    /** The default "within N days" window; null when the condition has no window (e.g. stock at its reorder point). */
    Integer defaultDays();

    /** The items that match on {@code today}; {@code withinDays} is null when the source has no window. */
    List<Item> items(LocalDate today, Integer withinDays);

    /** An alert source from its parts, for modules that declare several. */
    static AlertSource of(String code, String name, String description, String permission, Integer defaultDays,
            java.util.function.BiFunction<LocalDate, Integer, List<Item>> items) {
        return new AlertSource() {
            @Override
            public String code() {
                return code;
            }

            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return description;
            }

            @Override
            public String permission() {
                return permission;
            }

            @Override
            public Integer defaultDays() {
                return defaultDays;
            }

            @Override
            public List<Item> items(LocalDate today, Integer withinDays) {
                return items.apply(today, withinDays);
            }
        };
    }
}
