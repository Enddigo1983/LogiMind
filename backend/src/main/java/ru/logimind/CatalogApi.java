package ru.logimind;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
class CatalogApi {
    static final String ADMIN = "hasRole('ADMIN')";
    static final String CODE = "[A-Z][A-Z0-9_]{0,39}";
    private final Store s;
    private final PasswordEncoder passwords;

    CatalogApi(Store s, PasswordEncoder passwords) {
        this.s = s;
        this.passwords = passwords;
    }

    record ProcessForm(@NotBlank @Size(max=160) String name, @NotNull @Size(max=2000) String description) {}
    record ActivityForm(@NotNull @Pattern(regexp=CODE) String code, @NotBlank @Size(max=160) String name,
        @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal normative_duration,
        @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal normative_waiting,
        @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal normative_cost) {}
    record ResourceForm(@NotNull @Pattern(regexp=CODE) String code, @NotBlank @Size(max=160) String name,
        @NotBlank @Size(max=80) String resource_type, @NotNull @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal hourly_cost) {}
    record UserForm(@NotNull @Pattern(regexp="[a-zA-Z0-9._-]{3,80}") String username,
        @Size(min=10,max=72) String password, @NotBlank @Size(max=160) String full_name,
        @NotBlank @Email @Size(max=160) String email,
        @NotNull @Pattern(regexp="ADMIN|ANALYST|MANAGER") String role, boolean enabled) {}
    record RuleForm(@NotBlank @Size(max=180) String name, @NotBlank @Size(max=2000) String description,
        @NotNull @Pattern(regexp="DURATION|WAITING|REWORK|COST|UTILIZATION") String problem_type,
        @Pattern(regexp=CODE) String activity_code,
        @NotNull @DecimalMin("0") @DecimalMax("1") @Digits(integer=1,fraction=6) BigDecimal default_effect,
        @NotNull @PositiveOrZero @Digits(integer=10,fraction=4) BigDecimal estimated_cost, boolean enabled) {}

    @GetMapping("/processes")
    Map<String,Object> processes(@RequestParam(defaultValue="") String q, @RequestParam(required=false) String sort,
        @RequestParam(defaultValue="0") int page, @RequestParam(defaultValue="50") int size) {
        return s.page("p.*, (SELECT count(*) FROM datasets d WHERE d.process_id=p.id) AS dataset_count",
            "FROM processes p WHERE lower(p.name || ' ' || p.description) LIKE ? ESCAPE '!'",
            Store.order(sort, Map.of("name","p.name","created_at","p.created_at"), "p.id DESC"), page,size,Store.search(q));
    }

    @GetMapping("/processes/{id}")
    Map<String,Object> process(@PathVariable long id) {
        return s.one("SELECT * FROM processes WHERE id=?", id);
    }

    @PostMapping("/processes") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> addProcess(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody ProcessForm form) {
        long actor = Security.actor(jwt);
        long id = s.id("INSERT INTO processes(name,description,created_by) VALUES (?,?,?)", form.name().strip(),form.description(),actor);
        s.audit(actor,"CREATE","PROCESS",id,Map.of());
        return process(id);
    }

    @PutMapping("/processes/{id}") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> updateProcess(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@Valid @RequestBody ProcessForm form) {
        changed(s.db.update("UPDATE processes SET name=?,description=? WHERE id=?",form.name().strip(),form.description(),id));
        s.audit(Security.actor(jwt),"UPDATE","PROCESS",id,Map.of());
        return process(id);
    }

    @DeleteMapping("/processes/{id}") @PreAuthorize(ADMIN) @Transactional
    void deleteProcess(@AuthenticationPrincipal Jwt jwt,@PathVariable long id) {
        delete(jwt,"PROCESS","DELETE FROM processes WHERE id=?",id);
    }

    @GetMapping("/processes/{id}/activities")
    Map<String,Object> activities(@PathVariable long id,@RequestParam(defaultValue="") String q,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,@RequestParam(required=false) String sort) {
        return dictionary("activities",id,q,page,size,sort);
    }

    @GetMapping("/processes/{id}/resources")
    Map<String,Object> resources(@PathVariable long id,@RequestParam(defaultValue="") String q,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,@RequestParam(required=false) String sort) {
        return dictionary("resources",id,q,page,size,sort);
    }

    private Map<String,Object> dictionary(String table,long process,String q,int page,int size,String sort) {
        process(process);
        return s.page("*","FROM "+table+" WHERE process_id=? AND lower(code || ' ' || name) LIKE ? ESCAPE '!'",
            Store.order(sort,Map.of("code","code","name","name"),"id"),page,size,process,Store.search(q));
    }

    @PostMapping("/processes/{id}/activities") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> addActivity(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@Valid @RequestBody ActivityForm f) {
        process(id);
        long key = s.id("""
            INSERT INTO activities(process_id,code,name,normative_duration,normative_waiting,normative_cost) VALUES (?,?,?,?,?,?)
            """,id,f.code(),f.name().strip(),f.normative_duration(),f.normative_waiting(),f.normative_cost());
        s.audit(Security.actor(jwt),"CREATE","ACTIVITY",key,Map.of("process",id));
        return s.one("SELECT * FROM activities WHERE id=?",key);
    }

