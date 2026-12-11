package ru.logimind;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;

class AnalyticsClientTest {
    @Test void sendsJsonViaHttpAndClassifiesServiceErrors() throws Exception {
        var received=new AtomicReference<String>();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/analyze",exchange->{
            received.set(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8));
            var body="{\"nodes\":[{}],\"transitions\":[],\"kpi\":[{}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(200,body.length);
            try (var response=exchange.getResponseBody()) { response.write(body); }
        });
        server.createContext("/api/v1/optimize",exchange->{ exchange.sendResponseHeaders(422,-1); exchange.close(); });
        server.start();
        try {
            var client=new AnalyticsClient("http://127.0.0.1:"+server.getAddress().getPort());
            assertThat(client.call("analyze",Map.of("events",java.util.List.of())).path("kpi").size()).isEqualTo(1);
            assertThat(received.get()).contains("\"events\":[]");
            assertThatThrownBy(()->client.call("optimize",Map.of())).isInstanceOf(AnalyticsClient.Failure.class)
                .hasMessageContaining("не принял");
        } finally { server.stop(0); }
    }
}
