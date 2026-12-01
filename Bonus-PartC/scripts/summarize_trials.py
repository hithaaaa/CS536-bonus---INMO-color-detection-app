# Bonus-PartC
"""Aggregate Part C field-trial summary files without changing raw logs."""

import argparse
import csv
import json
from pathlib import Path


COLUMNS = ["scenario", "run", "duration_s", "received_fps", "throughput_kbps", "stall_count",
           "analysis_success_rate_percent", "interarrival_p95_ms", "jitter_p95_ms",
           "receiver_processing_p95_ms", "color_analysis_p95_ms", "palette_change_p95_rgb"]


def value(summary, section, key):
    item = summary.get(section, {})
    return item.get(key) if isinstance(item, dict) else None


def main():
    parser = argparse.ArgumentParser(description="Combine Part C trial summaries into a comparison CSV.")
    parser.add_argument("--input", type=Path, default=Path("field-trials"))
    parser.add_argument("--output", type=Path, default=Path("field-trials/aggregate.csv"))
    args = parser.parse_args()
    summaries = []
    for path in sorted(args.input.glob("*/run-*/summary.json")):
        try:
            summaries.append(json.loads(path.read_text(encoding="utf-8")))
        except json.JSONDecodeError as error:
            raise SystemExit(f"Invalid summary file {path}: {error}")
    if not summaries:
        raise SystemExit(f"No summary.json files found below {args.input}")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("w", newline="", encoding="utf-8") as file:
        writer = csv.DictWriter(file, fieldnames=COLUMNS)
        writer.writeheader()
        for summary in summaries:
            writer.writerow({
                "scenario": summary["scenario"], "run": summary["run"], "duration_s": summary["duration_s"],
                "received_fps": summary["received_fps"], "throughput_kbps": summary["throughput_kbps"],
                "stall_count": summary["stall_count"], "analysis_success_rate_percent": summary["analysis_success_rate_percent"],
                "interarrival_p95_ms": value(summary, "interarrival_ms", "p95"),
                "jitter_p95_ms": value(summary, "jitter_ms", "p95"),
                "receiver_processing_p95_ms": value(summary, "receiver_processing_ms", "p95"),
                "color_analysis_p95_ms": value(summary, "color_analysis_ms", "p95"),
                "palette_change_p95_rgb": value(summary, "palette_change_rgb", "p95"),
            })
    print(f"Wrote {len(summaries)} trial rows to {args.output}")


if __name__ == "__main__":
    main()