    @PutMapping("/processes/{id}/activities/{key}") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> updateActivity(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@PathVariable long key,@Valid @RequestBody ActivityForm f) {
        var existing=s.one("SELECT code FROM activities WHERE process_id=? AND id=? FOR UPDATE",id,key);
        if (!existing.get("code").equals(f.code()) && !s.rows("SELECT 1 FROM event_logs WHERE activity_id=? LIMIT 1",key).isEmpty()) {
            throw Store.conflict("Код операции уже используется в журнале");
        }
        changed(s.db.update("""
            UPDATE activities SET code=?,name=?,normative_duration=?,normative_waiting=?,normative_cost=? WHERE process_id=? AND id=?
            """,f.code(),f.name().strip(),f.normative_duration(),f.normative_waiting(),f.normative_cost(),id,key));
        s.audit(Security.actor(jwt),"UPDATE","ACTIVITY",key,Map.of("process",id));
        return s.one("SELECT * FROM activities WHERE id=?",key);
    }

    @DeleteMapping("/processes/{id}/activities/{key}") @PreAuthorize(ADMIN) @Transactional
    void deleteActivity(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@PathVariable long key) {
        changed(s.db.update("DELETE FROM activities WHERE process_id=? AND id=?",id,key));
        s.audit(Security.actor(jwt),"DELETE","ACTIVITY",key,Map.of("process",id));
    }

    @PostMapping("/processes/{id}/resources") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> addResource(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@Valid @RequestBody ResourceForm f) {
        process(id);
        long key = s.id("INSERT INTO resources(process_id,code,name,resource_type,hourly_cost) VALUES (?,?,?,?,?)",
            id,f.code(),f.name().strip(),f.resource_type(),f.hourly_cost());
        s.audit(Security.actor(jwt),"CREATE","RESOURCE",key,Map.of("process",id));
        return s.one("SELECT * FROM resources WHERE id=?",key);
    }

    @PutMapping("/processes/{id}/resources/{key}") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> updateResource(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@PathVariable long key,@Valid @RequestBody ResourceForm f) {
        var existing=s.one("SELECT code FROM resources WHERE process_id=? AND id=? FOR UPDATE",id,key);
        if (!existing.get("code").equals(f.code()) && !s.rows("""
            SELECT 1 FROM event_logs WHERE resource_id=? UNION ALL SELECT 1 FROM resource_shifts WHERE resource_id=? LIMIT 1
            """,key,key).isEmpty()) throw Store.conflict("Код ресурса уже используется в журнале или сменах");
        changed(s.db.update("""
            UPDATE resources SET code=?,name=?,resource_type=?,hourly_cost=? WHERE process_id=? AND id=?
            """,f.code(),f.name().strip(),f.resource_type(),f.hourly_cost(),id,key));
        s.audit(Security.actor(jwt),"UPDATE","RESOURCE",key,Map.of("process",id));
        return s.one("SELECT * FROM resources WHERE id=?",key);
    }

    @DeleteMapping("/processes/{id}/resources/{key}") @PreAuthorize(ADMIN) @Transactional
    void deleteResource(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@PathVariable long key) {
        changed(s.db.update("DELETE FROM resources WHERE process_id=? AND id=?",id,key));
        s.audit(Security.actor(jwt),"DELETE","RESOURCE",key,Map.of("process",id));
    }

