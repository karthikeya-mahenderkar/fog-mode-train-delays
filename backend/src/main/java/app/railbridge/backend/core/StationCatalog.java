package app.railbridge.backend.core;

import java.util.List;

/** The stations a passenger can pick from (for the form's search box). */
public interface StationCatalog {
    List<Station> stations();
}
