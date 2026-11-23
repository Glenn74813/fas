package localportal;

import java.util.Map;

/**
 * The demo records of one part of the menu, loaded after the foundation so that each screen has about ten records to
 * show. Each area creates what it needs through the modules' services, as the real users would, including the second
 * person's approval where the flow asks for one.
 */
interface DemoArea {

    void load(DemoContext d);

    /** Table → the fewest rows the area guarantees, checked by {@code DemoDataIT}. */
    Map<String, Integer> expected();
}
