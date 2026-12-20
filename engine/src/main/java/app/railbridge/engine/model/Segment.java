package app.railbridge.engine.model;

/** The part of a train's run between boarding ({@code departure}) and alighting ({@code arrival}). */
public record Segment(TrainStatus train, StopTime departure, StopTime arrival) {
}
