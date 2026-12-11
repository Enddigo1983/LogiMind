package ru.logimind;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;

@Service
class AnalysisService {
    private final Store s;
    private final AnalyticalSql sql;
    private final AnalyticsClient client;
    private final TransactionTemplate tx;
    private static final org.slf4j.Logger LOG=LoggerFactory.getLogger(AnalysisService.class);

    AnalysisService(Store s,AnalyticalSql sql,AnalyticsClient client,TransactionTemplate tx) {
        this.s=s; this.sql=sql; this.client=client; this.tx=tx;
    }

    long start(long dataset,long actor,Map<String,Object> parameters) {
        long id=Objects.requireNonNull(tx.execute(status->{
            s.one("SELECT id FROM datasets WHERE id=? FOR UPDATE",dataset);
            long created=s.id("""
                INSERT INTO analysis_sessions(dataset_id,created_by,status,parameters) VALUES (?,?,'PENDING',?::jsonb)
                """,dataset,actor,s.stringify(parameters));
            s.audit(actor,"START","ANALYSIS",created,Map.of("dataset",dataset));
            return created;
        }));
        run(id,dataset,actor,parameters);
        return id;
    }

    void retry(long id,long actor) {
        var session=Objects.requireNonNull(tx.execute(status->{
            var locked=s.one("SELECT * FROM analysis_sessions WHERE id=? FOR UPDATE",id);
            if (!locked.get("status").equals("FAILED")) throw Store.conflict("Повтор доступен для сеансов со статусом «Ошибка»");
            s.db.update("UPDATE analysis_sessions SET status='PENDING',completed_at=NULL,error_message=NULL WHERE id=?",id);
            s.audit(actor,"RETRY","ANALYSIS",id,Map.of());
            return locked;
        }));
        var node=s.parse(session.get("parameters"));
        run(id,Store.number(session,"dataset_id"),actor,Map.of(
            "rework_threshold",node.path("rework_threshold").asDouble(),
            "utilization_threshold",node.path("utilization_threshold").asDouble()));
    }

    private void run(long id,long dataset,long actor,Map<String,Object> parameters) {
        s.db.update("UPDATE analysis_sessions SET status='RUNNING' WHERE id=? AND status='PENDING'",id);
        try {
            var result=client.call("analyze",payload(dataset,parameters,null));
            tx.executeWithoutResult(status->{
                var ids=saveModel(id,dataset,null,1,result);
                saveProblems(dataset,ids,result);
                s.db.update("""
                    UPDATE analysis_sessions SET status='COMPLETED',completed_at=now(),statistics=?::jsonb WHERE id=?
                    """,s.stringify(statistics(result)),id);
                s.audit(actor,"COMPLETE","ANALYSIS",id,Map.of("model",ids.model()));
            });
        } catch (RuntimeException ex) {
            LOG.error("Analysis {} failed",id,ex);
            var message=ex instanceof AnalyticsClient.Failure ? ex.getMessage() : "Не удалось рассчитать или сохранить анализ";
            tx.executeWithoutResult(status->{
                s.db.update("UPDATE analysis_sessions SET status='FAILED',completed_at=now(),error_message=? WHERE id=?",message,id);
                s.audit(actor,"FAIL","ANALYSIS",id,Map.of("reason",message));
            });
        }
    }

