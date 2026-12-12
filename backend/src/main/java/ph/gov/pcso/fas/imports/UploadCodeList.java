package ph.gov.pcso.fas.imports;

import java.util.List;
import java.util.Set;

/**
 * The codes a template column accepts (TOR 9.3: the required format names the allowed values), e.g. the funds or the
 * offices. Implemented by the module that owns the codes; the pipeline lists them in the template's Code lists sheet,
 * in the published format of every type with such a column, and checks the fund and office stated with an upload.
 */
public interface UploadCodeList {

    record Code(String code, String name) {
    }

    /** Template column names whose values come from this list, e.g. {@code fund_code}. */
    Set<String> columns();

    /** What the list is, e.g. "Funds". */
    String name();

    /** The codes in use today. */
    List<Code> codes();
}
