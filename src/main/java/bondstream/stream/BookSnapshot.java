package bondstream.stream;

import bondstream.curve.ZeroCurve;

/**
 * An immutable, internally consistent view of the whole book: every price in it is exactly
 * the price of that bond under {@link #curve()} and its Z-spread. Readers take the current
 * snapshot with one volatile read and can never observe a half-applied tick.
 *
 * Arrays are never mutated after publication (copy-on-write in the engine; per-bond segment
 * arrays are replaced, not written, for the bonds a tick touches).
 */
public final class BookSnapshot {
    private final long version;
    private final ZeroCurve curve;
    private final double[] logDf;
    private final String[] ids;
    private final double[] dirty;
    private final double[] accrued;
    private final double[] zSpread;
    private final long[] computedAt;
    private final double[][] segSums;

    BookSnapshot(long version, ZeroCurve curve, double[] logDf, String[] ids, double[] dirty, double[] accrued, double[] zSpread,
                 long[] computedAt, double[][] segSums) {
        this.version = version;
        this.curve = curve;
        this.logDf = logDf;
        this.ids = ids;
        this.dirty = dirty;
        this.accrued = accrued;
        this.zSpread = zSpread;
        this.computedAt = computedAt;
        this.segSums = segSums;
    }

    public long version() { return version; }
    public ZeroCurve curve() { return curve; }
    public int size() { return ids.length; }
    public String id(int i) { return ids[i]; }
    public double dirty(int i) { return dirty[i]; }
    public double clean(int i) { return dirty[i] - accrued[i]; }
    public double zSpread(int i) { return zSpread[i]; }
    /** Snapshot version at which bond i was last repriced (older than version() if a tick did not touch it). */
    public long computedAt(int i) { return computedAt[i]; }

    double[] logDf() { return logDf; }
    double[] dirtyArray() { return dirty; }
    double[] zArray() { return zSpread; }
    long[] computedAtArray() { return computedAt; }
    double[] accruedArray() { return accrued; }
    String[] idArray() { return ids; }
    double[][] segArray() { return segSums; }
}