    long optimize(long id,long actor,BigDecimal budget,List<AnalysisApi.Override> overrides) {
        var analysis=s.one("SELECT dataset_id,parameters,status FROM analysis_sessions WHERE id=?",id);
        if (!analysis.get("status").equals("COMPLETED")) throw Store.conflict("Сначала завершите фактический анализ");
        long actual=actual(id), dataset=Store.number(analysis,"dataset_id");
        var changes=new HashMap<Long,AnalysisApi.Override>();
        for (var override:overrides) {
            if (changes.put(override.id(),override)!=null) throw Store.bad("Повторяющийся идентификатор рекомендации");
        }
        var candidates=new ArrayList<Map<String,Object>>();
        for (var row:sql.recommendations(actual)) {
            long key=Store.number(row,"id");
            var override=changes.remove(key);
            if (override!=null && !override.enabled()) continue;
            var candidate=new LinkedHashMap<String,Object>();
            for (var field:List.of("id","activity","resource","target_metric","expected_effect","implementation_cost","priority")) {
                candidate.put(field,row.get(field));
            }
            if (override!=null) {
                if (override.effect()!=null) candidate.put("expected_effect",override.effect());
                if (override.cost()!=null) candidate.put("implementation_cost",override.cost());
            }
            candidates.add(candidate);
        }
        if (!changes.isEmpty()) throw Store.bad("Рекомендация отсутствует в текущем сеансе");
        var request=payload(dataset,s.parse(analysis.get("parameters")),actual);
        request.put("budget",budget);
        request.put("recommendations",candidates);
        final JsonNode forecast;
        try {
            forecast=client.call("optimize",request);
        } catch (AnalyticsClient.Failure ex) {
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_GATEWAY,ex.getMessage());
        }
        return Objects.requireNonNull(tx.execute(status->{
            s.one("SELECT id FROM analysis_sessions WHERE id=? FOR UPDATE",id);
            int version=Objects.requireNonNull(s.db.queryForObject("""
                SELECT coalesce(max(version),0)+1 FROM process_models WHERE analysis_id=? AND model_type='TO_BE'
                """,Integer.class,id));
            var model=saveModel(id,dataset,actual,version,forecast);
            for (var applied:forecast.path("forecast").path("applied")) {
                s.db.update("""
                    INSERT INTO model_recommendations(model_id,recommendation_id,applied_effect,implementation_cost) VALUES (?,?,?,?)
                    """,model.model(),applied.path("id").asLong(),Store.decimal(applied,"effect"),Store.decimal(applied,"cost"));
            }
            s.audit(actor,"OPTIMIZE","MODEL",model.model(),Map.of("version",version,"budget",budget));
            return model.model();
        }));
    }

    long actual(long analysis) {
        return Store.number(s.one("SELECT id FROM process_models WHERE analysis_id=? AND model_type='AS_IS'",analysis),"id");
    }

    private Map<String,Object> payload(long dataset,Object parameters,Long actual) {
        var request=new LinkedHashMap<String,Object>();
        request.put("events",s.rows("""
            SELECT i.external_order_id AS order_id,a.code AS activity,r.code AS resource,e.sequence_number,
             to_char(e.start_time AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') AS start_time,
             to_char(e.end_time AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') AS end_time,e.cost
            FROM event_logs e JOIN process_instances i ON i.id=e.instance_id
            JOIN activities a ON a.id=e.activity_id JOIN resources r ON r.id=e.resource_id
            WHERE e.dataset_id=? ORDER BY i.id,e.sequence_number
            """,dataset));
        request.put("activities",actual==null?s.rows("""
            SELECT a.code,a.name,a.normative_duration,a.normative_waiting,a.normative_cost
            FROM activities a JOIN datasets d ON d.process_id=a.process_id WHERE d.id=? ORDER BY a.id
            """,dataset):s.rows("SELECT code,label AS name FROM model_nodes WHERE model_id=? AND node_type='ACTIVITY' ORDER BY id",actual));
        request.put("shifts",s.rows("""
            SELECT r.code AS resource,
             to_char(x.start_time AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') AS start_time,
             to_char(x.end_time AT TIME ZONE 'UTC','YYYY-MM-DD"T"HH24:MI:SS.US"Z"') AS end_time
            FROM resource_shifts x JOIN resources r ON r.id=x.resource_id WHERE x.dataset_id=? ORDER BY x.id
            """,dataset));
        request.put("parameters",parameters);
        request.put("rules",actual==null?s.rows("""
            SELECT id,problem_type,activity_code,name,description,target_metric,default_effect,estimated_cost,enabled
            FROM optimization_rules WHERE enabled ORDER BY id
            """):List.of());
        return request;
    }

    private Map<String,Long> dictionary(long dataset,String table) {
        var entries=new HashMap<String,Long>();
        s.rows("SELECT x.id,x.code FROM "+table+" x JOIN datasets d ON d.process_id=x.process_id WHERE d.id=?",dataset)
            .forEach(row->entries.put((String)row.get("code"),Store.number(row,"id")));
        return entries;
    }

    private record ModelIds(long model,Map<String,Long> nodes) {}

    private ModelIds saveModel(long analysis,long dataset,Long parent,int version,JsonNode result) {
        var extras=statistics(result);
        if (result.has("forecast")) extras.put("optimization",result.get("forecast"));
        long model=s.id("""
            INSERT INTO process_models(analysis_id,parent_model_id,model_type,version,status,forecast)
            VALUES (?,?,?,?,?,?::jsonb)
            """,analysis,parent,parent==null?"AS_IS":"TO_BE",version,parent==null?"OBSERVED":"DRAFT",s.stringify(extras));
        var activities=dictionary(dataset,"activities");
        var nodes=new HashMap<String,Long>();
        for (var node:result.path("nodes")) {
            String code=node.path("code").asText();
            long id=s.id("""
                INSERT INTO model_nodes(model_id,activity_id,code,label,node_type,frequency,avg_duration,avg_cost)
                VALUES (?,?,?,?,?,?,?,?)
                """,model,activities.get(code),code,node.path("label").asText(),node.path("node_type").asText(),
                Store.decimal(node,"frequency"),Store.decimal(node,"avg_duration"),Store.decimal(node,"avg_cost"));
            nodes.put(code,id);
        }
        for (var edge:result.path("transitions")) {
            s.db.update("""
                INSERT INTO model_transitions(model_id,source_node_id,target_node_id,frequency,avg_waiting) VALUES (?,?,?,?,?)
                """,model,nodes.get(edge.path("source").asText()),nodes.get(edge.path("target").asText()),
                Store.decimal(edge,"frequency"),Store.decimal(edge,"avg_waiting"));
        }
        for (var kpi:result.path("kpi")) {
            s.db.update("INSERT INTO kpi_results(model_id,metric_code,metric_value,unit) VALUES (?,?,?,?)",model,
                kpi.path("metric_code").asText(),Store.decimal(kpi,"metric_value"),kpi.path("unit").asText());
        }
        return new ModelIds(model,nodes);
    }

    private Map<String,Object> statistics(JsonNode result) {
        var values=new LinkedHashMap<String,Object>();
        for (var key:List.of("variants","resources","observation_days")) values.put(key,result.path(key));
        return values;
    }

    private void saveProblems(long dataset,ModelIds ids,JsonNode result) {
        var resources=dictionary(dataset,"resources");
        var problems=new ArrayList<Long>();
        for (var problem:result.path("bottlenecks")) {
            problems.add(s.id("""
                INSERT INTO bottlenecks(model_id,node_id,resource_id,problem_type,actual_value,threshold_value,deviation,frequency,
                    score,severity,description) VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """,ids.model(),ids.nodes().get(problem.path("activity").asText()),resources.get(problem.path("resource").asText()),
                problem.path("problem_type").asText(),Store.decimal(problem,"actual_value"),Store.decimal(problem,"threshold_value"),
                Store.decimal(problem,"deviation"),Store.decimal(problem,"frequency"),Store.decimal(problem,"score"),
                problem.path("severity").asText(),problem.path("description").asText()));
        }
        for (var suggestion:result.path("recommendations")) {
            s.db.update("""
                INSERT INTO recommendations(bottleneck_id,rule_id,expected_effect,implementation_cost,priority,description,target_metric)
                VALUES (?,?,?,?,?,?,?)
                """,problems.get(suggestion.path("problem_index").asInt()),suggestion.path("rule_id").asLong(),
                Store.decimal(suggestion,"expected_effect"),Store.decimal(suggestion,"implementation_cost"),
                Store.decimal(suggestion,"priority"),suggestion.path("description").asText(),suggestion.path("target_metric").asText());
        }
    }
}
