# BondStream: a streaming, high-precision bond pricing engine

**VIT × Yubi Engineering Campus Challenge, Problem 1: High-Precision Bond Pricing Engine.**

BondStream prices fixed-income instruments the way a debt marketplace needs them priced. It is *exact*
(rational day counts, fixed-point money, matching QuantLib on 1,680 golden cases). It is *convention-heavy*
(Indian G-Secs, SDLs, T-bills, corporate NCDs, plus US/UK/EUR presets, with stubs, ex-coupon, amortization,
step-ups, calls/puts and floaters). It is *streaming*: a curve tick reprices only the bonds and cash-flow
segments it touches, and readers see consistent snapshots without locks. It also answers the
"price elasticity of demand" question twice: once as price sensitivity (duration, convexity, DV01,
elasticity, key-rate durations) and once as a fitted secondary-market demand curve that gives size-adjusted
bid/ask quotes with confidence intervals.

Java 21 (also runs on 25), **zero runtime dependencies** (JDK only). JUnit 5 and jqwik are used for tests only.

---

## One-command run

**The single command** (builds and runs end to end on the sample evaluation data, any OS with Docker):

```
docker build -t bondstream . && docker run --rm bondstream
```

The same thing through a wrapper:

| Platform | Command |
|---|---|
| Linux / macOS | `sh run.sh` (or `./run.sh`) |
| Windows | `.\run.ps1` |
| Make | `make run` |
| Plain Docker | `docker build -t bondstream . && docker run --rm bondstream` |

The container prices the sample data, replays a ~10k-tick market-data stream over ~11k bonds, checks every
runtime invariant, benchmarks the solver, and prints a summary table. Exit code `0` means every invariant held; `2` means one was violated.

**Measured time for the one command on a 12-core laptop (Docker Desktop, ~2.3 MB/s download):
174 s from a completely empty Docker cache** (142 s build, mostly the one ~214 MB image pull, plus a 32 s run), and about 30 s warm.
The default image is built with plain `javac` + `jlink` because the runtime has no third-party dependencies. It runs on a
2-module custom JRE on the bare Ubuntu base, which is the JDK image's own first layer, so a cold build downloads exactly one image.
The full test suite runs in the same pinned JDK with `docker build --target test .` (`make test-docker`, `./run.sh test`).
If Docker is missing, `run.sh` / `run.ps1` fall back to a local JDK 21+ and Maven 3.9 (`mvn package` ≈ 25 s with tests, run ≈ 22 s).

Other commands (each also works through `run.sh <cmd>`):

```
make test        # all tests (unit, edge, property, golden, concurrency, adversarial, API), local Maven
make test-docker # the same 1,786 tests inside the pinned JDK image
make local       # build + run without Docker
make stress      # 100,000 bonds x 100,000 ticks (measured: 57k live bonds, 98k ticks, 376 s, all invariants held)
make serve       # REST API + web UI on http://localhost:8080 with a simulated live feed
make mutation    # PIT mutation testing
java -jar target/bondstream.jar run --data <your-dir> --out <dir> [--threads n] [--quick]
```

Results go to `results/`:

| File | Content |
|---|---|
| `valuations.csv` | one row per priced quote: clean/dirty/accrued, YTM, Macaulay/modified duration, convexity, DV01, price elasticity, effective duration, Z-spread, G-spread, DM, YTW + scenario, settlement amount, size-adjusted bid/ask |
| `rejected_inputs.csv` | every rejected row (term sheet, quote, curve point, tick, trade) with source, line, reason code and message |
| `valuations_detail.json` | per-quote cash-flow table, key-rate durations, call/put scenarios, liquidity ladder |
| `curve.json` | bootstrapped zero curve + reprice error of every input instrument |
| `liquidity_model.json` | impact-law fit per segment: λ, β, standard errors, 95% CIs, out-of-sample MAE/R², demand elasticity |
| `stream_report.json` | tick throughput, p50…p999 latency, rejections by reason, incremental-vs-full speedup, invariants |
| `performance.json` | solver throughput with 95% CIs over repeated trials, latency percentiles, environment |
| `run_summary.json` | counts, rejection codes, `invariants_ok`, SHA-256 of every deterministic output file |

---

## Architecture: execution flow

