package app.railbridge.backend.core;

/**
 * "Who's travelling?" Each type suggests extra minutes on top of the base change time. Only a
 * suggestion: the passenger can set the change time (3–15 min) themselves. Assumptions, not measured.
 */
public enum TravellerType {
    LIGHT("Just me, light bag", 0),
    LUGGAGE("Heavy luggage", 2),
    SENIOR_OR_CHILD("With a senior or a child", 3),
    WHEELCHAIR("Wheelchair / step-free route", 6);

    private final String label;
    private final int extraMinutes;

    TravellerType(String label, int extraMinutes) {
        this.label = label;
        this.extraMinutes = extraMinutes;
    }

    public String label() { return label; }
    public int extraMinutes() { return extraMinutes; }

    /** null or blank → LIGHT. */
    public static TravellerType of(String s) {
        if (s == null || s.isBlank()) {
            return LIGHT;
        }
        try {
            return valueOf(s.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("travellerType must be one of LIGHT, LUGGAGE, SENIOR_OR_CHILD, WHEELCHAIR.");
        }
    }
}
