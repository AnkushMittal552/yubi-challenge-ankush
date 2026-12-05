package bondstream.marketdata;

/**
 * One market-data event.
 * CURVE: key = curve node label (e.g. "5Y"), value = new zero rate in percent.
 * QUOTE: key = bond id, bid/ask = clean prices per 100.
 *
 * @param seq       per-source sequence number (must strictly increase)
 * @param tsMillis  event time, epoch millis
 */
public record Tick(long seq, long tsMillis, String source, Type type, String key, double bid, double ask, double value) {
    public enum Type { CURVE, QUOTE }

    public static Tick curve(long seq, long ts, String source, String node, double zeroPct) {
        return new Tick(seq, ts, source, Type.CURVE, node, Double.NaN, Double.NaN, zeroPct);
    }

    public static Tick quote(long seq, long ts, String source, String bondId, double bid, double ask) {
        return new Tick(seq, ts, source, Type.QUOTE, bondId, bid, ask, Double.NaN);
    }

    public double mid() { return 0.5 * (bid + ask); }
}