    @GetMapping("/users") @PreAuthorize(ADMIN)
    Map<String,Object> users(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="50") int size,@RequestParam(required=false) String sort) {
        return s.page("u.id,u.username,u.full_name,u.email,u.enabled,u.created_at,r.name AS role",
            "FROM users u JOIN roles r ON r.id=u.role_id WHERE lower(u.username || ' ' || u.full_name || ' ' || u.email) LIKE ? ESCAPE '!'",
            Store.order(sort,Map.of("username","u.username","role","r.name","created_at","u.created_at"),"u.id"),
            page,size,Store.search(q));
    }

    @PostMapping("/users") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> addUser(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody UserForm f) {
        long id=s.id("""
            INSERT INTO users(role_id,username,password_hash,full_name,email,enabled)
            VALUES ((SELECT id FROM roles WHERE name=?),?,?,?,?,?)
            """,f.role(),f.username(),password(f.password()),f.full_name(),f.email(),f.enabled());
        s.audit(Security.actor(jwt),"CREATE","USER",id,Map.of("role",f.role()));
        return user(id);
    }

    @PutMapping("/users/{id}") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> updateUser(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@Valid @RequestBody UserForm f) {
        if (Security.actor(jwt)==id && (!f.enabled() || !f.role().equals("ADMIN"))) {
            throw Store.bad("Нельзя заблокировать или сменить роль текущего администратора");
        }
        changed(s.db.update("""
            UPDATE users SET role_id=(SELECT id FROM roles WHERE name=?),username=?,password_hash=coalesce(?,password_hash),
                full_name=?,email=?,enabled=? WHERE id=?
            """,f.role(),f.username(),f.password()==null?null:password(f.password()),f.full_name(),f.email(),f.enabled(),id));
        s.audit(Security.actor(jwt),"UPDATE","USER",id,Map.of("role",f.role(),"enabled",f.enabled()));
        return user(id);
    }

    @DeleteMapping("/users/{id}") @PreAuthorize(ADMIN) @Transactional
    void deleteUser(@AuthenticationPrincipal Jwt jwt,@PathVariable long id) {
        if (Security.actor(jwt)==id) throw Store.bad("Нельзя заблокировать текущего администратора");
        changed(s.db.update("UPDATE users SET enabled=false WHERE id=?",id));
        s.audit(Security.actor(jwt),"BLOCK","USER",id,Map.of());
    }

    private String password(String raw) {
        if (raw==null || raw.isBlank() || raw.getBytes(StandardCharsets.UTF_8).length>72 || raw.length()<10) {
            throw Store.bad("Пароль должен содержать не менее 10 символов и не более 72 байт");
        }
        return passwords.encode(raw);
    }

    private Map<String,Object> user(long id) {
        return s.one("""
            SELECT u.id,u.username,u.full_name,u.email,u.enabled,r.name AS role FROM users u JOIN roles r ON r.id=u.role_id WHERE u.id=?
            """,id);
    }

    @GetMapping("/optimization-rules") @PreAuthorize(ADMIN)
    Map<String,Object> rules(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="50") int size,@RequestParam(required=false) String sort) {
        return s.page("*","FROM optimization_rules WHERE lower(name || ' ' || problem_type) LIKE ? ESCAPE '!'",
            Store.order(sort,Map.of("name","name","estimated_cost","estimated_cost"),"id"),page,size,Store.search(q));
    }

    @PostMapping("/optimization-rules") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> addRule(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody RuleForm f) {
        long id=s.id("""
            INSERT INTO optimization_rules(name,description,problem_type,activity_code,target_metric,default_effect,estimated_cost,enabled)
            VALUES (?,?,?,?,?,?,?,?)
            """,f.name(),f.description(),f.problem_type(),f.activity_code(),target(f),f.default_effect(),f.estimated_cost(),f.enabled());
        s.audit(Security.actor(jwt),"CREATE","RULE",id,Map.of());
        return s.one("SELECT * FROM optimization_rules WHERE id=?",id);
    }

    @PutMapping("/optimization-rules/{id}") @PreAuthorize(ADMIN) @Transactional
    Map<String,Object> updateRule(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@Valid @RequestBody RuleForm f) {
        changed(s.db.update("""
            UPDATE optimization_rules SET name=?,description=?,problem_type=?,activity_code=?,target_metric=?,
                default_effect=?,estimated_cost=?,enabled=? WHERE id=?
            """,f.name(),f.description(),f.problem_type(),f.activity_code(),target(f),f.default_effect(),f.estimated_cost(),f.enabled(),id));
        s.audit(Security.actor(jwt),"UPDATE","RULE",id,Map.of());
        return s.one("SELECT * FROM optimization_rules WHERE id=?",id);
    }

    @DeleteMapping("/optimization-rules/{id}") @PreAuthorize(ADMIN) @Transactional
    void deleteRule(@AuthenticationPrincipal Jwt jwt,@PathVariable long id) {
        changed(s.db.update("UPDATE optimization_rules SET enabled=false WHERE id=?",id));
        s.audit(Security.actor(jwt),"DISABLE","RULE",id,Map.of());
    }

    private String target(RuleForm f) {
        if (f.problem_type().equals("UTILIZATION")) {
            if (f.activity_code()!=null) throw Store.bad("Правило загрузки применяется к ресурсу целиком");
            return "resource_waiting";
        }
        return f.problem_type().toLowerCase(java.util.Locale.ROOT);
    }

    @GetMapping("/audit") @PreAuthorize(ADMIN)
    Map<String,Object> audit(@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="50") int size,@RequestParam(required=false) String sort) {
        var result=s.page("a.*,u.username","FROM audit_logs a LEFT JOIN users u ON u.id=a.user_id "
            +"WHERE lower(a.action || ' ' || a.entity_type || ' ' || coalesce(u.username,'')) LIKE ? ESCAPE '!'",
            Store.order(sort,Map.of("created_at","a.created_at","action","a.action"),"a.id DESC"),page,size,Store.search(q));
        @SuppressWarnings("unchecked") var rows=(java.util.List<Map<String,Object>>)result.get("items");
        rows.forEach(row->row.put("details",s.parse(row.get("details"))));
        return result;
    }

    private void delete(Jwt jwt,String type,String sql,long id) {
        changed(s.db.update(sql,id));
        s.audit(Security.actor(jwt),"DELETE",type,id,Map.of());
    }

    static void changed(int count) {
        if (count==0) throw Store.missing("Запись не найдена");
    }
}
