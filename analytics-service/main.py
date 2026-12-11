from collections import Counter, defaultdict
from itertools import combinations
from typing import Annotated, Literal

import networkx as nx
import numpy as np
import pandas as pd
from fastapi import FastAPI, HTTPException
from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, model_validator

app = FastAPI(title="LogiMind Analytics", version="1.0.0")
Nonnegative = Annotated[float, Field(ge=0, allow_inf_nan=False)]
Fraction = Annotated[float, Field(ge=0, le=1, allow_inf_nan=False)]
Percent = Annotated[float, Field(ge=0, le=100, allow_inf_nan=False)]
Target = Literal["duration", "waiting", "cost", "rework", "resource_waiting"]


class Input(BaseModel):
    model_config = ConfigDict(extra="forbid")


class Interval(Input):
    start_time: AwareDatetime
    end_time: AwareDatetime

    @model_validator(mode="after")
    def ordered(self):
        if self.end_time < self.start_time:
            raise ValueError("end_time precedes start_time")
        return self


class Event(Interval):
    order_id: str = Field(min_length=1)
    activity: str = Field(min_length=1)
    resource: str = Field(min_length=1)
    cost: Nonnegative
    sequence_number: int = Field(gt=0)


class Shift(Interval):
    resource: str


class Activity(Input):
    code: str
    name: str
    normative_duration: Nonnegative | None = None
    normative_waiting: Nonnegative | None = None
    normative_cost: Nonnegative | None = None


class Rule(Input):
    id: int
    problem_type: str
    activity_code: str | None = None
    name: str
    description: str
    target_metric: Target
    default_effect: Fraction
    estimated_cost: Nonnegative
    enabled: bool


class Parameters(Input):
    rework_threshold: Percent = 10
    utilization_threshold: Percent = 85


class Analysis(Input):
    events: list[Event] = Field(min_length=1, max_length=200000)
    activities: list[Activity]
    shifts: list[Shift] = Field(default_factory=list)
    parameters: Parameters = Field(default_factory=Parameters)
    rules: list[Rule] = Field(default_factory=list)


class Recommendation(Input):
    id: int
    activity: str | None = None
    resource: str | None = None
    target_metric: Target
    expected_effect: Fraction
    implementation_cost: Nonnegative
    priority: Fraction

    @model_validator(mode="after")
    def scope(self):
        if self.target_metric == "resource_waiting":
            if not self.resource or self.activity is not None:
                raise ValueError("resource scope required")
        elif not self.activity or self.resource is not None:
            raise ValueError("activity scope required")
        return self


class Optimization(Analysis):
    budget: Nonnegative
    recommendations: list[Recommendation]


METRICS = {
    "orders": "count", "events": "count", "activities": "count",
    "avg_time": "min", "median_time": "min", "p95_time": "min",
    "avg_waiting": "min", "avg_active": "min", "avg_cost": "currency",
    "total_cost": "currency", "rework_rate": "%", "orders_per_day": "count/day",
    "utilization": "%",
}
START, END = "@start", "@end"


def prepare(data: Analysis):
    # Sequence numbers preserve the stable source order for identical timestamps.
    events = pd.DataFrame.from_records(e.model_dump() for e in data.events)
    for column in ("start_time", "end_time"):
        events[column] = pd.to_datetime(events[column], utc=True)
    events = events.sort_values(["order_id", "start_time", "sequence_number"], kind="stable")
    if events.duplicated(["order_id", "sequence_number"]).any() or events.duplicated(
        ["order_id", "activity", "resource", "start_time", "end_time", "cost"]
    ).any():
        raise ValueError("Идентичные события или порядковые номера")
    names = {a.code: a.name for a in data.activities}
    if set(events.activity) - names.keys() or START in names or END in names:
        raise ValueError("Операция отсутствует в справочнике или использует служебный код")
    previous = events.groupby("order_id", sort=False).end_time.shift()
    events["waiting"] = (events.start_time - previous).dt.total_seconds().fillna(0) / 60
    if (events.waiting < 0).any():
        raise ValueError("Перекрывающиеся операции одного заказа")
    events["duration"] = (events.end_time - events.start_time).dt.total_seconds() / 60
    events["repeat"] = events.duplicated(["order_id", "activity"])
    events = events.reset_index(drop=True)
    return events, names


