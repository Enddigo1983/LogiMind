package ru.logimind;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.*;

import java.time.Duration;
import java.util.Map;

@Component
class AnalyticsClient {
    private final RestClient client;

    AnalyticsClient(@Value("${logimind.analytics-url}") String url) {
        var factory=new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(4));
        factory.setReadTimeout(Duration.ofSeconds(60));
        client=RestClient.builder().baseUrl(url).requestFactory(factory).build();
    }

    JsonNode call(String endpoint,Map<String,Object> request) {
        try {
            var result=client.post().uri("/api/v1/"+endpoint).body(request).retrieve().body(JsonNode.class);
            if (result==null || !result.path("nodes").isArray() || result.path("nodes").isEmpty()
                || !result.path("transitions").isArray() || !result.path("kpi").isArray() || result.path("kpi").isEmpty()) {
                throw new Failure("Сервис аналитики вернул неполные данные");
            }
            return result;
        } catch (ResourceAccessException ex) {
            throw new Failure("Сервис аналитики недоступен или истекло время ожидания. Повторите запуск");
        } catch (RestClientResponseException ex) {
            throw new Failure(ex.getStatusCode().value()==422
                ? "Сервис аналитики не принял журнал или параметры" : "Сервис аналитики завершил запрос с ошибкой");
        } catch (RestClientException ex) {
            throw new Failure("Не удалось получить ответ сервиса аналитики");
        }
    }

    static class Failure extends RuntimeException {
        Failure(String message) { super(message); }
    }
}
