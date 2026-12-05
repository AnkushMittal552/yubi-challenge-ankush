package bondstream.pricing;

import bondstream.termsheet.InvalidInputException;

/** Yield-based pricing and risk for a {@link PreparedBond}. Stateless and thread-safe. */
public final class BondPricer {
    private BondPricer() {}

    public static Valuation fromYield(PreparedBond b, double yield) throws InvalidInputException {
        if (!Double.isFinite(yield)) throw new InvalidInputException("E_NAN", "yield", "yield must be finite");
        double lo = b.basis().lowerBound(b.maxYieldTime());
        if (yield <= lo) throw new InvalidInputException("E_RANGE", "yield", "yield " + yield + " is below the convention's floor " + lo);
        double[] e = new double[4];
        YieldMath.evaluate(b, yield, e);
        return build(b, yield, e, 0);
    }

    public static Valuation fromDirtyPrice(PreparedBond b, double dirty) throws InvalidInputException {
        YieldSolver.Result r = YieldSolver.solve(b, dirty);
        double[] e = new double[4];
        YieldMath.evaluate(b, r.yield(), e);
        return build(b, r.yield(), e, r.iterations());
    }

    public static Valuation fromCleanPrice(PreparedBond b, double clean) throws InvalidInputException {
        if (!Double.isFinite(clean)) throw new InvalidInputException("E_NAN", "price", "price must be finite");
        return fromDirtyPrice(b, clean + b.accrued());
    }

    private static Valuation build(PreparedBond b, double y, double[] e, int iterations) {
        double p = e[0];
        double mod = -e[1] / p;
        double conv = e[2] / p;
        double mac = e[3] / p;
        double dv01 = -e[1] * 1e-4;
        double elasticity = -mod * y;
        double accrued = b.accrued();
        return new Valuation(b.schedule().termSheet().id(), b.settlement(), p - accrued, p, b.accruedExact(), y,
                mac, mod, conv, dv01, elasticity, b.exCoupon(), b.outstandingFraction(), iterations);
    }
}