def merge(intervals):
    merged = []
    for start, end in sorted(intervals):
        if merged and start <= merged[-1][1]:
            merged[-1] = (merged[-1][0], max(end, merged[-1][1]))
        else:
            merged.append((start, end))
    return merged


def utilization(events, shifts):
    availability = defaultdict(list)
    busy = defaultdict(list)
    for shift in shifts:
        if shift.end_time <= shift.start_time:
            raise ValueError("Рабочая смена должна иметь положительную продолжительность")
        availability[shift.resource].append((shift.start_time, shift.end_time))
    for row in events.itertuples():
        busy[row.resource].append((row.start_time, row.end_time))
    items = []
    for resource, schedule in sorted(availability.items()):
        planned = merge(schedule)
        worked = merge(busy[resource])
        available = sum((end - start).total_seconds() for start, end in planned)
        occupied_by_shift = [0.0] * len(planned)
        i = j = 0
        while i < len(planned) and j < len(worked):
            slot, work = planned[i], worked[j]
            occupied_by_shift[i] += max(0, (min(slot[1], work[1]) - max(slot[0], work[0])).total_seconds())
            if slot[1] < work[1]:
                i += 1
            else:
                j += 1
        occupied = sum(occupied_by_shift)
        items.append({"resource": resource, "available_min": available / 60,
                      "busy_min": occupied / 60, "utilization": 100 * occupied / available,
                      "shift_utilization": [
                          100 * seconds / (end - start).total_seconds()
                          for (start, end), seconds in zip(planned, occupied_by_shift, strict=True)
                      ]})
    return items


def route_samples(events, removals=None):
    for _, group in events.groupby("order_id", sort=False):
        rows = list(group.itertuples())
        if removals:
            matching = next((removals[row.Index] for row in rows if row.Index in removals), None)
            if matching:
                probability = matching[1]
                if probability < 1:
                    yield rows, 1 - probability
                yield [row for row in rows if row.Index not in matching[0]], probability
                continue
        yield rows, 1.0


def weighted_percentile(samples, fraction):
    if all(weight == 1 for _, weight in samples):
        return float(np.quantile([value for value, _ in samples], fraction))
    ordered = sorted(samples)
    weights = np.array([weight for _, weight in ordered])
    centers = (np.cumsum(weights) - weights / 2) / weights.sum()
    return float(np.interp(fraction, centers, [value for value, _ in ordered]))


def summarize(names, samples, usage, observed_days):
    graph = nx.DiGraph()
    variants = Counter()
    times = []
    totals = Counter()
    for rows, weight in samples:
        activity_codes = tuple(row.activity for row in rows)
        variants[activity_codes] += weight
        active = sum(row.duration for row in rows)
        waiting = sum(row.waiting for row in rows)
        totals.update({"orders": weight, "events": weight * len(rows), "waiting": weight * waiting,
                       "active": weight * active, "cost": weight * sum(row.cost for row in rows),
                       "reworked": weight * (len(set(activity_codes)) < len(rows))})
        times.append((active + waiting, weight))
        previous = START
        for code, duration, cost, gap in [(r.activity, r.duration, r.cost, r.waiting) for r in rows] + [(END, 0, 0, 0)]:
            if code not in graph:
                graph.add_node(code, frequency=0.0, duration=0.0, cost=0.0)
            node = graph.nodes[code]
            node["frequency"] += weight
            node["duration"] += weight * duration
            node["cost"] += weight * cost
            if not graph.has_edge(previous, code):
                graph.add_edge(previous, code, frequency=0.0, waiting=0.0)
            edge = graph[previous][code]
            edge["frequency"] += weight
            edge["waiting"] += weight * gap
            previous = code
    orders = totals["orders"]
    available = sum(r["available_min"] for r in usage)
    values = {
        "orders": orders, "events": totals["events"], "activities": len(graph) - 2,
        "avg_time": (totals["active"] + totals["waiting"]) / orders,
        "median_time": weighted_percentile(times, .5), "p95_time": weighted_percentile(times, .95),
        "avg_waiting": totals["waiting"] / orders, "avg_active": totals["active"] / orders,
        "avg_cost": totals["cost"] / orders, "total_cost": totals["cost"],
        "rework_rate": 100 * totals["reworked"] / orders, "orders_per_day": orders / observed_days,
        "utilization": 100 * sum(r["busy_min"] for r in usage) / available if available else None,
    }
    nodes = [{"code": START, "label": "Начало", "node_type": "START",
              "frequency": orders, "avg_duration": 0, "avg_cost": 0}]
    for code, stats in graph.nodes(data=True):
        if code == START:
            continue
        frequency = stats["frequency"]
        nodes.append({"code": code, "label": "Конец наблюдения" if code == END else names[code],
                      "node_type": "END" if code == END else "ACTIVITY", "frequency": frequency,
                      "avg_duration": stats["duration"] / frequency, "avg_cost": stats["cost"] / frequency})
    transitions = [{"source": a, "target": b, "frequency": edge["frequency"],
                    "avg_waiting": edge["waiting"] / edge["frequency"]} for a, b, edge in graph.edges(data=True)]
    return {"nodes": nodes, "transitions": transitions,
            "kpi": [{"metric_code": code, "metric_value": value, "unit": METRICS[code]} for code, value in values.items()],
            "variants": [{"activities": list(path), "frequency": frequency}
                         for path, frequency in sorted(variants.items(), key=lambda pair: (-pair[1], pair[0]))],
            "resources": usage, "observation_days": observed_days}


