"""Generate reproducible synthetic event and shift CSVs."""
import argparse
import csv
import random
from datetime import datetime, timedelta, timezone
from pathlib import Path

HEADER = ["order_id", "activity", "start_time", "end_time", "resource", "cost"]
OPERATIONS = [
    ("RECEIVING", 4, 1.4, "EMP01"),
    ("STOCK_CHECK", 10, 2.8, "EMP01"),
    ("RESERVATION", 5, 1.7, "EMP01"),
    ("PICKING", 31, 8.6, "EMP02"),
    ("QUALITY_CHECK", 7, 2.4, "EMP03"),
    ("PACKAGING", 12, 4.3, "EMP04"),
    ("SHIPPING", 5, 2.2, "EMP05"),
]


def generate(count, seed, directory):
    rng = random.Random(seed)
    directory.mkdir(parents=True, exist_ok=True)
    epoch = datetime(2026, 12, 1, 8, tzinfo=timezone.utc)
    daily_count = 45
    with (directory / "events.csv").open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow(HEADER)
        for index in range(count):
            day, slot = divmod(index, daily_count)
            now = epoch + timedelta(days=day, minutes=slot * 8 + rng.randint(0, 5))
            path = list(OPERATIONS)
            if rng.random() < .27:
                path[5:5] = [OPERATIONS[3], OPERATIONS[4]]
            for position, (operation, normative, cost, resource) in enumerate(path):
                gap = 0 if position == 0 else rng.randint(0, 7)
                if operation == "PACKAGING":
                    gap += rng.randint(10, 33)
                if operation == "PICKING":
                    gap += rng.randint(2, 12)
                now += timedelta(minutes=gap)
                duration = max(1, round(rng.gauss(normative, normative / 4)))
                if operation == "PICKING" and rng.random() < .2:
                    duration += 19
                end = now + timedelta(minutes=duration)
                writer.writerow([f"LM-{index + 1:05d}", operation, now.isoformat(), end.isoformat(), resource,
                                 f"{cost * rng.uniform(.72, 1.42):.2f}"])
                now = end
    with (directory / "shifts.csv").open("w", encoding="utf-8", newline="") as file:
        writer = csv.writer(file, lineterminator="\n")
        writer.writerow(["resource", "start_time", "end_time"])
        for day in range((count + daily_count - 1) // daily_count):
            start = epoch + timedelta(days=day)
            for resource in sorted({operation[3] for operation in OPERATIONS}):
                writer.writerow([resource, start.isoformat(), (start + timedelta(hours=12)).isoformat()])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--orders", type=int, choices=[100, 1000, 10000], default=100)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--out", type=Path, default=Path("demo-data/generated"))
    args = parser.parse_args()
    generate(args.orders, args.seed, args.out)
