package ru.logimind;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"logimind.demo=true","logimind.jwt-secret=integration-test-only-00000000001"})
@AutoConfigureMockMvc
@Testcontainers
class WorkflowIntegrationTest {
    @Container static final PostgreSQLContainer<?> DATABASE=new PostgreSQLContainer<>("postgres:16.11-bookworm");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url",DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username",DATABASE::getUsername);
        registry.add("spring.datasource.password",DATABASE::getPassword);
    }

    @Autowired MockMvc mvc;
    @Autowired Store store;
    @Autowired ObjectMapper json;
    @MockitoBean AnalyticsClient analytics;

    @Test void processWorkflowWithDatabaseRollbackAndRoleChecks() throws Exception {
        String analyst=token("analyst","AnalystDemo!2026");
        String admin=token("admin","AdminDemo!2026");
        String manager=token("manager","ManagerDemo!2026");
        mvc.perform(post("/api/v1/auth/login").contentType("application/json").content("{\"username\":\"analyst\",\"password\":\"wrong\"}"))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users").header("Authorization",analyst)).andExpect(status().isForbidden());

        long process=Store.number(store.one("SELECT id FROM processes ORDER BY id LIMIT 1"),"id");
        String header="order_id,activity,start_time,end_time,resource,cost\n";
        String correct="T01,PICKING,2026-12-01T09:00:00Z,2026-12-01T09:25:00Z,EMP02,5\n";
        mvc.perform(multipart("/api/v1/datasets/import").file(csv(header+correct+correct)).param("processId",String.valueOf(process))
            .header("Authorization",analyst)).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.error_count").value(1));
        assertThat(store.rows("SELECT id FROM datasets")).isEmpty();
        mvc.perform(multipart("/api/v1/datasets/import").file(csv(header+correct)).param("processId",String.valueOf(process))
            .header("Authorization",manager)).andExpect(status().isForbidden());
        long dataset=parse(mvc.perform(multipart("/api/v1/datasets/import").file(csv(header+correct)).param("processId",String.valueOf(process))
            .header("Authorization",analyst)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong();

        when(analytics.call(eq("analyze"),anyMap())).thenReturn(graph(false,true)).thenReturn(graph(false,false));
        long session=parse(mvc.perform(post("/api/v1/analyses").header("Authorization",analyst).contentType("application/json")
            .content("{\"dataset_id\":"+dataset+"}")).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("FAILED"))
            .andReturn().getResponse().getContentAsString()).path("id").asLong();
        assertThat(store.rows("SELECT id FROM process_models WHERE analysis_id=?",session)).isEmpty();
        mvc.perform(post("/api/v1/analyses/"+session+"/retry").header("Authorization",analyst))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        verify(analytics,times(2)).call(eq("analyze"),argThat(input -> input.get("events") instanceof java.util.List<?> events && events.size()==1));
        var actual=store.one("SELECT id FROM process_models WHERE analysis_id=? AND model_type='AS_IS'",session);
        long root=Store.number(actual,"id");

        when(analytics.call(eq("optimize"),anyMap())).thenReturn(graph(true,false));
        long first=optimize(analyst,session,1,root), second=optimize(analyst,session,2,root);
        assertThat(second).isNotEqualTo(first);
        mvc.perform(post("/api/v1/models/"+second+"/submit").header("Authorization",analyst)).andExpect(status().isOk());
        String review="{\"decision\":\"APPROVED\",\"comment\":\"Проверено\"}";
        mvc.perform(post("/api/v1/models/"+second+"/review").header("Authorization",analyst)
            .contentType("application/json").content(review)).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/models/"+second+"/review").header("Authorization",manager)
            .contentType("application/json").content(review)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        mvc.perform(post("/api/v1/models/"+second+"/review").header("Authorization",manager)
            .contentType("application/json").content(review)).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/audit").header("Authorization",admin)).andExpect(status().isOk());
        assertThat(store.rows("SELECT id FROM model_reviews WHERE model_id=?",second)).hasSize(1);
        mvc.perform(post("/api/v1/models/"+first+"/submit").header("Authorization",analyst)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/models/"+first+"/review").header("Authorization",manager).contentType("application/json")
            .content("{\"decision\":\"REJECTED\",\"comment\":\"Недостаточный эффект\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED"));
        long analystId=Store.number(store.one("SELECT id FROM users WHERE username='analyst'"),"id");
        mvc.perform(delete("/api/v1/users/"+analystId).header("Authorization",admin)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").header("Authorization",analyst)).andExpect(status().isUnauthorized());
    }

    private long optimize(String token,long session,int version,long parent) throws Exception {
        return parse(mvc.perform(post("/api/v1/analyses/"+session+"/optimize").header("Authorization",token)
            .contentType("application/json").content("{\"budget\":100}")).andExpect(status().isCreated())
            .andExpect(jsonPath("$.version").value(version)).andExpect(jsonPath("$.parent_model_id").value(parent))
            .andReturn().getResponse().getContentAsString()).path("id").asLong();
    }

    private JsonNode graph(boolean forecast,boolean invalid) throws Exception {
        var document=(com.fasterxml.jackson.databind.node.ObjectNode)parse("""
            {"nodes":[{"code":"PICKING","label":"Сборка","node_type":"ACTIVITY","frequency":1,"avg_duration":25,"avg_cost":5}],
             "transitions":[],"kpi":[{"metric_code":"orders","unit":"count","metric_value":1}],
             "bottlenecks":[],"recommendations":[],"variants":[],"resources":[],"observation_days":1}
            """);
        if (forecast) document.set("forecast",json.valueToTree(Map.of("applied",java.util.List.of())));
        if (invalid) document.withArray("kpi").addObject().put("metric_code","orders").put("unit","count").put("metric_value",1);
        return document;
    }

    private MockMultipartFile csv(String csv) {
        return new MockMultipartFile("file","control.csv","text/csv",csv.getBytes(StandardCharsets.UTF_8));
    }

    private JsonNode parse(String text) throws Exception { return json.readTree(text); }

    private String token(String username,String password) throws Exception {
        return "Bearer "+parse(mvc.perform(post("/api/v1/auth/login")
            .contentType("application/json").content(json.writeValueAsString(Map.of("username",username,"password",password))))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("token").asText();
    }
}
