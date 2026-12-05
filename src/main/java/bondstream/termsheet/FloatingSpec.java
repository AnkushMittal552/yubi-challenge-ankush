package bondstream.termsheet;

import java.math.BigDecimal;

/**
 * Floating coupon = index rate + spread. The coupon of the period that is already
 * running uses the known fixing; later coupons are projected from the curve's forwards.
 */
public record FloatingSpec(String index, BigDecimal spreadBps, BigDecimal currentFixingPct) {}
