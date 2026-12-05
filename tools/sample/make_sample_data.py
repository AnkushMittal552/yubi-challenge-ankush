"""Regenerates data/sample/termsheets.csv and data/sample/trades.csv.

Usage: python tools/sample/make_sample_data.py data/sample
Pure standard library, fixed seed: output is byte-for-byte reproducible. All issuers are fictional.
"""
import csv
import io
import math
import random
import sys
from datetime import date, timedelta
from pathlib import Path

FIELDS = ["id", "preset", "currency", "face", "coupon_type", "coupon_pct", "frequency", "issue_date", "maturity_date",
          "first_coupon_date", "day_count", "accrual_bdc", "payment_bdc", "redemption_bdc", "calendar", "eom",
          "ex_coupon_days", "settlement_lag", "yield_compounding", "yield_frequency", "yield_day_count",
          "redemption_pct", "steps", "amortization", "calls", "puts", "float_index", "float_spread_bps",
          "current_fixing_pct"]

VALID = [
    dict(id="SOV-718-2033", preset="IN_GSEC", face="100", coupon_pct="7.18", issue_date="2023-08-14", maturity_date="2033-08-14"),
    dict(id="SOV-710-2029", preset="IN_GSEC", face="100", coupon_pct="7.10", issue_date="2022-04-18", maturity_date="2029-04-18"),
    dict(id="SOV-726-2042", preset="IN_GSEC", face="100", coupon_pct="7.26", issue_date="2022-07-14",
         maturity_date="2042-08-22", first_coupon_date="2023-02-22"),
    dict(id="TB-182D-MAR27", preset="IN_TBILL", face="100", coupon_type="ZERO", issue_date="2026-09-10", maturity_date="2027-03-11"),
    dict(id="ORION-NCD-875-2029", preset="IN_CORP_NCD", face="100000", coupon_pct="8.75", issue_date="2024-03-15",
         maturity_date="2029-03-15", calls="2027-03-15:100|2028-03-15:100"),
    dict(id="KESTREL-NCD-STEP-2030", preset="IN_CORP_NCD", face="100000", coupon_type="STEP", coupon_pct="8.25",
         issue_date="2025-06-30", maturity_date="2030-06-30", steps="2026-06-30:8.75|2028-06-30:9.25"),
    dict(id="ARCADIA-NCD-AMORT-2029", preset="IN_CORP_NCD", face="100000", coupon_pct="9.10", issue_date="2024-09-30",
         maturity_date="2029-09-30", amortization="2027-09-30:25|2028-09-30:25"),
    dict(id="VEGA-NCD-915-2027", preset="IN_CORP_NCD", face="100000", coupon_pct="9.15", issue_date="2023-12-15", maturity_date="2027-12-15"),
    dict(id="LYRA-NCD-PUT-2032", preset="IN_CORP_NCD", face="100000", coupon_pct="8.40", issue_date="2025-05-20",
         maturity_date="2032-05-20", puts="2028-05-20:100"),
    dict(id="ZCB-CORP-2028", preset="IN_CORP_NCD", face="100000", coupon_type="ZERO", issue_date="2025-01-15", maturity_date="2028-01-15"),
    dict(id="FRB-SOV-2031", preset="IN_GSEC", face="100", coupon_type="FLOATING", frequency="2", issue_date="2024-10-30",
         maturity_date="2031-10-30", float_index="TBILL182", float_spread_bps="85", current_fixing_pct="5.60"),
    dict(id="UST-4.25-2034", preset="US_TREASURY", face="1000", coupon_pct="4.25", issue_date="2024-11-15", maturity_date="2034-11-15"),
    dict(id="EUR-CORP-3-2031", preset="EUR_CORP", face="1000", coupon_pct="3.00", issue_date="2024-02-20", maturity_date="2031-02-20"),
    dict(id="GILT-4.5-2035", preset="UK_GILT", face="100", coupon_pct="4.50", issue_date="2025-03-07", maturity_date="2035-03-07"),
    dict(id="CUSTOM-QTR-ACT360", preset="CUSTOM", currency="INR", face="1000", coupon_type="FIXED", coupon_pct="5.50", frequency="4",
         issue_date="2025-01-31", maturity_date="2030-01-31", day_count="ACT/360", accrual_bdc="MODIFIED_FOLLOWING",
         payment_bdc="MODIFIED_FOLLOWING", redemption_bdc="MODIFIED_FOLLOWING", calendar="WEEKENDS", eom="true",
         ex_coupon_days="0", settlement_lag="2", yield_compounding="COMPOUNDED", yield_frequency="4",
         yield_day_count="ACT/360", redemption_pct="100"),
]

