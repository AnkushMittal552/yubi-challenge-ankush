# Defense notes: likely questions, short answers, live-change scripts

Read this the evening before. Every answer points to the code that proves it.

## 0. Two-minute pitch

"BondStream prices bonds exactly and keeps the prices current as the market moves. Exact means rational day counts and
fixed-point money; it matches QuantLib on 1,680 golden cases. Current means a curve tick reprices only the bonds, and only
the cash-flow segments, that the tick touches. That is 3.5× cheaper than a full reprice and bit-for-bit identical to it.
Readers never lock: they read an immutable snapshot published with one volatile write. I read 'price elasticity of demand'
two ways and built both: price sensitivity to yield (duration, convexity, DV01, elasticity, KRDs) and a fitted
demand curve for trading size, which gives size-adjusted bid/ask with confidence intervals. 1,786 tests
(74% PIT mutation score), one-command Docker run in under 3 minutes from a cold cache."

## 1. Pricing maths

**Q: What exactly do you compute?**
Dirty price P(y) = Σ CFᵢ · DF(y, tᵢ). For COMPOUNDED, DF = (1 + y/f)^(−f·tᵢ); SIMPLE, 1/(1 + y·tᵢ); CONTINUOUS, e^(−y·tᵢ).
Clean = dirty − accrued. tᵢ is measured *stepwise* per coupon period with that period's reference dates
(`YieldMath`, `PreparedBond`). That is how ICMA and QuantLib do it, and why the parity test passes.

**Q: Why Halley and not Newton?**
P is smooth and convex in y. The same pass that computes P gives P′ and P″ almost for free (`YieldMath.evaluate`), and
Halley converges cubically: 2.89 iterations on average versus about 4–5 for Newton.

**Q: Why does the solver always converge?** (`YieldSolver`)
P(y) is strictly decreasing when all cash flows are positive, so the root is unique if it exists. Every evaluation
tightens a sign bracket [lo, hi]. If a Halley step is non-finite or leaves the bracket, we switch to **Brent** on that
bracket, which is guaranteed to converge. If the price is above P(lower bound) or below P(1,000,000%), there is no root, and we
return `E_NO_YIELD_SOLUTION` instead of looping. On 50k bonds the Brent fallback was used 0% of the time.

**Q: Why fixed-point money?**
Cash flows are integer nanos per 100 face, rounded HALF_EVEN once. Settlement amounts then reconcile to the paisa and are
identical on every machine. Doubles appear only in discounting, where the result is a price, not an amount owed.
Cost: differences of about 1e-9 against QuantLib's raw doubles, which is why parity tolerance is 1e-7 per 100 face.

**Q: Ex-coupon / record date?** (`BondSchedule.isExCoupon`)
Inside the ex window the buyer will not receive the next coupon, so it is excluded from the price and accrued becomes
*negative* (the seller is paid back the days after settlement). The VEGA NCD in the sample shows dirty < clean for this reason.

**Q: Long first stub?** (`ScheduleTest.longFirstStubUsesNotionalReferencePeriods`)
ICMA splits the stub into notional regular periods: (0.5 + 0.5·91/183) × 7 = 5.2404 per 100, not a naive 5.25.

**Q: Callable bonds?** (`OptionAnalytics`)
Yield-to-worst: price each exercise scenario (the bond truncated at the call date and redeemed at the call price) and take
the lowest yield. At a premium the issuer calls, so YTW < YTM; at a discount YTW = YTM. Property-tested: YTW ≤ YTM and
callable price ≤ straight price.

**Q: Floating-rate notes?** (`FloatingRatePricer`)
Future coupons are projected from curve forwards plus the quoted spread, and discounted on the curve plus a discount margin. Invariant:
zero spread and zero margin on a reset date gives par, because Σ N(DF(s)/DF(e) − 1)·DF(e) + N·DF(end) telescopes to N·DF(start).

## 2. Curve and risk

* Bootstrap: TBILL (simple), ZERO (continuous), PAR (solve each node so the par bond PVs to 1, shortest first).
  Interpolation is linear in log-DF, extrapolation flat-zero. Every input reprices to 6.7e-16.
* Z-spread: one continuous spread over the curve that reprices the bond. G-spread: yield minus interpolated par yield.
* Key-rate durations: bump each node ±0.1 bp. **ΣKRD = effective duration**, because log-DF interpolation is linear in the
  node zeros, so bumping every node equals a parallel shift. This is property-tested.
* Currency-aware: a USD bond never gets an INR Z-spread (`MarketContext.curveFor`).

## 3. "Price elasticity of demand" (be ready to justify the reading)

1. **Price sensitivity:** elasticity = (dP/P)/(dy/y) = −ModDur·y; plus duration, convexity, DV01.
2. **Demand for liquidity:** from trade prints, impact_bps = λ·size^β, fitted as log-log OLS (`LiquidityModel`).
   Demand elasticity = 1/β: the % change in size the market absorbs per 1% change in price concession. It is fitted on the first 80%
   by time and tested on the last 20% (no look-ahead), with Student-t 95% CIs. On synthetic data with a known truth, the fit
   recovers β = 0.65 → 0.637 [0.605, 0.669]. The quote endpoint turns it into size-adjusted bid/ask.

Why both? Yubi is a marketplace: a desk needs risk (1), and a seller of ₹25 Cr of an illiquid NCD needs to know the
concession (2).

## 4. Streaming and concurrency

* **Single writer** (`StreamingEngine.apply`, guarded by one lock). Ticks have a total order, so results are deterministic.
* **Dependency index:** node k → bonds with a cash flow in the two curve segments node k feeds. A 30Y tick touches 15% of bonds;
  a 3M tick touches 76%.
