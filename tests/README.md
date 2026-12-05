# Test suite map

`mvn verify` (or `make test`, or `docker build --target test .`) runs all 1,786 tests in about 25 s.

| Condition (PDF) | Test classes | What they prove |
|---|---|---|
| **Unit** | `daycount/DayCountTest`, `time/CalendarTest`, `pricing/YieldSolverFallbackTest` (Brent fallback, clamps, tolerance exits), `schedule/ScheduleTest`, `curve/CurveTest`, `liquidity/LiquidityModelTest`, `marketdata/TickValidatorTest` | each convention and component on hand-derived values |
| **Edge case** | `pricing/PricingTest`, `schedule/ScheduleTest`, `app/SampleDataTest`, `app/OutOfSampleTest` | 29 Feb and leap-day settlement, settlement on a coupon date, ex-coupon (negative accrued), holiday maturity, long stubs, negative and >40% yields, sub-period maturity, matured bond, price with no yield, NaN/∞, unseen data set with a user calendar |
| **Invariant** | `pricing/PricingProperties` (jqwik, random bonds), `curve/CurveTest`, `stream/StreamingEngineTest`, `app/SampleDataTest` | round trip price↔yield, dirty = clean + accrued, monotone/convex, analytic = finite-difference risk, face scaling, zero Macaulay = T, strip parity, ΣKRD = effective duration, YTW ≤ YTM, callable ≤ straight, principal = face, curve reprices inputs, FRN at par, incremental == full (bitwise), 1 thread == N threads, no torn snapshots, identical output hashes across runs |
| **Exact numerical parity** | `golden/QuantLibParityTest` + `resources/golden/*.csv` | 1,080 day-count and 600 bond cases against QuantLib 1.44 |
| **Adversarial** | `io/ParserFuzzProperties`, `api/ApiServerTest`, `marketdata/TickValidatorTest`, `app/SampleDataTest` | fuzzed CSV/JSON/term sheets never throw unchecked; malformed HTTP gives 400/422; 10 tick rejection codes; every bad sample row rejected with its code |

Mutation testing (`make mutation`, PIT, numerical core: daycount, pricing, schedule, time): 721 mutants, 534 killed (74%), 92% line coverage on the mutated classes, test strength 78%.

Helpers: `support/Bonds` (term-sheet builder), `support/Fixtures` (shared curve).
