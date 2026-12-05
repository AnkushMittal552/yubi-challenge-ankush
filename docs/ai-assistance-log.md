# AI assistance log (full version; SUBMISSION.md §8 is the condensed form)

**Tools used:** Claude Code (Anthropic, Claude Opus 5.5) for design discussion, code generation, test generation and
documentation drafts. QuantLib 1.44 (not AI) served as the independent oracle for checking AI-written finance code.

**Working rule:** AI-generated code was never accepted on review alone. Every pricing path is checked against
something the AI did not write: QuantLib golden vectors, finite differences, or algebraic invariants (round trips,
telescoping, strip parity). Every output file is hashed so that nondeterminism shows up immediately.

Below are the real defects found in AI output during the build, with diagnosis and fix.

---

### 1. Streaming design that could not finish (performance)

* **AI output:** the first `StreamingEngine` repriced *every cash flow* of every bond that depended on a curve
  node. The run-time determinism check replayed the *whole* universe single-threaded.
* **Symptom:** the first end-to-end run did not finish within 300 s.
* **Diagnosis:** a short-end node (3M–2Y) feeds about 75% of bonds, so each tick did roughly 70% of a full reprice. Timing per
  stage showed the single-threaded replay dominating.
* **Fix:** precompute, for each cash flow, its curve segment and interpolation weights, and keep per-bond *segment partial
  sums*. A tick on node *k* only recomputes segments *k* and *k+1*. The determinism check runs on a 5,000-bond × 3,000-tick
  sub-universe. Run time fell from 154 s to about 22 s, and incremental reprice is 2–4× faster than full while staying **bit-identical** to it
  (checked at run time and in tests).

### 2. Wrong-currency curve (correctness)

* **AI output:** Z-spreads and key-rate durations were computed for *every* bond against the single INR curve.
* **Symptom:** UST, EUR and Gilt bonds showed Z-spreads of about −190 bp, which is plausible-looking but meaningless.
* **Fix:** a currency-aware `MarketContext` (`curveFor` / `benchmarkFor` return nothing for other currencies) and
  `curve_currency` in `market.properties`. The streaming universe filters by currency.

### 3. Nondeterministic output from `Set.of` (determinism)

* **AI output:** a validation message built from `Set.of(1, 2, 3, 4, 6, 12)`.
* **Symptom:** `run_summary.json` hashes differed between two identical runs. `Set.of` iteration order is randomised
  per JVM instance.
* **Fix:** a literal, ordered message. The output-hash comparison is now part of the end-to-end test and CI.

### 4. JVM crash from a parallel-stream-in-ForkJoinPool pattern (robustness)

* **AI output:** the engine fanned work out with `pool.submit(() -> IntStream.range(..).parallel().forEach(..)).join()`.
* **Symptom:** inside the Linux container on Temurin JDK 21 (21.0.5 and 21.0.13), the run died intermittently (about 3 in 10 runs)
  with `SIGSEGV` in C2 (`Node::unique_ctrl_out`) while compiling `ForkJoinTask::doExec`. It did not happen on
  Windows JDK 22 or on JDK 25.
* **Diagnosis:** this is a HotSpot JIT bug, not a data race (`hs_err` showed the crash in the compiler thread). A
  `CompileCommand` exclusion did not avoid it.
* **Fix:** replace the trick with a fixed worker pool and static contiguous chunks (the caller runs chunk 0). This is simpler
  and keeps the "each task writes only its own slots" guarantee. Result: 16 of 16 container runs clean on JDK 21.

### 5. Hand-computed test expectations that were wrong (tests are checked too)

* **AI output:** unit-test expectations for an ACT/ACT-ICMA long first stub (5.25) and a 30E/360 period.
* **Symptom:** the tests failed against the implementation.
* **Diagnosis:** the *tests* were wrong. A long stub is measured in two notional reference periods
  (0.5 + 0.5·91/183 → 5.2404). 30E/360 does not move 29 Feb to 30. The implementation matched QuantLib.
* **Fix:** corrected expectations, each with a comment showing the derivation. Lesson: an AI-written test
  must itself be checked against an oracle.

### 6. Finite-difference tolerance too tight (flaky property)

* **AI output:** a convexity check with step h = 1e-6.
* **Symptom:** a jqwik property failed on a long bond with a 0.2% difference.
* **Diagnosis:** a second difference has cancellation error of about 4ε/h², which is about 1e-3 at h = 1e-6. That is test noise, not a pricing bug.
* **Fix:** h = 1e-4 for the second derivative. Stable over repeated randomized runs.

### 7. Sample generator missing a column (data)

* **AI output:** `make_sample_data.py` did not include `currency` in its column list.
* **Symptom:** the `CUSTOM-QTR-ACT360` bond (CUSTOM preset has no default currency) was rejected with `E_NO_CURVE`.
* **Fix:** added the column and regenerated the sample. `SampleDataTest` now asserts that the bond is priced.

### 8. Leaky error messages (polish)

* **AI output:** rejections showed raw Java messages (`No enum constant bondstream.marketdata.Tick.Type.CURVEX`,
  BigDecimal parser text), and malformed API parameters returned HTTP 500.
* **Fix:** user-facing messages (`unknown tick type 'CURVEX' (expected CURVE or QUOTE)`), and
  `IllegalArgumentException` mapped to HTTP 400. Covered by `ApiServerTest`.
