package ru.logimind;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.*;

@RestController
@RequestMapping("/api/v1")
class AnalysisApi {
    private final Store s;
    private final AnalysisService service;
    private final AnalyticalSql sql;

    AnalysisApi(Store s,AnalysisService service,AnalyticalSql sql) {
        this.s=s; this.service=service; this.sql=sql;
    }

    record Start(@Positive long dataset_id,@DecimalMin("0") @DecimalMax("100") BigDecimal rework_threshold,
        @DecimalMin("0") @DecimalMax("100") BigDecimal utilization_threshold) {}
    record Override(@Positive long id,@DecimalMin("0") @DecimalMax("1") @Digits(integer=1,fraction=6) BigDecimal effect,
        @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal cost,boolean enabled) {}
    record Optimize(@NotNull @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal budget,
        @Size(max=2000) List<@NotNull @Valid Override> recommendations) {}
    record Review(@NotNull @Pattern(regexp="APPROVED|REJECTED") String decision,@NotBlank @Size(max=2000) String comment) {}

    @GetMapping("/analyses")
    Map<String,Object> analyses(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String status,
        @RequestParam(required=false) Long datasetId,@RequestParam(required=false) String sort,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        long dataset=datasetId==null?0:datasetId;
        var result=s.page("a.id,a.dataset_id,a.status,a.created_at,a.completed_at,a.error_message,d.file_name,d.source_type,p.name AS process_name",
            """
            FROM analysis_sessions a JOIN datasets d ON d.id=a.dataset_id JOIN processes p ON p.id=d.process_id
            WHERE (?=0 OR a.dataset_id=?) AND (?='' OR a.status=?)
            AND lower(d.file_name || ' ' || p.name) LIKE ? ESCAPE '!'
            """,Store.order(sort,Map.of("created_at","a.created_at","status","a.status"),"a.id DESC"),page,size,
            dataset,dataset,status,status,Store.search(q));
        return result;
    }

    @GetMapping("/analyses/{id}")
    Map<String,Object> analysis(@PathVariable long id) {
        var row=s.one("""
            SELECT a.*,d.file_name,d.source_type,d.process_id,p.name AS process_name,u.full_name AS author,
                (SELECT count(*) FROM process_instances i WHERE i.dataset_id=d.id) AS orders
            FROM analysis_sessions a JOIN datasets d ON d.id=a.dataset_id JOIN processes p ON p.id=d.process_id
            JOIN users u ON u.id=a.created_by WHERE a.id=?
            """,id);
        row.put("parameters",s.parse(row.get("parameters")));
        row.put("statistics",s.parse(row.get("statistics")));
        return row;
    }

    @PostMapping("/analyses") @PreAuthorize(DatasetApi.ANALYST) @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> start(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody Start f) {
        return analysis(service.start(f.dataset_id(),Security.actor(jwt),Map.of(
            "rework_threshold",f.rework_threshold()==null?BigDecimal.TEN:f.rework_threshold(),
            "utilization_threshold",f.utilization_threshold()==null?BigDecimal.valueOf(85):f.utilization_threshold())));
    }

    @PostMapping("/analyses/{id}/retry") @PreAuthorize(DatasetApi.ANALYST)
    Map<String,Object> retry(@AuthenticationPrincipal Jwt jwt,@PathVariable long id) {
        service.retry(id,Security.actor(jwt));
        return analysis(id);
    }

    @GetMapping("/analyses/{id}/kpi")
    Map<String,Object> kpi(@PathVariable long id) {
        long model=service.actual(id);
        var row=analysis(id);
        return Map.of("model_id",model,"items",metrics(model),"statistics",row.get("statistics"),
            "sql",sql.dataset(Store.number(row,"dataset_id")));
    }

    @GetMapping("/analyses/{id}/bottlenecks")
    List<Map<String,Object>> bottlenecks(@PathVariable long id) {
        return problems(service.actual(id));
    }

    List<Map<String,Object>> problems(long model) {
        return s.rows("""
            SELECT b.*,n.code AS activity,n.label AS activity_name,r.code AS resource,r.name AS resource_name
            FROM bottlenecks b LEFT JOIN model_nodes n ON n.id=b.node_id LEFT JOIN resources r ON r.id=b.resource_id
            WHERE b.model_id=? ORDER BY b.score DESC,b.deviation DESC,b.id
            """,model);
    }

    @GetMapping("/analyses/{id}/recommendations")
    List<Map<String,Object>> recommendations(@PathVariable long id) {
        return sql.recommendations(service.actual(id));
    }

    @GetMapping("/analyses/{id}/models")
    List<Map<String,Object>> models(@PathVariable long id) {
        analysis(id);
        return s.rows("""
            SELECT id,analysis_id,parent_model_id,model_type,version,status,created_at
            FROM process_models WHERE analysis_id=? ORDER BY model_type,version DESC
            """,id);
    }

