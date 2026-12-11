package ru.logimind;

import org.springframework.stereotype.Component;

import java.util.Map;

@Component
class AnalyticalSql {
    private final Store s;
    AnalyticalSql(Store s) { this.s=s; }

    Map<String,Object> dataset(long id) {
        var durations=s.rows("""
            SELECT a.code AS activity,a.name,count(*) AS frequency,
                avg(extract(epoch from e.end_time-e.start_time)/60) AS avg_duration
            FROM event_logs e JOIN activities a ON a.id=e.activity_id
            WHERE e.dataset_id=? GROUP BY a.id ORDER BY avg_duration DESC,a.code
            """,id);
        var costs=s.one("""
            SELECT avg(total) AS avg_cost,sum(total) AS total_cost FROM (
                SELECT i.id,sum(e.cost) AS total FROM process_instances i
                JOIN event_logs e ON e.instance_id=i.id WHERE i.dataset_id=? GROUP BY i.id
            ) costs
            """,id);
        var longest=s.rows("""
            SELECT i.external_order_id AS order_id,extract(epoch from max(e.end_time)-min(e.start_time))/60 AS duration
            FROM process_instances i JOIN event_logs e ON e.instance_id=i.id
            WHERE i.dataset_id=? GROUP BY i.id ORDER BY duration DESC, i.external_order_id LIMIT 20
            """,id);
        var waiting=s.rows("""
            WITH gaps AS (
                SELECT activity_id, extract(epoch from start_time-lag(end_time)
                    OVER (PARTITION BY instance_id ORDER BY sequence_number))/60 AS waiting
                FROM event_logs WHERE dataset_id=?
            )
            SELECT a.code AS activity,avg(coalesce(g.waiting,0)) AS avg_waiting,count(g.waiting) AS transitions
            FROM gaps g JOIN activities a ON a.id=g.activity_id GROUP BY a.code ORDER BY avg_waiting DESC,a.code
            """,id);
        var repeats=s.rows("""
            WITH repeated AS (
                SELECT e.instance_id,e.activity_id,count(*) AS occurrences FROM event_logs e
                WHERE e.dataset_id=? GROUP BY e.instance_id,e.activity_id HAVING count(*)>1
            )
            SELECT a.code AS activity,count(*) AS orders,sum(r.occurrences-1) AS repeated_events
            FROM repeated r JOIN activities a ON a.id=r.activity_id GROUP BY a.code ORDER BY orders DESC,a.code
            """,id);
        var utilization=s.rows("""
            WITH shifts AS (
                SELECT resource_id,range_agg(tstzrange(start_time,end_time,'[)')) AS span
                FROM resource_shifts WHERE dataset_id=? GROUP BY resource_id
            ), work AS (
                SELECT resource_id,range_agg(tstzrange(start_time,end_time,'[)')) AS span
                FROM event_logs WHERE dataset_id=? GROUP BY resource_id
            )
            SELECT r.code AS resource, available.minutes AS available_min,coalesce(busy.minutes,0) AS busy_min,
                100*coalesce(busy.minutes,0)/nullif(available.minutes,0) AS utilization
            FROM shifts s JOIN resources r ON r.id=s.resource_id LEFT JOIN work w USING (resource_id)
            CROSS JOIN LATERAL (
                SELECT sum(extract(epoch from upper(slot)-lower(slot))/60) AS minutes FROM unnest(s.span) AS slot
            ) available
            CROSS JOIN LATERAL (
                SELECT sum(extract(epoch from upper(slot)-lower(slot))/60) AS minutes FROM unnest(s.span*w.span) AS slot
            ) busy ORDER BY resource
            """,id,id);
        return Map.of("durations",durations,"costs",costs,"longest",longest,"waiting",waiting,
            "repeats",repeats,"utilization",utilization);
    }

    java.util.List<Map<String,Object>> comparison(long actual,long target) {
        return s.rows("""
            SELECT a.metric_code,a.unit,a.metric_value AS as_is,b.metric_value AS to_be,
                b.metric_value-a.metric_value AS absolute_change,
                100*(b.metric_value-a.metric_value)/nullif(a.metric_value,0) AS relative_change,
                CASE WHEN a.metric_code IN ('avg_time','median_time','p95_time','avg_waiting','avg_active','avg_cost','total_cost','rework_rate')
                 THEN 100*(a.metric_value-b.metric_value)/nullif(a.metric_value,0) END AS improvement
            FROM kpi_results a JOIN kpi_results b ON b.metric_code=a.metric_code
            WHERE a.model_id=? AND b.model_id=? ORDER BY a.id
            """,actual,target);
    }

    java.util.List<Map<String,Object>> recommendations(long model) {
        return s.rows("""
            SELECT r.id,r.rule_id,r.expected_effect,r.implementation_cost,r.priority,r.description,r.target_metric,
                n.code AS activity,n.label AS activity_name,x.code AS resource,x.name AS resource_name,b.problem_type
            FROM recommendations r JOIN bottlenecks b ON b.id=r.bottleneck_id
            LEFT JOIN model_nodes n ON n.id=b.node_id LEFT JOIN resources x ON x.id=b.resource_id
            WHERE b.model_id=? ORDER BY r.priority DESC,r.implementation_cost,r.id
            """,model);
    }
}