* **Segment partial sums** (`StreamBond`): each bond keeps the PV of each curve segment. A tick recomputes 2 segments, not all
  flows. Summation order is fixed, so incremental == full **bit for bit** (checked at run time and in tests).
* **Fan-out:** fixed worker pool, static contiguous chunks, the caller runs chunk 0; each chunk writes only its own slots.
* **Publication:** a new immutable `BookSnapshot` is assigned to a `volatile` field. `Future.get()` completion happens-before
  that write, and the volatile write happens-before any reader's read, so a reader sees either the old or the new book, never
  a mix. Tested with 3 reader threads that fully reprice every snapshot they see during a tick storm.
* **Bad ticks** (`TickValidator`): NON_FINITE, UNKNOWN_KEY, DUPLICATE, OUT_OF_ORDER, STALE, CROSSED,
  NON_POSITIVE_PRICE, RATE_RANGE, JUMP (fat finger > 100 bp), MISSING_FIELD. Watermarks advance only on accepted ticks.
  **Sequence gaps are accepted** on purpose: a curve tick carries the full level, not a delta, so a missed tick cannot
  corrupt state; the next tick simply supersedes it.

## 5. Scale (what breaks first at 10×)

1. The **single writer**. Short-end ticks touch ~75% of bonds, so at 110k bonds a tick is ~60k bond updates. Fix: shard the book
   by currency/curve with one writer per shard; coalesce ticks per node in 1 ms windows (only the latest level matters).
2. **Copy-on-write allocation** (~1 MB per tick at 110k bonds). Fix: chunked persistent arrays, copying only touched chunks.
3. **One JVM is core-bound.** Fix: shards across pods on EKS; Kafka as the ordered tick log (partition = shard, which keeps
   per-shard ordering and therefore determinism); Redis for latest snapshots; PostgreSQL for term sheets.
Measured today: 57k live bonds × 98k ticks at 270 ticks/s, p99 7.1 ms.

**Q: Why not Spring Boot, given Yubi's stack?** The engine is a library with zero dependencies, which keeps the hot path
allocation-free and the image tiny. In production I would put it behind a Spring Boot service: the `api` package is
a thin adapter and would become a `@RestController`, with no change to the engine.

## 6. AI audit (pick one and tell it as a story)

Best story, **the JVM crash**: inside Docker on JDK 21, about 3 in 10 runs died with SIGSEGV. The `hs_err` file showed the crash in the
C2 compiler thread compiling `ForkJoinTask.doExec`, which is a JIT bug, not a data race. The AI's design ran a parallel stream
inside a custom ForkJoinPool. I replaced it with a fixed pool and static chunks, which is simpler and keeps the same guarantees.
Result: 16 of 16 runs clean. Lesson: verify AI code on the target runtime, not just on your laptop.
Others: the `Set.of` nondeterminism (caught by output hashing), wrong-currency Z-spreads, and wrong AI-written test expectations
(QuantLib showed the code was right). See `docs/ai-assistance-log.md`.

---

## 7. Live-change scripts (practise each once)

### A. Add a day count: ACT/365L (target: under 5 minutes)

1. Create `src/main/java/bondstream/daycount/Act365Leap.java`:

```java
package bondstream.daycount;

import java.time.LocalDate;

/** ACT/365L (simplified, non-annual form): actual days over 366 if the end date is in a leap year, else 365. */
public final class Act365Leap implements DayCount {
    @Override public String code() { return "ACT/365L"; }

    @Override public YearFraction fraction(LocalDate d1, LocalDate d2, LocalDate rs, LocalDate re) {
        if (d2.isBefore(d1)) return fraction(d2, d1, rs, re).negate();
        return YearFraction.of(DayCount.days(d1, d2), d2.isLeapYear() ? 366 : 365);
    }
}
```

2. In `DayCounts`, add the constant `public static final DayCount ACT_365L = new Act365Leap();` and, in the static block,
   `register(ACT_365L, "ACT/365 LEAP", "ISMA-YEAR");`
3. Test it: `day_count=ACT/365L` in any term sheet, or a unit test:
   `assertEquals(31.0/366, DayCounts.of("ACT/365L").fraction(LocalDate.parse("2024-01-01"), LocalDate.parse("2024-02-01")).value(), 0);`
4. `mvn -q package -DskipTests && java -jar target/bondstream.jar run --quick`

### B. Add a holiday calendar (no rebuild)

Create `data/sample/calendars/MY_EXCH.txt`:
```
weekend=SAT,SUN
2027-01-26
2027-08-16
```
and set `calendar=MY_EXCH` on a term sheet. It is loaded at run time (`DataSet.load`).

### C. Add a market preset (no code)

Append to `src/main/resources/presets.properties`:
```
IN_CP.currency=INR
IN_CP.coupon_type=ZERO
IN_CP.day_count=ACT/365F
IN_CP.payment_bdc=FOLLOWING
IN_CP.redemption_bdc=FOLLOWING
IN_CP.calendar=IN_NSE
IN_CP.settlement_lag=0
IN_CP.yield_compounding=SIMPLE
IN_CP.yield_frequency=1
IN_CP.yield_day_count=ACT/365F
```
(commercial paper), then use `preset=IN_CP`. Rebuild the jar, because the file is a classpath resource.

### D. "Change the jump threshold / staleness window"

`Pipeline.engine(...)`: `new TickValidator(nodes, ids, 60_000 /* stale ms */, 100 /* jump bps */, curvePct)`.

### E. "Show me it is deterministic"

Run twice and compare `deterministic_output_sha256` in `results/run_summary.json`; or `mvn -q test -Dtest=SampleDataTest`.
