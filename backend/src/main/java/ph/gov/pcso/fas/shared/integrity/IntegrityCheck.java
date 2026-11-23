package ph.gov.pcso.fas.shared.integrity;

import java.util.List;

/**
 * A consistency check a module runs on its own records (MP 19-04): after a crash, a failed node or a restore, the
 * operations team runs every check to find work that was left half done (a stuck message, a balance out of step with
 * its entries) before users carry on. A check reads only; repairs are made through the normal, audited functions.
 */
public interface IntegrityCheck {

    /** What a check found; {@code examples} names up to a few of the records involved. */
    record Finding(int problems, List<String> examples) {
        public static Finding ok() {
            return new Finding(0, List.of());
        }
    }

    String code();

    /** The module, e.g. "Accounting". */
    String area();

    /** What is checked, in words, e.g. "Every posted journal balances". */
    String description();

    /** What to do when the check finds something. */
    String remedy();

    Finding run();

    /** A check that lists the records it finds wrong; the module writes the fixed query in {@code found}. */
    static IntegrityCheck of(String code, String area, String description, String remedy, java.util.function.Supplier<List<String>> found) {
        return new IntegrityCheck() {
            public String code() {
                return code;
            }

            public String area() {
                return area;
            }

            public String description() {
                return description;
            }

            public String remedy() {
                return remedy;
            }

            public Finding run() {
                var f = found.get();
                return new Finding(f.size(), f.stream().limit(5).toList());
            }
        };
    }
}