BASE = dict(preset="IN_GSEC", face="100", coupon_pct="7.00", issue_date="2024-01-01", maturity_date="2030-01-01")
INVALID = [
    ("X-BAD-01", dict(issue_date="2030-01-01", maturity_date="2029-01-01")),      # maturity before issue
    ("X-BAD-02", dict(coupon_pct="150")),                                         # coupon out of range
    ("X-BAD-03", dict(preset="CUSTOM", frequency="2", day_count="ACT/999")),     # unknown day count
    ("X-BAD-04", dict(issue_date="2024-02-30")),                                  # impossible date
    ("X-BAD-05", dict(frequency="5")),                                            # invalid frequency
    ("X-BAD-06", dict(preset="IN_CORP_NCD", amortization="2026-01-01:60|2027-01-01:60")),  # repays 120%
    ("X-BAD-07", dict(preset="MARS_BOND")),                                       # unknown preset
    ("X-BAD-08", dict(face="-100")),                                              # negative face
    ("SOV-718-2033", dict(coupon_pct="7.18", issue_date="2023-08-14", maturity_date="2033-08-14")),  # duplicate id
    ("", {}),                                                                     # missing id
    ("X-BAD-11", dict(preset="IN_CORP_NCD", calls="2035-01-01:100")),             # call after maturity
    ("DROP TABLE bonds;--", {}),                                                  # hostile id
    ("X-BAD-13", dict(preset="IN_CORP_NCD", amortization="2027-03-17:10")),       # amortization off schedule
    ("X-BAD-14", dict(coupon_pct="=1+1")),                                        # formula injection
    ("X-BAD-16", dict(first_coupon_date="2031-01-01")),                           # first coupon after maturity
    ("X-BAD-17", dict(face="1e400")),                                             # absurd magnitude
]


def termsheets(out: Path) -> None:
    buf = io.StringIO()
    buf.write("# Sample term sheets. All issuers and identifiers are fictional. Generated by tools/sample/make_sample_data.py\n")
    buf.write("# Blank cells take the market preset's default (src/main/resources/presets.properties).\n")
    buf.write("# Rows X-BAD-*, the duplicate, the blank id and the hostile id are invalid on purpose: each must be rejected with a code.\n")
    w = csv.DictWriter(buf, fieldnames=FIELDS, lineterminator="\n", extrasaction="raise")
    w.writeheader()
    for row in VALID:
        w.writerow({f: row.get(f, "") for f in FIELDS})
    for bad_id, over in INVALID:
        row = dict(BASE)
        row.update(over)
        row["id"] = bad_id
        w.writerow({f: row.get(f, "") for f in FIELDS})
    text = buf.getvalue()
    # one row with more cells than the header (must be rejected, not silently truncated)
    text += "X-BAD-15,IN_GSEC,100,FIXED,7.00,,2024-01-01,2030-01-01" + "," * 20 + ",EXTRA,CELLS\n"
    out.write_text(text, encoding="utf-8", newline="\n")


def trades(out: Path) -> None:
    """Secondary-market prints from a known impact law (so the fit can be checked against the truth)."""
    rnd = random.Random(20261206)
    sov = ["SOV-718-2033", "SOV-710-2029", "SOV-726-2042", "TB-182D-MAR27", "UST-4.25-2034", "GILT-4.5-2035"]
    crd = ["ORION-NCD-875-2029", "KESTREL-NCD-STEP-2030", "ARCADIA-NCD-AMORT-2029", "VEGA-NCD-915-2027",
           "LYRA-NCD-PUT-2032", "ZCB-CORP-2028", "EUR-CORP-3-2031"]
    truth = {"SOVEREIGN": (0.8, 0.45, sov), "CREDIT": (3.5, 0.65, crd)}
    rows = []
    start = date(2026, 6, 1)
    n = 0
    for seg, (lam, beta, ids) in truth.items():
        for i in range(260):
            bond = rnd.choice(ids)
            size = math.exp(math.log(0.5) + rnd.random() * (math.log(100) - math.log(0.5)))
            impact = lam * size ** beta * math.exp(rnd.gauss(0, 0.35))
            if rnd.random() < 0.03:
                impact = -abs(impact) * 0.2  # occasional through-mid print (noise), dropped by the fit
            mid = (6.4 if seg == "SOVEREIGN" else 8.6) + rnd.random() * 0.6
            side = rnd.choice(["CLIENT_BUY", "CLIENT_SELL"])
            ty = mid + impact / 100 if side == "CLIENT_SELL" else mid - impact / 100
            d = start + timedelta(days=int(i * 180 / 260))
            n += 1
            rows.append([f"T{n:05d}", bond, d.isoformat(), side, f"{size:.2f}", f"{ty:.6f}", f"{mid:.6f}"])
    rows.sort(key=lambda r: (r[2], r[0]))
    buf = io.StringIO()
    buf.write("# Synthetic secondary-market trades (fictional). True law: impact_bps = lambda * size_cr^beta * exp(N(0,0.35^2)).\n")
    buf.write("# SOVEREIGN lambda=0.8 beta=0.45 ; CREDIT lambda=3.5 beta=0.65. ~3% through-mid prints are noise.\n")
    w = csv.writer(buf, lineterminator="\n")
    w.writerow(["trade_id", "bond_id", "trade_date", "side", "size_cr", "trade_yield_pct", "mid_yield_pct"])
    w.writerows(rows)
    out.write_text(buf.getvalue(), encoding="utf-8", newline="\n")


if __name__ == "__main__":
    d = Path(sys.argv[1])
    termsheets(d / "termsheets.csv")
    trades(d / "trades.csv")
    print("wrote", d / "termsheets.csv", "and", d / "trades.csv")