    @GetMapping("/models")
    Map<String,Object> allModels(@RequestParam(defaultValue="") String status,
        @RequestParam(defaultValue="") String q,@RequestParam(required=false) String sort,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        return s.page("m.id,m.analysis_id,m.parent_model_id,m.model_type,m.version,m.status,m.created_at,d.file_name,p.name AS process_name",
            """
            FROM process_models m JOIN analysis_sessions a ON a.id=m.analysis_id JOIN datasets d ON d.id=a.dataset_id
            JOIN processes p ON p.id=d.process_id WHERE (?='' OR m.status=?)
            AND lower(d.file_name || ' ' || p.name || ' ' || m.model_type) LIKE ? ESCAPE '!'
            """,Store.order(sort,Map.of("created_at","m.created_at","status","m.status","version","m.version"),"m.id DESC"),
            page,size,status,status,Store.search(q));
    }

    @PostMapping("/analyses/{id}/optimize") @PreAuthorize(DatasetApi.ANALYST) @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> optimize(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@Valid @RequestBody Optimize f) {
        return model(service.optimize(id,Security.actor(jwt),f.budget(),f.recommendations()==null?List.of():f.recommendations()));
    }

    @GetMapping("/models/{id}")
    Map<String,Object> model(@PathVariable long id) {
        var row=s.one("SELECT * FROM process_models WHERE id=?",id);
        row.put("forecast",s.parse(row.get("forecast")));
        row.put("reviews",s.rows("""
            SELECT r.decision,r.comment,r.reviewed_at,u.full_name AS reviewer FROM model_reviews r
            JOIN users u ON u.id=r.reviewer_id WHERE r.model_id=? ORDER BY r.reviewed_at
            """,id));
        return row;
    }

    @GetMapping("/models/{id}/graph")
    Map<String,Object> graph(@PathVariable long id) {
        return Map.of("model",model(id),"kpi",metrics(id),
            "nodes",s.rows("""
                SELECT n.*, EXISTS (SELECT 1 FROM bottlenecks b WHERE b.node_id=n.id) AS bottleneck
                FROM model_nodes n WHERE n.model_id=? ORDER BY n.id
                """,id),
            "transitions",s.rows("""
                SELECT t.id,a.code AS source,b.code AS target,t.frequency,t.avg_waiting
                FROM model_transitions t JOIN model_nodes a ON a.id=t.source_node_id
                JOIN model_nodes b ON b.id=t.target_node_id WHERE t.model_id=? ORDER BY t.id
                """,id));
    }

    List<Map<String,Object>> metrics(long id) {
        return s.rows("SELECT metric_code,metric_value,unit FROM kpi_results WHERE model_id=? ORDER BY id",id);
    }

    @GetMapping("/models/compare")
    Map<String,Object> compare(@RequestParam long asIs,@RequestParam long toBe) {
        var target=model(toBe);
        if (!Objects.equals(target.get("parent_model_id"),asIs)) throw Store.bad("Выберите исходную модель этого сценария");
        return Map.of("as_is",model(asIs),"to_be",target,"items",sql.comparison(asIs,toBe),"applied",applied(toBe));
    }

    List<Map<String,Object>> applied(long model) {
        return s.rows("""
            SELECT r.id,r.description,m.applied_effect,m.implementation_cost,n.label AS activity_name,x.name AS resource_name
            FROM model_recommendations m JOIN recommendations r ON r.id=m.recommendation_id
            JOIN bottlenecks b ON b.id=r.bottleneck_id
            LEFT JOIN model_nodes n ON n.id=b.node_id LEFT JOIN resources x ON x.id=b.resource_id
            WHERE m.model_id=? ORDER BY r.priority DESC,r.id
            """,model);
    }

    @PostMapping("/models/{id}/submit") @PreAuthorize(DatasetApi.ANALYST) @Transactional
    Map<String,Object> submit(@AuthenticationPrincipal Jwt jwt,@PathVariable long id) {
        if (s.db.update("UPDATE process_models SET status='SUBMITTED' WHERE id=? AND model_type='TO_BE' AND status='DRAFT'",id)==0) {
            model(id);
            throw Store.conflict("На согласование отправляется только черновик TO-BE");
        }
        s.audit(Security.actor(jwt),"SUBMIT","MODEL",id,Map.of());
        return model(id);
    }

    @PostMapping("/models/{id}/review") @PreAuthorize("hasRole('MANAGER')") @Transactional
    Map<String,Object> review(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@Valid @RequestBody Review f) {
        if (s.db.update("UPDATE process_models SET status=? WHERE id=? AND model_type='TO_BE' AND status='SUBMITTED'",f.decision(),id)==0) {
            model(id);
            throw Store.conflict("Решение доступно только для модели на согласовании");
        }
        long reviewer=Security.actor(jwt);
        s.db.update("INSERT INTO model_reviews(model_id,reviewer_id,decision,comment) VALUES (?,?,?,?)",id,reviewer,f.decision(),f.comment().strip());
        s.audit(reviewer,"REVIEW","MODEL",id,Map.of("decision",f.decision()));
        return model(id);
    }
}
