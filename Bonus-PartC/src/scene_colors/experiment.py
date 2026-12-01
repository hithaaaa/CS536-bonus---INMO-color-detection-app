# Bonus-PartC
"""Part C field-trial logger for the INMO scene-color pipeline.

The relay protocol contains JPEG frames only, so it does not expose a glasses
capture timestamp.  This tool consequently measures receiver-side streaming
quality plus decode/analysis latency.  It deliberately labels these values
accurately rather than claiming an unsupported end-to-end camera latency.
"""

import argparse
import asyncio
import csv
import json
import math
import statistics
import sys
import time
from collections import deque
from pathlib import Path

from PIL import UnidentifiedImageError
import websockets

from .colors import decode_frame, extract_colors


FRAME_COLUMNS = [
    "event", "sequence", "received_at_epoch_ms", "frame_bytes",
    "interarrival_ms", "queue_delay_ms", "decode_ms", "analysis_ms",
    "processing_ms", "color_groups", "top_color_hex", "top_color_percent",
    "palette_change_rgb", "error",
]


def positive(value):
    number = float(value)
    if not math.isfinite(number) or number <= 0:
        raise argparse.ArgumentTypeError("must be a finite number greater than zero")
    return number


def percentile(values, value):
    if not values:
        return None
    values = sorted(values)
    index = (len(values) - 1) * value / 100
    low, high = math.floor(index), math.ceil(index)
    return values[low] if low == high else values[low] + (values[high] - values[low]) * (index - low)


def describe(values):
    if not values:
        return {"count": 0, "mean": None, "median": None, "p95": None, "max": None}
    return {
        "count": len(values), "mean": round(statistics.fmean(values), 3),
        "median": round(statistics.median(values), 3), "p95": round(percentile(values, 95), 3),
        "max": round(max(values), 3),
    }


class Trial:
    def __init__(self, args, run_dir):
        self.args, self.run_dir = args, run_dir
        self.file = (run_dir / "frames.csv").open("w", newline="", encoding="utf-8")
        self.writer = csv.DictWriter(self.file, fieldnames=FRAME_COLUMNS)
        self.writer.writeheader()
        self.started_monotonic = time.monotonic()
        self.started_epoch = time.time()
        self.last_arrival = None
        self.last_top_rgb = None
        self.received = self.valid = self.analyzed = self.invalid = self.queue_drops = 0
        self.bytes = self.stalls = self.connection_attempts = self.disconnects = 0
        self.interarrivals, self.decode_times, self.analysis_times = [], [], []
        self.processing_times, self.queue_delays, self.palette_changes = [], [], []
        self.stall_gaps = []

    def log(self, **row):
        self.writer.writerow({column: row.get(column, "") for column in FRAME_COLUMNS})
        self.file.flush()

    def receive(self, sequence, payload, arrived_mono, arrived_epoch):
        interarrival = ""
        if self.last_arrival is not None:
            gap = (arrived_mono - self.last_arrival) * 1000
            interarrival = round(gap, 3)
            self.interarrivals.append(gap)
            if gap >= self.args.stall_threshold * 1000:
                self.stalls += 1
                self.stall_gaps.append(gap)
        self.last_arrival = arrived_mono
        self.received += 1
        self.bytes += len(payload)
        return interarrival

    def close(self, completed):
        elapsed = time.monotonic() - self.started_monotonic
        jitter = [abs(second - first) for first, second in zip(self.interarrivals, self.interarrivals[1:])]
        summary = {
            "schema_version": 1, "scenario": self.args.scenario, "run": self.args.run,
            "url": self.args.url, "network_notes": self.args.network_notes,
            "started_at_epoch_s": round(self.started_epoch, 3),
            "duration_s": round(elapsed, 3), "completed_requested_duration": completed,
            "received_frames": self.received, "valid_jpeg_frames": self.valid,
            "analyzed_frames": self.analyzed, "invalid_frames": self.invalid,
            "analysis_queue_drops": self.queue_drops, "bytes_received": self.bytes,
            "throughput_kbps": round(self.bytes * 8 / max(elapsed, 0.001) / 1000, 3),
            "received_fps": round(self.received / max(elapsed, 0.001), 3),
            "analyzed_fps": round(self.analyzed / max(elapsed, 0.001), 3),
            "valid_jpeg_rate_percent": round(100 * self.valid / max(self.received, 1), 3),
            "analysis_success_rate_percent": round(100 * self.analyzed / max(self.received, 1), 3),
            "stall_threshold_s": self.args.stall_threshold, "stall_count": self.stalls,
            "stall_gaps_ms": describe(self.stall_gaps), "interarrival_ms": describe(self.interarrivals),
            "jitter_ms": describe(jitter), "queue_delay_ms": describe(self.queue_delays),
            "jpeg_decode_ms": describe(self.decode_times), "color_analysis_ms": describe(self.analysis_times),
            "receiver_processing_ms": describe(self.processing_times),
            "palette_change_rgb": describe(self.palette_changes),
            "connection_attempts": self.connection_attempts, "disconnects": self.disconnects,
            "notes": [
                "Latency metrics are laptop receiver-side decode/analysis timings.",
                "The JPEG-only relay protocol has no glasses capture timestamp, so true camera-to-laptop latency is not reported.",
                "Use a visible clock/flash test or add sender timestamps before making an end-to-end latency claim.",
            ],
        }
        (self.run_dir / "summary.json").write_text(json.dumps(summary, indent=2) + "\n", encoding="utf-8")
        lines = [f"{key}: {value}" for key, value in summary.items() if key not in {"notes", "url"}]
        lines.extend(["", *summary["notes"]])
        (self.run_dir / "summary.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")
        self.file.close()
        return summary


