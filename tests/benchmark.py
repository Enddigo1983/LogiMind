"""Measure the live Compose workflow on reproducible synthetic input."""
import argparse
import json
import subprocess
import tempfile
import time
from pathlib import Path
from urllib.request import Request, urlopen

ROOT = Path(__file__).resolve().parents[1]


def measure(label, function):
    start = time.perf_counter()
    result = function()
    elapsed = time.perf_counter() - start
    print(f"{label}: {elapsed:.3f} с", flush=True)
    return result, elapsed


def run(url, count):
    request = Request(url + "/api/v1/auth/login",
                      json.dumps({"username": "analyst", "password": "AnalystDemo!2026"}).encode(),
                      {"Content-Type": "application/json"})
    with urlopen(request, timeout=90) as response:
        token = json.load(response)["token"]
    auth = {"Authorization": f"Bearer {token}"}

    def call(path, body=None):
        data = None if body is None else json.dumps(body).encode()
        with urlopen(Request(url + "/api/v1" + path, data=data,
                             headers=auth | {"Content-Type": "application/json"}), timeout=90) as result:
            return json.load(result)

    catalog, catalog_time = measure("Справочник процессов", lambda: call("/processes"))
    process = next(p["id"] for p in catalog["items"] if p["name"] == "Обработка заказов склада")
    with tempfile.TemporaryDirectory(prefix="logimind-benchmark-") as work:
        subprocess.run(["python3", str(ROOT / "demo-data/generate.py"), "--orders", str(count),
                        "--seed", "42", "--out", work], check=True)

        def ingest():
            return json.loads(subprocess.check_output([
                "curl", "-fsS", "--max-time", "90", "-H", "Authorization: " + auth["Authorization"],
                "-F", f"processId={process}", "-F", "synthetic=true", "-F", f"file=@{work}/events.csv",
                "-F", f"shifts=@{work}/shifts.csv", url + "/api/v1/datasets/import",
            ]))

        dataset, _ = measure("Импорт CSV и смен", ingest)
    assert dataset["orders"] == count, dataset
    print(f"Импортировано событий: {dataset['events']}", flush=True)
    session, analysis_time = measure("Сквозной расчёт AS-IS", lambda: call("/analyses", {"dataset_id": dataset["id"]}))
    assert session["status"] == "COMPLETED", session
    sid = session["id"]
    kpi, kpi_time = measure("KPI и SQL-срезы", lambda: call(f"/analyses/{sid}/kpi"))
    metrics = {row["metric_code"]: row["metric_value"] for row in kpi["items"]}
    assert metrics["orders"] == count
    assert abs(metrics["avg_cost"] - kpi["sql"]["costs"]["avg_cost"]) < 1e-8
    for sql_row, python_row in zip(kpi["sql"]["utilization"], kpi["statistics"]["resources"], strict=True):
        assert sql_row["resource"] == python_row["resource"]
        assert abs(sql_row["utilization"] - python_row["utilization"]) < 1e-8
    model, optimization_time = measure("Сквозной расчёт TO-BE", lambda: call(f"/analyses/{sid}/optimize", {"budget": 1000}))
    forecast = model["forecast"]["optimization"]
    assert forecast["implementation_cost"] <= 1000
    comparison, compare_time = measure("Сравнение моделей", lambda: call(f"/models/compare?asIs={kpi['model_id']}&toBe={model['id']}"))
    assert any((row["improvement"] or 0) > 0 for row in comparison["items"])
    print(f"Сеанс: {sid}; сценариев: {forecast['evaluated_scenarios']}; расходы: {forecast['implementation_cost']}", flush=True)
    assert max(catalog_time, kpi_time, compare_time) < 2, "Обычный API-запрос занял более 2 с"
    assert max(analysis_time, optimization_time) < 60, "Анализ занял более 60 с"


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", default="http://localhost:8080")
    parser.add_argument("--orders", type=int, choices=[100, 1000, 10000], default=10000)
    args = parser.parse_args()
    run(args.url.rstrip("/"), args.orders)