```mermaid
flowchart LR
    subgraph Inputs
        TS[termsheets.csv] --> F
        Q[quotes.csv]
        C[curve.csv]
        T[ticks.csv + synthetic stream]
        TR[trades.csv]
        MP[market.properties]
    end
    F[TermSheetFactory<br/>presets + validation] -->|typed issues| REJ[(rejected_inputs.csv)]
    F --> SB[ScheduleBuilder<br/>calendar, BDC, EOM, stubs,<br/>ex-dates, amortization, steps]
    C --> BS[CurveBootstrapper<br/>TBILL / ZERO / PAR] --> ZC[ZeroCurve v1<br/>immutable]
    SB --> PB[PreparedBond<br/>flows per 100 outstanding,<br/>yield times, curve times,<br/>exact accrued]
    Q --> AS[AnalyticsService]
    PB --> AS
    ZC --> AS
    TR --> LM[LiquidityModel<br/>log-log OLS, t-CIs] --> AS
    AS --> VAL[(valuations.csv / .json)]
    PB --> SE[StreamingEngine<br/>single writer]
    ZC --> SE
    T --> TV[TickValidator<br/>10 reason codes] -->|accepted| SE
    TV -->|rejected| REJ
    SE -->|volatile publish| SNAP[BookSnapshot vN<br/>copy-on-write]
    SNAP --> API[REST API + UI]
    SNAP --> CHK[Invariant checks:<br/>incremental == full,<br/>1 thread == N threads]
```

**Step by step (`run`):**

1. **Load and validate.** `DataSet` reads every input file (and any user holiday calendars in `<data>/calendars/`).
   A row is either accepted or written to `rejected_inputs.csv` with a code (`E_PARSE`, `E_RANGE`, `E_DATES`, `E_AMORT_SUM`,
   `E_BAD_ID`, ...). It is never silently dropped and never crashes the run. `TermSheetFactory` fills blanks from the market
   preset (`presets.properties`) and collects *all* issues per row.
2. **Schedule.** `ScheduleBuilder` generates dates backward from maturity (QuantLib convention), applies the
   holiday calendar and business-day conventions, handles end-of-month rolls, short and long stubs with notional
   reference periods, ex-coupon dates, amortization, step-ups and floating periods. Amounts are fixed-point integers
   (1e-9 per 100 face, HALF_EVEN).
3. **Curve.** `CurveBootstrapper` builds a zero curve from T-bill, zero and par-bond quotes (linear in log-DF,
   flat-zero extrapolation) and verifies that every input reprices to within 1e-12.
4. **Liquidity / demand elasticity.** `LiquidityModel` fits `impact_bps = λ · size^β` per segment on the first
   80% of trades by time and tests on the last 20%. Demand elasticity is `1/β`, with Student-t confidence intervals.
5. **Price quotes.** `AnalyticsService` turns each quote (clean, dirty, yield, Z-spread or DM) into the full
   analytics row. The yield solver is Halley's method using analytic P, P′, P″ from one pass, with a Brent fallback on a
   sign bracket (2.9 iterations on average, no Brent fallback on 50k bonds). Implied yields outside [−20%, 500%] are
   rejected as implausible.
6. **Stream.** `StreamingEngine` builds a dependency index from curve node to bonds and keeps per-bond
   *segment* partial sums. A tick on node *k* recomputes only the segments that node *k* feeds, in only the bonds that
   depend on it (fanned out over a fixed worker pool in static chunks), then publishes a new immutable `BookSnapshot`
   with a single volatile write.
7. **Verify.** At run time the engine checks that incremental equals full reprice **bit for bit** and that 1 thread
   equals N threads **bit for bit**. Benchmarks report means with 95% CIs over repeated trials.
8. **Write.** Results are written together with the SHA-256 of every deterministic file. Two runs produce identical hashes.

### Module map (`src/main/java/bondstream/`)

| Package | Responsibility |
|---|---|
| `time` | holiday calendars (NSE 2000–2080 exported from QuantLib), business-day conventions, tenors |
| `daycount` | exact rational year fractions: 30/360, 30E/360, ACT/360, ACT/365F, ACT/364, NL/365, ACT/ACT ICMA/ISDA/AFB |
| `termsheet` | term-sheet model, market presets, validation with typed issue codes |
| `schedule` | cash-flow schedule generation, accrued interest, ex-coupon |
| `pricing` | prepared bonds, yield math (P, P′, P″), Halley+Brent solver, risk, callable/putable YTW |
| `curve` | bootstrapping, zero curve, Z-spread, KRDs, effective duration, FRN pricer, par-yield curve |
| `marketdata` | ticks and the tick validator |
| `stream` | incremental streaming engine, segment sums, copy-on-write snapshots |
| `liquidity` | trade prints, impact-law regression, Student-t |
| `service` | analytics orchestration per quote, market context (currency-aware) |
| `app` | CLI, pipeline, data loading, synthetic universe |
| `api` | JDK `HttpServer` REST API + single-page UI (`src/main/resources/ui`) |
| `io`, `bench`, `sim` | CSV/JSON (no dependencies), benchmarking harness, deterministic synthetic data |

