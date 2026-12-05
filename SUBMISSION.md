# SUBMISSION

**Submission Header:** Problem 1 – High-Precision Bond Pricing Engine  
**Candidate Name:** Ankush  
**Institution & Roll Identifier:** Vellore Institute of Technology | 23BCE0360  
**GitHub Repository Link:** https://github.com/AnkushMittal552/yubi-challenge-ankush  
**Target Commit Hash:** `b4fae07`

## 1. Problem Definition
A debt marketplace must price diverse bonds (G-Secs, T-bills, callable/amortizing NCDs, floaters)
*exactly* (to the paisa) and keep them *current* as ticks arrive, without bad data reaching a price. I read "price elasticity of demand" two ways, price sensitivity to yield and the cost of trading size, and built both.

## 2. Solution Approach with Use Case
**Use case:** a desk quotes a ₹25 Cr NCD sale.
1. Submit a term sheet (or preset) and a quote: price, yield, Z-spread or DM.
2. Validation: bad rows get a reason code, never a silent price.
3. Receive price, accrued, yield, duration/convexity/DV01, KRDs, YTW, cash flows.
4. Request a size-adjusted bid/ask.
5. Curve ticks reprice the book live; readers see consistent snapshots.

**Decision trade-offs & rationale:**
* **Exact model, fast hot loop:** rational day counts, fixed-point money; doubles only in discounting.
* **Incremental over full reprice:** a tick touches only dependent bonds and two curve segments; bit-identical.
* **JDK-only runtime:** no dependency drift; tiny jlinked JRE.

## 3. User Interface Design
Single-page UI (`make serve`): term-sheet form, analytics, cash flows, KRDs, liquidity ladder, live book. REST: `/api/price`, `/api/ticks`, `/api/snapshot`, `/api/quote`.

## 4. System Architecture & Technical Approach
* **Pricing:** P(y) = Σ CFᵢ·DF(y,tᵢ), tᵢ stepwise per coupon reference period; SIMPLE, COMPOUNDED, CONTINUOUS,
  SIMPLE_THEN_COMPOUNDED. **Halley** (analytic P, P′, P″ in one pass; cubic convergence) with a **Brent** fallback on a maintained bracket, so it always converges.
* **Schedule:** backward generation, calendar/BDC/EOM, notional stub periods, ex-coupon, amortization.
* **Curve:** bootstrap TBILL/ZERO/PAR, linear log-DF; Z-spread, G-spread, KRDs, effective duration; FRN with discount margin.
* **Demand elasticity:** impact_bps = λ·size^β, log-log OLS, 80/20 time split; elasticity = 1/β, Student-t CIs.
* **Data structures, fitted to the workload:** bonds precompute flat `double[]` flows and times (allocation-free solve).
  Ticks are ordered writes, reads dominate: a single writer keeps output deterministic; a node→bonds index and per-bond
  segment sums limit a tick to the flows it moves; a copy-on-write snapshot published by one volatile write gives
  lock-free readers; a fixed pool with static chunks avoids work-stealing overhead.

## 5. Invariants, Concurrency & Edge Conditions
**1,786 automated tests; PIT mutation score 74% on the numerical core.**
* **QuantLib 1.44 parity:** 1,080 day counts + 600 random bonds (stubs, ex-coupon, holidays): price ≤ 1e-7 per 100, yield ≤ 1e-9.
* **jqwik properties:** price↔yield round trip, dirty = clean+accrued, monotone/convex, analytic risk = finite difference,
  ΣKRD = effective duration, YTW ≤ YTM, callable ≤ straight, FRN at par.
* **Concurrency:** 1 vs N threads bit-identical; readers never see torn snapshots.
* **Adversarial:** 29 Feb, coupon-date/leap-day settlement, holiday maturity, matured, no solution, NaN, fuzzed CSV/JSON/term
  sheets, 10 tick reason codes; output hashes repeat exactly.

## 6. Empirical Benchmarks & Performance Metrics
Intel i5-1235U (12 threads), 11.7 GB RAM, Windows 11, Java 22.0.2, ParallelGC; seed 20261206; 50k synthetic bonds
(7 presets, 3M–30Y); means ± 95% CI over 7 trials.
* Price from yield 2.12 M/s ± 3.5%; yield from price 0.94 M/s ± 5.7% (2.89 iterations, 0% Brent).
* Single solve latency p50/p99/p999: 0.8/7.0/11.7 µs.
* Stream (11,384 bonds, 9,818 ticks): 1,148 ticks/s; latency p50/p99/p999 0.87/1.87/3.20 ms; incremental 3.5× faster than full.
* Stress (57k bonds × 98k ticks): 270 ticks/s, p99 7.1 ms, invariants held.
* Liquidity β (true 0.65/0.45): 0.637 [0.605, 0.669] / 0.434 [0.402, 0.467].
* One-command Docker run: 174 s from a cold cache (~2.3 MB/s link), 30 s warm.

## 7. Trade-Off Analysis & Scalability Limits
* Fixed-point flows differ from QuantLib's doubles by ~1e-9; accepted, amounts reconcile exactly.
* Space vs speed: per-bond segment sums cost memory but make ticks 3.5× cheaper.
* **At 10× (~110k bonds, 10k ticks/s):** (1) the single writer saturates: short-end nodes touch ~75% of bonds (~60k bond
  updates per tick). Fix: shard by currency/curve, one writer each; coalesce ticks per node in 1 ms windows.
  (2) Copy-on-write grows to ~1 MB/tick; use chunked persistent arrays. (3) One JVM is core-bound; shard across EKS pods,
  Kafka as the tick log, Redis for latest snapshots.

## 8. AI Assistance Audit Log
**Tool:** Claude Code (Claude Opus 5.5) for design, code, tests and docs, always checked against independent oracles
(QuantLib, finite differences, invariants). Flaws found (full log: `docs/ai-assistance-log.md`):
1. **Stream design** repriced every flow per tick, so tick cost grew with the whole book (run exceeded 300 s). Fix: segment sums (154 s → 22 s), bitwise equal.
2. **`Set.of`** iteration order changed output hashes between runs; caught by the hash check, fixed with ordered output.
3. **ForkJoin + parallel stream** caused intermittent JDK 21 `SIGSEGV`; `hs_err` showed a C2 JIT crash. Fixed pool instead (16/16 runs clean).
