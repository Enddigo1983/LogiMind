import csv
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from main import Analysis, Optimization, analyze, app, deviation, optimize

DEMO = Path(__file__).resolve().parents[2] / "demo-data"


def read_csv(name):
    with (DEMO / name).open(encoding="utf-8") as file:
        return list(csv.DictReader(file))


def control():
    return {
        "events": [dict(row, sequence_number=i + 1) for i, row in enumerate(read_csv("control.csv"))],
        "shifts": read_csv("control-shifts.csv"),
        "activities": [
            {"code": "STOCK_CHECK", "name": "Проверка", "normative_duration": 8},
            {"code": "PICKING", "name": "Сборка", "normative_duration": 22, "normative_cost": 7},
            {"code": "QUALITY_CHECK", "name": "Качество", "normative_duration": 9},
            {"code": "PACKAGING", "name": "Упаковка", "normative_waiting": 6},
        ],
        "rules": [{
            "id": 1, "problem_type": "REWORK", "activity_code": "PICKING",
            "name": "Сканирование", "description": "Сканировать позиции", "target_metric": "rework",
            "default_effect": .5, "estimated_cost": 10, "enabled": True,
        }],
    }


def metrics(result):
    return {row["metric_code"]: row["metric_value"] for row in result["kpi"]}


def recommendation(id_, target="rework", effect=.5, cost=10, priority=.9):
    return {"id": id_, "activity": "PICKING", "target_metric": target, "expected_effect": effect,
            "implementation_cost": cost, "priority": priority}


def test_control_routes_and_kpis():
    result = analyze(Analysis.model_validate(control()))
    values = metrics(result)
    assert values == pytest.approx({
        "orders": 2, "events": 8, "activities": 4, "avg_time": 92.5, "median_time": 92.5,
        "p95_time": 121.75, "avg_waiting": 26, "avg_active": 66.5,
        "avg_cost": 15.75, "total_cost": 31.5, "rework_rate": 50, "orders_per_day": 2,
        "utilization": 100 * 70 / 120,
    })
    path = result["variants"][0]["activities"]
    assert path == ["STOCK_CHECK", "PICKING", "PACKAGING"]
    edges = {(r["source"], r["target"]): r for r in result["transitions"]}
    assert edges[("@start", "STOCK_CHECK")]["frequency"] == 2
    assert edges[("STOCK_CHECK", "PICKING")]["avg_waiting"] == 6
    assert edges[("PACKAGING", "@end")]["frequency"] == 2
    assert edges[("QUALITY_CHECK", "PICKING")]["avg_waiting"] == 10


def test_problems_and_knowledge_base():
    result = analyze(Analysis.model_validate(control()))
    items = {(p["activity"], p["problem_type"]): p for p in result["bottlenecks"]}
    assert items["PICKING", "DURATION"]["actual_value"] == 30
    assert items["PICKING", "REWORK"]["score"] == pytest.approx((.4 * 8 / 22 + .2) / .7)
    assert items["PICKING", "REWORK"]["frequency"] == .5
    assert items["PACKAGING", "WAITING"]["deviation"] == 1
    assert result["recommendations"][0]["rule_id"] == 1
    assert deviation(3, 0) == 1
    assert deviation(0, 0) == 0


def test_utilization_union_and_absence():
    body = control()
    result = analyze(Analysis.model_validate(body))
    assert result["resources"] == [{
        "resource": "EMP02", "available_min": 120, "busy_min": 70, "utilization": 100 * 70 / 120,
        "shift_utilization": [100 * 70 / 120],
    }]
    body["parameters"] = {"utilization_threshold": 55}
    problem = next(p for p in analyze(Analysis.model_validate(body))["bottlenecks"] if p["problem_type"] == "UTILIZATION")
    assert problem["frequency"] == 1
    body["shifts"] = []
    assert metrics(analyze(Analysis.model_validate(body)))["utilization"] is None


def test_forecast_fractional_paths_and_budget():
    body = control() | {"budget": 1000, "recommendations": [recommendation(1)]}
    result = optimize(Optimization.model_validate(body))
    vals = metrics(result)
    assert vals["events"] == 7.5
    assert vals["avg_time"] == 85
    assert vals["total_cost"] == 29.5
    assert vals["rework_rate"] == 25
    assert vals["utilization"] is None
    assert result["forecast"]["applied"] == [{"id": 1, "effect": .5, "cost": 10}]
    assert next(row for row in result["nodes"] if row["code"] == "PICKING")["frequency"] == 2.5
    body["budget"] = 9
    baseline = optimize(Optimization.model_validate(body))
    assert baseline["forecast"]["applied"] == []
    assert metrics(baseline)["avg_time"] == 92.5


def test_conflicting_rules_and_disjoint_metrics():
    body = control() | {"budget": 1000, "recommendations": [
        recommendation(1, "duration", .4), recommendation(2, "duration", .25), recommendation(3, "cost", .4),
        recommendation(4, "rework", .5),
    ]}
    result = optimize(Optimization.model_validate(body))
    assert {row["id"] for row in result["forecast"]["applied"]} == {1, 3}
    assert metrics(result)["avg_time"] == 74.5
    assert metrics(result)["total_cost"] == pytest.approx(23.9)


def test_api_invalid_data_and_empty_log():
    client = TestClient(app)
    assert client.get("/health").json() == {"status": "ok"}
    body = control()
    body["events"][1]["start_time"] = "2026-12-01T09:05:00Z"
    assert client.post("/api/v1/analyze", json=body).status_code == 422
    body["events"] = []
    assert client.post("/api/v1/analyze", json=body).status_code == 422
    body = control()
    body["events"].append(body["events"][0])
    assert client.post("/api/v1/analyze", json=body).status_code == 422


def test_same_timestamp_uses_sequence():
    body = control()
    body["events"] = [
        {"order_id": "tie", "activity": code, "sequence_number": i, "resource": "EMP01",
         "start_time": "2026-12-01T09:00:00Z", "end_time": "2026-12-01T09:00:00Z", "cost": 0}
        for i, code in [(2, "PACKAGING"), (1, "PICKING")]
    ]
    assert analyze(Analysis.model_validate(body))["variants"][0]["activities"] == ["PICKING", "PACKAGING"]