---

## Input schema (bring your own data)

Point `--data` at any directory with these files. Lines starting with `#` are comments; columns may appear in
any order; blank cells take the preset default.

**`market.properties`** (required): `valuation_date=YYYY-MM-DD` (the engine never reads the clock),
`curve_currency=INR`, optional `seed`, `stream.synthetic_bonds`, `stream.synthetic_ticks`, `bench.bonds`, `bench.trials`.

**`termsheets.csv`** (required)

| Column | Values |
|---|---|
| `id` | 1–64 chars `[A-Za-z0-9._-/]`, unique |
| `preset` | `IN_GSEC`, `IN_SDL`, `IN_TBILL`, `IN_CORP_NCD`, `US_TREASURY`, `UK_GILT`, `EUR_CORP`, `CUSTOM` |
| `currency`, `face`, `redemption_pct` | e.g. `INR`, `100000`, `100` |
| `coupon_type`, `coupon_pct`, `frequency` | `FIXED` / `ZERO` / `STEP` / `FLOATING`; percent; 1, 2, 3, 4, 6, 12 |
| `issue_date`, `maturity_date`, `first_coupon_date` | ISO dates (first coupon optional: gives a short/long stub) |
| `day_count`, `yield_day_count` | `30/360`, `30E/360`, `ACT/360`, `ACT/365F`, `ACT/364`, `NL/365`, `ACT/ACT-ICMA`, `ACT/ACT-ISDA`, `ACT/ACT-AFB` |
| `accrual_bdc`, `payment_bdc`, `redemption_bdc` | `UNADJUSTED`, `FOLLOWING`, `MODIFIED_FOLLOWING`, `PRECEDING`, `MODIFIED_PRECEDING` |
| `calendar`, `eom` | `IN_NSE`, `WEEKENDS`, `NULL`, or `NAME` for any `<data>/calendars/NAME.txt` you supply; `true`/`false` |
| `ex_coupon_days`, `settlement_lag` | calendar days before payment (record date); business days T+n |
| `yield_compounding`, `yield_frequency` | `COMPOUNDED`, `SIMPLE`, `CONTINUOUS`, `SIMPLE_THEN_COMPOUNDED` |
| `steps`, `amortization`, `calls`, `puts` | `date:value\|date:value` (step rate %, principal % of face, exercise price) |
| `float_index`, `float_spread_bps`, `current_fixing_pct` | floating-rate notes |

**`quotes.csv`** (required): `bond_id,settlement_date,quote_type,quote`, where `quote_type` is one of `CLEAN_PRICE`,
`DIRTY_PRICE`, `YIELD` (%), `ZSPREAD_BPS`, `DM_BPS`. A blank settlement date means T+lag from the valuation date.

**`curve.csv`**: `kind,tenor,rate_pct,frequency` with `kind` ∈ `TBILL`, `ZERO`, `PAR`.
**`ticks.csv`**: `seq,ts_millis,source,type,key,bid,ask,value` (`CURVE`: key = node, value = zero %;
`QUOTE`: key = bond, bid/ask = clean prices).
**`trades.csv`**: `trade_id,bond_id,trade_date,side,size_cr,trade_yield_pct,mid_yield_pct`, where side is `CLIENT_BUY` or `CLIENT_SELL`.
**`calendars/NAME.txt`** (optional): `weekend=SAT,SUN` on the first line, then one ISO holiday date per line.

The sample in `data/sample/` (all issuers fictional) holds 15 valid bonds covering every convention, plus 17
deliberately invalid term sheets, 9 invalid quotes, a bad curve row and adversarial ticks.
`tools/sample/make_sample_data.py` regenerates it. `tests/java/bondstream/app/OutOfSampleTest` shows a completely
unseen data set (USD curve, Fri/Sat-weekend user calendar, ICMA quarterly bond) priced end to end.

---

## REST API and UI (`make serve`)