def deviation(actual, threshold):
    return min(1.0, max(0.0, (actual - threshold) / threshold)) if threshold else float(actual > 0)


def problems(events, activities, usage, parameters):
    def finding(kind, activity, resource, actual, threshold, frequency, score):
        labels = {"DURATION": "Длительность операции", "WAITING": "Ожидание перед операцией",
                  "REWORK": "Доля заказов с повтором операции", "COST": "Стоимость операции",
                  "UTILIZATION": "Загрузка ресурса в сменах"}
        return {"problem_type": kind, "activity": activity, "resource": resource,
                "actual_value": actual, "threshold_value": threshold, "frequency": frequency,
                "deviation": deviation(actual, threshold), "score": score,
                "severity": "HIGH" if score >= .7 else "MEDIUM" if score >= .4 else "LOW",
                "description": f"{labels[kind]}: {actual:.2f} при пороге {threshold:.2f}"}

    norms = {a.code: a for a in activities}
    result = []
    for code, group in events.groupby("activity", sort=True):
        norm = norms[code]
        orders = group.order_id.nunique()
        repeats = group.loc[group.repeat, "order_id"].nunique()
        metrics = [
            ("DURATION", group.duration, norm.normative_duration, .4),
            ("WAITING", group.waiting, norm.normative_waiting, .3),
            ("REWORK", pd.Series([100 * repeats / orders]), parameters.rework_threshold, .2),
            ("COST", group.cost, norm.normative_cost, .1),
        ]
        available = [(kind, series, limit, weight) for kind, series, limit, weight in metrics if limit is not None]
        score = sum(weight * deviation(float(series.mean()), limit) for _, series, limit, weight in available)
        score /= sum(weight for _, _, _, weight in available)
        for kind, series, limit, _ in available:
            actual = float(series.mean())
            if actual > limit:
                frequency = repeats / orders if kind == "REWORK" else float((series > limit).mean())
                result.append(finding(kind, code, None, actual, limit, frequency, min(1.0, score)))
    for row in usage:
        actual, threshold = row["utilization"], parameters.utilization_threshold
        if actual > threshold:
            shifts = row["shift_utilization"]
            frequency = sum(value > threshold for value in shifts) / len(shifts)
            result.append(finding("UTILIZATION", None, row["resource"], actual, threshold,
                                  frequency, deviation(actual, threshold)))
    return sorted(result, key=lambda row: (-row["score"], -row["deviation"], row["problem_type"]))


def analyze(data):
    events, names = prepare(data)
    days = (events.end_time.max().date() - events.start_time.min().date()).days + 1
    usage = utilization(events, data.shifts)
    result = summarize(names, route_samples(events), usage, days)
    result["bottlenecks"] = problems(events, data.activities, usage, data.parameters)
    result["recommendations"] = [
        {"problem_index": index, "rule_id": rule.id, "expected_effect": rule.default_effect,
         "implementation_cost": rule.estimated_cost, "priority": (problem["score"] + problem["deviation"]) / 2,
         "target_metric": rule.target_metric, "description": f"{rule.name}. {rule.description}"}
        for index, problem in enumerate(result["bottlenecks"])
        for rule in data.rules
        if rule.enabled and rule.problem_type == problem["problem_type"]
        and rule.activity_code in (None, problem["activity"])
    ]
    return result