def make_parser():
    parser = argparse.ArgumentParser(description="Run one timestamped Part C streaming/color field trial.")
    parser.add_argument("--url", required=True, help="Phone relay URL, e.g. ws://PHONE_IP:8080/view")
    parser.add_argument("--scenario", required=True, help="Scenario label, e.g. home-near-router")
    parser.add_argument("--run", required=True, help="Run identifier, e.g. 01")
    parser.add_argument("--output", type=Path, default=Path("field-trials"), help="Directory for raw logs")
    parser.add_argument("--duration", type=positive, default=60, help="Requested run length in seconds (default: 60)")
    parser.add_argument("--network-notes", default="", help="Record network/shaping settings, e.g. '5 Mbps, 100 ms delay'")
    parser.add_argument("--bits", type=int, choices=range(1, 9), default=4)
    parser.add_argument("--max-width", type=int, help="Optional analysis sampling width")
    parser.add_argument("--stall-threshold", type=positive, default=1, help="No-frame gap counted as a stall (default: 1 second)")
    parser.add_argument("--queue-size", type=int, default=32, help="Maximum waiting frames before a logged analysis drop")
    return parser


async def run_trial(args):
    if not args.url.startswith(("ws://", "wss://")):
        raise ValueError("--url must begin with ws:// or wss://")
    if args.queue_size < 1:
        raise ValueError("--queue-size must be at least 1")
    safe_scenario = "".join(character if character.isalnum() or character in "-_" else "_" for character in args.scenario)
    safe_run = "".join(character if character.isalnum() or character in "-_" else "_" for character in args.run)
    run_dir = args.output / safe_scenario / f"run-{safe_run}"
    if run_dir.exists():
        raise ValueError(f"Refusing to overwrite existing run: {run_dir}")
    run_dir.mkdir(parents=True)
    trial = Trial(args, run_dir)
    queue = asyncio.Queue(maxsize=args.queue_size)
    stop = asyncio.Event()

    async def receiver(socket):
        sequence = 0
        async for message in socket:
            if not isinstance(message, bytes):
                continue
            sequence += 1
            arrived_mono, arrived_epoch = time.monotonic(), time.time()
            interarrival = trial.receive(sequence, message, arrived_mono, arrived_epoch)
            item = (sequence, message, arrived_mono, arrived_epoch, interarrival)
            try:
                queue.put_nowait(item)
            except asyncio.QueueFull:
                trial.queue_drops += 1
                trial.log(event="analysis_queue_drop", sequence=sequence,
                          received_at_epoch_ms=round(arrived_epoch * 1000, 3), frame_bytes=len(message),
                          interarrival_ms=interarrival, error="analysis queue full")

    async def analyzer():
        while not (stop.is_set() and queue.empty()):
            try:
                sequence, payload, arrived_mono, arrived_epoch, interarrival = await asyncio.wait_for(queue.get(), 0.2)
            except asyncio.TimeoutError:
                continue
            started = time.monotonic()
            queue_delay = (started - arrived_mono) * 1000
            try:
                decoded = await asyncio.to_thread(decode_frame, payload)
                after_decode = time.monotonic()
                result = await asyncio.to_thread(extract_colors, decoded, args.bits, args.max_width)
                finished = time.monotonic()
            except (ValueError, OSError, UnidentifiedImageError) as error:
                trial.invalid += 1
                trial.log(event="invalid_jpeg", sequence=sequence, received_at_epoch_ms=round(arrived_epoch * 1000, 3),
                          frame_bytes=len(payload), interarrival_ms=interarrival, queue_delay_ms=round(queue_delay, 3), error=str(error))
            else:
                decode_ms, analysis_ms = (after_decode - started) * 1000, (finished - after_decode) * 1000
                processing_ms = (finished - started) * 1000
                top = result["colors"][0]
                rgb_change = ""
                if trial.last_top_rgb is not None:
                    rgb_change = math.dist(trial.last_top_rgb, top["rgb"])
                    trial.palette_changes.append(rgb_change)
                trial.last_top_rgb = top["rgb"]
                trial.valid += 1
                trial.analyzed += 1
                trial.queue_delays.append(queue_delay)
                trial.decode_times.append(decode_ms)
                trial.analysis_times.append(analysis_ms)
                trial.processing_times.append(processing_ms)
                trial.log(event="analyzed", sequence=sequence, received_at_epoch_ms=round(arrived_epoch * 1000, 3),
                          frame_bytes=len(payload), interarrival_ms=interarrival, queue_delay_ms=round(queue_delay, 3),
                          decode_ms=round(decode_ms, 3), analysis_ms=round(analysis_ms, 3), processing_ms=round(processing_ms, 3),
                          color_groups=result["color_count"], top_color_hex=top["hex"], top_color_percent=round(top["percent"], 4),
                          palette_change_rgb="" if rgb_change == "" else round(rgb_change, 3))
            finally:
                queue.task_done()

    completed = False
    receiver_task = analyzer_task = None
    try:
        trial.connection_attempts += 1
        async with websockets.connect(args.url, max_size=16 * 1024 * 1024, max_queue=64, open_timeout=10,
                                      close_timeout=3, ping_interval=20, ping_timeout=20) as socket:
            print(f"Running {args.scenario} / run {args.run} for {args.duration:g}s", file=sys.stderr)
            receiver_task = asyncio.create_task(receiver(socket))
            analyzer_task = asyncio.create_task(analyzer())
            await asyncio.sleep(args.duration)
            completed = True
    except (OSError, asyncio.TimeoutError, websockets.exceptions.WebSocketException) as error:
        trial.disconnects += 1
        print(f"Connection ended: {error}", file=sys.stderr)
    finally:
        stop.set()
        if receiver_task:
            receiver_task.cancel()
            await asyncio.gather(receiver_task, return_exceptions=True)
        if analyzer_task:
            await analyzer_task
        summary = trial.close(completed)
    print(json.dumps(summary, indent=2))
    return 0 if completed else 2


def main():
    args = make_parser().parse_args()
    try:
        return asyncio.run(run_trial(args))
    except KeyboardInterrupt:
        print("Trial interrupted.", file=sys.stderr)
        return 130
    except ValueError as error:
        print(error, file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