| Method | Path | Purpose |
|---|---|---|
| GET | `/` | single-page UI: term-sheet form, analytics, cash flows, KRDs, call/put scenarios, liquidity ladder, live book with curve chart, tick sender, tape |
| GET | `/api/health`, `/api/meta` | status; presets, day counts, calendars, curve nodes |
| POST | `/api/price` | `{"termsheet":{...}, "quote_type":"YIELD", "quote":7.1, "settlement_date":"..."}` gives a full analytics row; errors give `422` with every issue code |
| GET | `/api/snapshot` | current live book (version, curve, prices) |
| POST | `/api/ticks` | `{"type":"CURVE","key":"5Y","value":6.3}` is validated, applied incrementally and reports latency |
| GET | `/api/quote?bond=ID&size=25` | size-adjusted bid/ask from the fitted impact law |

Bodies are capped at 64 KiB. Malformed input returns `400` or `422`, never `500`.

---

## Tests (`tests/java`, 1,786 tests)

`tests/README.md` maps every test class to the PDF's unit / edge-case / invariant categories.

| Kind | Where | What |
|---|---|---|
| Golden parity | `golden/QuantLibParityTest` | 1,080 day-count + 600 random bonds vs QuantLib 1.44: prices to 1e-7 per 100 face, yields to 1e-9, accrued to 1e-9 |
| Unit + edge | `daycount`, `time`, `schedule`, `pricing`, `curve`, `liquidity` | Feb-29, settlement on a coupon date / leap day, ex-coupon (negative accrued), holiday maturity, long stubs, negative and >40% yields, sub-period maturity, matured, no solution, NaN |
| Invariants (property-based) | `pricing/PricingProperties` (jqwik, 150–300 random bonds each) | price↔yield round trip, dirty = clean + accrued, monotone + convex, analytic duration/convexity/DV01 = finite difference, face scaling, zero-coupon Macaulay = T, strip parity, Z-spread round trip, ΣKRD = effective duration, YTW ≤ YTM, callable ≤ straight, principal sums to face, contiguous schedule |
| Concurrency | `stream/StreamingEngineTest` | incremental == full (bitwise), 1 vs N threads identical, 3 reader threads never see a torn snapshot during a tick storm, rejected ticks change nothing |
| Adversarial | `io/ParserFuzzProperties`, `app/SampleDataTest`, `marketdata/TickValidatorTest`, `api/ApiServerTest` | CSV/JSON/term-sheet fuzzing never throws unchecked; every bad sample row rejected with its code; all 10 tick reason codes; HTTP error mapping |
| End to end | `app/SampleDataTest`, `app/OutOfSampleTest` | full pipeline twice: all invariants hold, output hashes identical; unseen data set priced |

**Mutation testing** (`make mutation`, PIT 1.17.1, on the numerical core: `daycount`, `pricing`, `schedule`, `time`):
721 mutants, **534 killed (74%)**, line coverage of the mutated classes 92%, test strength 78%. The report is written to
`target/pit-reports/index.html`. Almost half of the 147 survivors (71) are in `YieldSolver`:
an arithmetic or boundary mutation inside a Halley/Brent step changes the path to the root but not the root, because the
bracket safeguard still converges to the same tolerance, so no output-level test can tell them apart.

Regenerate the golden vectors with `make golden` (Python + `QuantLib==1.44`, pinned in `tools/golden/requirements.txt`).

## Reproducibility and pinning

* Images are pinned by digest: Temurin JDK 21.0.13.1+2 for build and test, and Ubuntu 24.04 (the JDK image's own base layer) for runtime. Maven is pinned by version + SHA-256.
* `pom.xml` pins every plugin and dependency. `maven-enforcer` fails the build on version ranges, SNAPSHOTs or unpinned plugins.
  `.mvn/maven.config` turns on strict repository checksums. `maven-dependencies.sha256` locks the SHA-256 of every third-party jar
  and is verified in the Docker `test` stage (regenerate with `tools/lock/update_lock.sh`).
* Reproducible jar (`project.build.outputTimestamp`, `jar --date`); no wall-clock or random state in priced output; a fixed seed for all synthetic data.
* CI (`.github/workflows/ci.yml`, actions pinned by commit SHA) runs `mvn verify`, the end-to-end run, a determinism re-run,
  the Docker test stage and the one-command Docker run.

## Extending (live-change friendly)

* **New day count:** implement `DayCount` (one method) and register it in `DayCounts`.
* **New holiday calendar:** put `XYZ.txt` (`weekend=SAT,SUN` then one ISO date per line) in `<data>/calendars/`; it is loaded at run time with no rebuild.
  To ship it built in, place it in `src/main/resources/calendars/` and list it in `index.txt`.
* **New market preset:** add `PRESET.key=value` lines to `presets.properties`. No code change is needed.