def candidate(events, rule):
    target = rule.target_metric
    if target == "resource_waiting":
        indices = events.index[events.resource == rule.resource]
        target = "waiting"
    else:
        indices = events.index[events.activity == rule.activity]
    rows = events.loc[indices]
    if target == "rework":
        rows = rows[rows.repeat]
        minutes = (rows.duration + rows.waiting).sum()
        cost = rows.cost.sum()
    else:
        minutes = rows[target].sum() if target in {"waiting", "duration"} else 0
        cost = rows.cost.sum() if target == "cost" else 0
    return (rule, target, frozenset(rows.index), frozenset(rows.order_id) if target == "rework" else frozenset(),
            float(minutes) * rule.expected_effect, float(cost) * rule.expected_effect)


def incompatible(first, second):
    _, left, left_rows, left_orders, *_ = first
    _, right, right_rows, right_orders, *_ = second
    return bool(left_orders & right_orders) or (
        (left == right or "rework" in (left, right)) and bool(left_rows & right_rows)
    )


def optimize(data):
    events, names = prepare(data)
    days = (events.end_time.max().date() - events.start_time.min().date()).days + 1
    base_time = float((events.duration + events.waiting).sum())
    base_cost = float(events.cost.sum())
    candidates = [candidate(events, rule) for rule in sorted(
        data.recommendations, key=lambda r: (-r.priority, r.implementation_cost, r.id))[:12]]
    conflicts = {(i, j) for i, j in combinations(range(len(candidates)), 2)
                 if incompatible(candidates[i], candidates[j])}
    best_score, best_cost, best = 0.0, 0.0, ()
    evaluated = 1
    for size in range(1, len(candidates) + 1):
        for indices in combinations(range(len(candidates)), size):
            if any(pair in conflicts for pair in combinations(indices, 2)):
                continue
            selected = [candidates[i] for i in indices]
            cost = sum(c[0].implementation_cost for c in selected)
            if cost > data.budget + 1e-9:
                continue
            evaluated += 1
            time_gain = sum(c[4] for c in selected) / base_time if base_time else 0
            cost_gain = sum(c[5] for c in selected) / base_cost if base_cost else 0
            score = .6 * time_gain + .3 * cost_gain - .1 * (cost / data.budget if data.budget else 0)
            if score > best_score + 1e-12 or (best_score > 0 and abs(score - best_score) <= 1e-12 and cost < best_cost):
                best_score, best_cost, best = score, cost, selected
    removals = {}
    for rule, target, indices, _, *_ in best:
        selected_indices = sorted(indices)
        if target == "rework":
            for _, group in events.loc[selected_indices].groupby("order_id"):
                repeated = frozenset(group.index)
                for index in repeated:
                    removals[index] = (repeated, rule.expected_effect)
        else:
            events.loc[selected_indices, target] *= 1 - rule.expected_effect
    result = summarize(names, route_samples(events, removals), [], days)
    result["forecast"] = {
        "budget": data.budget, "implementation_cost": best_cost, "objective": best_score,
        "evaluated_scenarios": evaluated, "candidate_ids": [c[0].id for c in candidates],
        "candidates": [c[0].model_dump() for c in candidates],
        "applied": [{"id": c[0].id, "effect": c[0].expected_effect, "cost": c[0].implementation_cost}
                    for c in best],
        "assumptions": [
            "Прогноз основан на наблюдаемых последовательностях и заданных относительных эффектах.",
            "Снижение повторов меняет вес маршрута с циклом. Первое выполнение каждой операции сохраняется.",
            "Загрузка ресурсов в прогнозе недоступна без календарного перепланирования.",
        ],
    }
    return result


@app.get("/health")
def health():
    return {"status": "ok"}


@app.post("/api/v1/analyze")
def analyze_endpoint(data: Analysis):
    try:
        return analyze(data)
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from exc


@app.post("/api/v1/optimize")
def optimize_endpoint(data: Optimization):
    try:
        return optimize(data)
    except ValueError as exc:
        raise HTTPException(422, str(exc)) from exc
