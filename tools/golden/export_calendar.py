"""Exports QuantLib's India (NSE) holiday calendar to the plain-text format BondStream loads.

Usage:  python tools/golden/export_calendar.py src/main/resources/calendars/IN_NSE.txt
Requires QuantLib==1.44 (see requirements.txt). Run once; the output file is committed.
QuantLib is BSD-licensed; the holiday data is attributed in the file header.
"""
import sys

import QuantLib as ql

FIRST_YEAR, LAST_YEAR = 2000, 2080


def main(out_path: str) -> None:
    cal = ql.India()
    hols = ql.Calendar.holidayList(cal, ql.Date(1, 1, FIRST_YEAR), ql.Date(31, 12, LAST_YEAR), False)
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        f.write("# India - National Stock Exchange holidays (weekends handled separately)\n")
        f.write(f"# Exported from QuantLib {ql.__version__} ql.India() for {FIRST_YEAR}-{LAST_YEAR}.\n")
        f.write("# QuantLib only lists ad-hoc holidays for years it knows; later years carry fixed-date holidays.\n")
        f.write("# Edit or replace this file to update the calendar; no recompilation needed.\n")
        f.write("weekend=SAT,SUN\n")
        for d in hols:
            f.write(f"{d.year():04d}-{d.month():02d}-{d.dayOfMonth():02d}\n")
    print(f"wrote {len(hols)} holidays to {out_path}")


if __name__ == "__main__":
    main(sys.argv[1])
