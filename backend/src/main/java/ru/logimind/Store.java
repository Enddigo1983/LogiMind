package ru.logimind;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.*;

@Component
class Store {
    final JdbcTemplate db;
    final ObjectMapper json;

    Store(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    List<Map<String, Object>> rows(String sql, Object... args) {
        return db.queryForList(sql, args);
    }

    Map<String, Object> one(String sql, Object... args) {
        return rows(sql, args).stream().findFirst().orElseThrow(() -> missing("Запись не найдена"));
    }

    long id(String sql, Object... args) {
        return Objects.requireNonNull(db.queryForObject(sql + " RETURNING id", Long.class, args));
    }

    void audit(long actor, String action, String entity, Long id, Object details) {
        db.update("INSERT INTO audit_logs(user_id,action,entity_type,entity_id,details) VALUES (?,?,?,?,?::jsonb)",
            actor, action, entity, id, stringify(details));
    }

    String stringify(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    JsonNode parse(Object value) {
        if (value == null) return json.nullNode();
        try {
            return json.readTree(value.toString());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    Map<String, Object> page(String select, String from, String order, int page, int size, Object... args) {
        if (page < 0 || size < 1 || size > 200) throw bad("Размер страницы должен быть от 1 до 200");
        var params = new ArrayList<>(Arrays.asList(args));
        params.add(size);
        params.add((long) page * size);
        return Map.of("items", rows("SELECT " + select + " " + from + " ORDER BY " + order + " LIMIT ? OFFSET ?", params.toArray()),
            "total", Objects.requireNonNull(db.queryForObject("SELECT count(*) " + from, Long.class, args)),
            "page", page, "size", size);
    }

    static String order(String sort, Map<String, String> fields, String fallback) {
        if (sort == null || sort.isBlank()) return fallback;
        var parts = sort.split(",", -1);
        var field = fields.get(parts[0]);
        if (field == null || parts.length > 2 || (parts.length == 2 && !Set.of("asc", "desc").contains(parts[1]))) {
            throw bad("Недопустимая сортировка");
        }
        return field + (parts.length == 2 && parts[1].equals("desc") ? " DESC" : " ASC") + ", " + fallback;
    }

    static String search(String q) {
        return "%" + q.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    static long number(Map<String, Object> row, String name) {
        return ((Number) row.get(name)).longValue();
    }

    static BigDecimal decimal(JsonNode row, String name) {
        var node = row.path(name);
        return node.isNumber() ? node.decimalValue() : null;
    }

    static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    static ResponseStatusException missing(String message) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, message);
    }

    static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
