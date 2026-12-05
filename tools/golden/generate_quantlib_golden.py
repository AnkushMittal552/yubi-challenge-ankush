"""Generates golden test vectors from QuantLib, an independent open-source reference implementation.

Usage:  python tools/golden/generate_quantlib_golden.py tests/resources/golden
Requires QuantLib==1.44 (tools/golden/requirements.txt). Deterministic (fixed seed); outputs are committed,
so the Java test suite needs no Python at build time.

Outputs
  daycount_cases.csv   QuantLib yearFraction for random date pairs under every supported day count
  bond_cases.csv       fixed-rate and zero-coupon bonds: price/accrued/duration/convexity at a yield,
                       and the yield QuantLib solves from a perturbed market price
"""
import csv
import random
import sys
from pathlib import Path

import QuantLib as ql

SEED = 20261206

DAYCOUNTS = {
    "30/360": ql.Thirty360(ql.Thirty360.BondBasis),
    "30E/360": ql.Thirty360(ql.Thirty360.European),
    "ACT/360": ql.Actual360(),
    "ACT/365F": ql.Actual365Fixed(),
    "ACT/364": ql.Actual364(),
    "NL/365": ql.Actual365Fixed(ql.Actual365Fixed.NoLeap),
    "ACT/ACT-ICMA": ql.ActualActual(ql.ActualActual.ISMA),
    "ACT/ACT-ISDA": ql.ActualActual(ql.ActualActual.ISDA),
    "ACT/ACT-AFB": ql.ActualActual(ql.ActualActual.AFB),
}
CALENDARS = {"NULL": ql.NullCalendar(), "WEEKENDS": ql.WeekendsOnly(), "IN_NSE": ql.India()}
BDCS = {"UNADJUSTED": ql.Unadjusted, "FOLLOWING": ql.Following, "MODIFIED_FOLLOWING": ql.ModifiedFollowing,
        "PRECEDING": ql.Preceding}
FREQS = {1: ql.Annual, 2: ql.Semiannual, 4: ql.Quarterly, 12: ql.Monthly}
COMP = {"COMPOUNDED": ql.Compounded, "SIMPLE": ql.Simple, "CONTINUOUS": ql.Continuous}


def qd(s: str) -> ql.Date:
    y, m, d = map(int, s.split("-"))
    return ql.Date(d, m, y)


def iso(d: ql.Date) -> str:
    return f"{d.year():04d}-{d.month():02d}-{d.dayOfMonth():02d}"


def rand_date(r: random.Random, lo: ql.Date, hi: ql.Date) -> ql.Date:
    return lo + r.randint(0, hi.serialNumber() - lo.serialNumber())


def daycount_cases(out: Path, r: random.Random) -> int:
    rows = []
    lo, hi = qd("2000-01-01"), qd("2060-12-31")
    for code, dc in DAYCOUNTS.items():
        for _ in range(120):
            d1 = rand_date(r, lo, hi)
            d2 = d1 + r.choice([0, 1, 27, 28, 29, 30, 31, 59, 90, 181, 182, 183, 365, 366, 730, r.randint(1, 9000)])
            if code == "ACT/ACT-ICMA":
                # explicit reference period: regular, short stub, long first stub, long final stub
                months = r.choice([1, 3, 6, 12])
                kind = r.choice(["regular", "short", "longfirst", "longfinal"])
                if kind == "regular":
                    rs, re_ = d1, d1 + ql.Period(months, ql.Months)
                    d2 = rand_date(r, d1 + 1, re_)
                elif kind == "short":
                    re_ = d2 if d2 > d1 else d1 + 30
                    d2 = re_
                    rs = re_ - ql.Period(months, ql.Months)
                    if rs > d1:
                        rs, re_ = d1, d1 + ql.Period(months, ql.Months)
                        d2 = rand_date(r, d1 + 1, re_)
                elif kind == "longfirst":
                    re_ = d1 + ql.Period(months, ql.Months) + r.randint(1, 25)
                    rs = re_ - ql.Period(months, ql.Months)
                    d2 = rand_date(r, rs + 1, re_)
                else:
                    rs, re_ = d1, d1 + ql.Period(months, ql.Months)
                    d2 = re_ + r.randint(1, 500)
                yf = dc.yearFraction(d1, d2, rs, re_)
                rows.append([code, iso(d1), iso(d2), iso(rs), iso(re_), repr(yf)])
            else:
                rows.append([code, iso(d1), iso(d2), "", "", repr(dc.yearFraction(d1, d2))])
    with open(out, "w", newline="\n", encoding="utf-8") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["day_count", "d1", "d2", "ref_start", "ref_end", "ql_year_fraction"])
        w.writerows(rows)
    return len(rows)


