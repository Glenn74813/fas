package ph.gov.pcso.fas.shared.reference;

/** Reference-data checks for modules below organization in the dependency graph. Implemented by organization. */
public interface ReferenceData {

    boolean fundIsActive(String fundCode);
}
