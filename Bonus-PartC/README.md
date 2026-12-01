# Bonus-PartC field trials

The original field-trial tools and results cover `pmu-pal3-crowded`, `camera-blocked`, `added-delay`, `limited-bandwidth`, and `lossy-network`. See [aggregate.csv](field-trials/aggregate.csv) for the combined results and [field-trials](field-trials/) for raw CSVs and run summaries. Hardware serial numbers and local IP addresses in the recorded notes have been redacted.

The 12 `pmu-pal3-crowded` runs used the Pixel relay's frame counter and device-wide Wi-Fi receive counters. Those runs have no laptop JPEG timing or color-analysis measurements. Blank aggregate columns indicate unavailable measurements.

## Run an experiment

Use Python 3.10+ and a compatible WebSocket relay that serves JPEG frames at `/view`. The runner measures the earlier JPEG stream path. The current Android mirror and scrcpy path use a different display flow.

From the `Bonus-PartC` directory:

```sh
python -m pip install -e .
scene-colors-trial --url ws://RELAY_IP:8080/view --scenario pmu-pal3-crowded --run 13 --duration 60 --output new-trials
python scripts/summarize_trials.py --input new-trials --output new-trials/aggregate.csv
```

`scripts/direct_relay.py` can also receive glasses JPEGs at `/ingest` and relay them to a trial client at `/view`. Run experiments on a private local network. Run folders are unique to each scenario and run number.