def bond_cases(out: Path, r: random.Random) -> int:
    rows = []
    case = 0
    attempts = 0
    while case < 600 and attempts < 5000:
        attempts += 1
        zero = r.random() < 0.12
        code = r.choice(list(DAYCOUNTS))
        freq = r.choice(list(FREQS))
        cal_name = r.choice(list(CALENDARS))
        cal = CALENDARS[cal_name]
        abdc = r.choice(list(BDCS))
        pbdc = r.choice(["FOLLOWING", "MODIFIED_FOLLOWING", "PRECEDING"])
        issue = rand_date(r, qd("2018-01-01"), qd("2026-12-31"))
        tenor_m = r.choice([7, 13, 18, 24, 36, 60, 84, 120, 180, 240, 360]) if not zero else r.choice([3, 6, 12, 24, 36])
        maturity = issue + ql.Period(tenor_m, ql.Months) + r.choice([0, 0, 0, r.randint(1, 40)])
        first = None
        if not zero and r.random() < 0.25:
            # long or short first coupon date, after issue and before maturity
            cand = issue + ql.Period(12 // freq, ql.Months) + r.randint(-40, 60)
            if issue < cand < maturity - 40:
                first = cand
        ex_days = r.choice([0, 0, 0, 7, 15]) if not zero else 0
        coupon = round(r.uniform(0.0, 14.0), 3) if not zero else 0.0
        dc = DAYCOUNTS[code]
        try:
            if zero:
                bond = ql.ZeroCouponBond(0, cal, 100.0, maturity, BDCS[pbdc], 100.0, issue)
            else:
                sched = ql.Schedule(issue, maturity, ql.Period(FREQS[freq]), cal, BDCS[abdc], BDCS[abdc],
                                    ql.DateGeneration.Backward, False, first if first else ql.Date())
                if ex_days:
                    bond = ql.FixedRateBond(0, 100.0, sched, [coupon / 100.0], dc, BDCS[pbdc], 100.0, issue, cal,
                                            ql.Period(ex_days, ql.Days), ql.NullCalendar(), ql.Unadjusted, False)
                else:
                    bond = ql.FixedRateBond(0, 100.0, sched, [coupon / 100.0], dc, BDCS[pbdc], 100.0, issue)
        except RuntimeError:
            continue
        pays = [cf.date() for cf in bond.cashflows()]
        last_pay = max(pays)
        lo = max(issue + 1, qd("2018-01-02"))
        if last_pay - lo < 10:
            continue
        settle = cal.adjust(rand_date(r, lo, last_pay - 5), ql.Following)
        if settle >= last_pay or settle < issue:
            continue
        if ex_days and any(settle == p - ex_days for p in pays):
            continue  # stay off the exact ex-date boundary (convention choice, documented)
        remaining = [p for p in pays if p > settle]
        comp_name = "COMPOUNDED"
        if len(set(remaining)) == 1:
            comp_name = r.choice(["COMPOUNDED", "SIMPLE", "CONTINUOUS"])
        elif r.random() < 0.15:
            comp_name = "CONTINUOUS"
        yfreq = freq if not zero else r.choice([1, 2])
        yld = round(r.uniform(-0.01, 0.45), 6)
        ql.Settings.instance().evaluationDate = settle
        y_dc = dc
        try:
            clean = ql.BondFunctions.cleanPrice(bond, yld, y_dc, COMP[comp_name], FREQS[yfreq], settle)
            accrued = ql.BondFunctions.accruedAmount(bond, settle)
            dirty = clean + accrued
            mod = ql.BondFunctions.duration(bond, yld, y_dc, COMP[comp_name], FREQS[yfreq], ql.Duration.Modified, settle)
            conv = ql.BondFunctions.convexity(bond, yld, y_dc, COMP[comp_name], FREQS[yfreq], settle)
            mkt_clean = clean + r.uniform(-3.0, 3.0)
            if mkt_clean + accrued <= 0.5:
                continue
            solved = ql.BondFunctions.bondYield(bond, ql.BondPrice(mkt_clean, ql.BondPrice.Clean), y_dc, COMP[comp_name],
                                                FREQS[yfreq], settle, 1.0e-14, 500, 0.05)
        except RuntimeError:
            continue
        case += 1
        rows.append([f"QL{case:04d}", "ZERO" if zero else "FIXED", code, freq if not zero else 0, cal_name, abdc, pbdc,
                     iso(issue), iso(maturity), iso(first) if first else "", ex_days, repr(coupon), comp_name, yfreq,
                     iso(settle), repr(yld * 100), repr(clean), repr(dirty), repr(accrued), repr(mod), repr(conv),
                     repr(mkt_clean), repr(solved * 100)])
    with open(out, "w", newline="\n", encoding="utf-8") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["case", "coupon_type", "day_count", "frequency", "calendar", "accrual_bdc", "payment_bdc",
                    "issue_date", "maturity_date", "first_coupon_date", "ex_coupon_days", "coupon_pct",
                    "yield_compounding", "yield_frequency", "settlement_date", "yield_pct", "ql_clean", "ql_dirty",
                    "ql_accrued", "ql_modified_duration", "ql_convexity", "market_clean", "ql_yield_from_market_pct"])
        w.writerows(rows)
    return len(rows)


if __name__ == "__main__":
    out_dir = Path(sys.argv[1])
    out_dir.mkdir(parents=True, exist_ok=True)
    rnd = random.Random(SEED)
    n1 = daycount_cases(out_dir / "daycount_cases.csv", rnd)
    n2 = bond_cases(out_dir / "bond_cases.csv", rnd)
    print(f"QuantLib {ql.__version__}: {n1} day-count cases, {n2} bond cases")
