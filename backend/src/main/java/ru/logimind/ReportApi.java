package ru.logimind;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.util.*;

@RestController
@RequestMapping("/api/v1/reports")
class ReportApi {
    private final AnalysisApi api;
    private final Store s;
    private final File font;

    private static final Map<String,String> LABELS=Map.ofEntries(
        Map.entry("orders","Заказы"),Map.entry("events","События"),Map.entry("activities","Уникальные операции"),
        Map.entry("avg_time","Среднее время заказа"),Map.entry("median_time","Медианное время заказа"),
        Map.entry("p95_time","95-й процентиль времени"),Map.entry("avg_waiting","Ожидание на заказ"),
        Map.entry("avg_active","Активное время на заказ"),Map.entry("avg_cost","Средняя стоимость заказа"),
        Map.entry("total_cost","Суммарная стоимость"),Map.entry("rework_rate","Заказы с повторной обработкой"),
        Map.entry("orders_per_day","Заказы за день наблюдения"),Map.entry("utilization","Загрузка в сменах"));

    ReportApi(AnalysisApi api,Store s,@Value("${logimind.pdf-font}") String font) {
        this.api=api; this.s=s; this.font=new File(font);
    }

    @GetMapping("/{id}/csv") @Transactional
    ResponseEntity<byte[]> csv(@AuthenticationPrincipal Jwt jwt,@PathVariable long id) throws IOException {
        var model=api.model(id);
        var text=new StringWriter();
        text.write('\ufeff');
        try (var csv=new CSVPrinter(text,CSVFormat.DEFAULT)) {
            csv.printRecord("metric_code","indicator","unit","as_is","to_be","absolute_change","relative_change_percent");
            if (model.get("parent_model_id") instanceof Long actual) {
                for (var row:items(api.compare(actual,id))) csv.printRecord(row.get("metric_code"),label(row),unit(row),
                    row.get("as_is"),row.get("to_be"),row.get("absolute_change"),row.get("relative_change"));
            } else {
                for (var row:api.metrics(id)) csv.printRecord(row.get("metric_code"),label(row),unit(row),row.get("metric_value"),null,null,null);
            }
        }
        s.audit(Security.actor(jwt),"EXPORT_CSV","MODEL",id,Map.of());
        return download(id,"csv",MediaType.parseMediaType("text/csv;charset=UTF-8"),text.toString().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/{id}/pdf") @Transactional
    ResponseEntity<byte[]> pdf(@AuthenticationPrincipal Jwt jwt,@PathVariable long id) throws IOException {
        var model=api.model(id);
        var analysis=api.analysis(Store.number(model,"analysis_id"));
        var actual=model.get("parent_model_id") instanceof Long parent ? parent : id;
        var status=Map.of("OBSERVED","Наблюдаемая","DRAFT","Черновик","SUBMITTED","На согласовании",
            "APPROVED","Утверждена","REJECTED","Отклонена");
        var parameters=(JsonNode)analysis.get("parameters");
        var metadata=(JsonNode)model.get("forecast");
        var out=new ByteArrayOutputStream();
        try (var document=new PDDocument()) {
            var pdf=new Writer(document,PDType0Font.load(document,font));
            pdf.line("LogiMind · Аналитический отчёт",19);
            pdf.line("Процесс: "+analysis.get("process_name"));
            pdf.line("Набор: "+analysis.get("file_name")+" · "+(analysis.get("source_type").equals("DEMO")?"синтетические данные":"импорт CSV"));
            pdf.line("Сеанс № "+analysis.get("id")+" · "+utc(analysis.get("created_at")));
            pdf.line("Порог повторов: "+parameters.path("rework_threshold").asText()+" %, загрузки: "+parameters.path("utilization_threshold").asText()+" %");
            pdf.line("Статус модели "+((String)model.get("model_type")).replace('_','-')+" v"+model.get("version")+": "+status.get(model.get("status")));
            for (var review:castRows(model.get("reviews"))) pdf.line(review.get("reviewer")+" · "+utc(review.get("reviewed_at"))+": "+review.get("comment"));
            pdf.heading("Показатели AS-IS");
            for (var row:api.metrics(actual)) pdf.line(label(row)+": "+number(row.get("metric_value"))+" "+unit(row));
            pdf.heading("Выявленные узкие места");
            var problems=api.problems(actual);
            if (problems.isEmpty()) pdf.line("Отклонений выше заданных порогов нет.");
            for (var row:problems) pdf.line(scope(row)+" · "+row.get("description"));
            pdf.heading("Рекомендации");
            var recommendations=api.recommendations(Store.number(analysis,"id"));
            if (recommendations.isEmpty()) pdf.line("Для этого анализа рекомендации отсутствуют.");
            for (var row:recommendations) pdf.line(scope(row)+" · "+row.get("description")+" · "+number(row.get("implementation_cost")));
            if (actual!=id) {
                var comparison=api.compare(actual,id);
                var forecast=metadata.path("optimization");
                pdf.heading("Сравнительная таблица AS-IS / TO-BE");
                pdf.comparisonHeader();
                for (var row:items(comparison)) pdf.comparison(row);
                pdf.line("Стоимость внедрения: "+forecast.path("implementation_cost").decimalValue().toPlainString()
                    +" · бюджет: "+forecast.path("budget").decimalValue().toPlainString());
                pdf.line("Целевая функция: "+number(forecast.path("objective").decimalValue())
                    +" · сценариев проверено: "+forecast.path("evaluated_scenarios").asInt());
                pdf.heading("Применённые рекомендации");
                var applied=castRows(comparison.get("applied"));
                if (applied.isEmpty()) pdf.line("Выбран исходный сценарий без изменений.");
                for (var row:applied) pdf.line(scope(row)+" · "+row.get("description")+" · эффект "
                    +number(((BigDecimal)row.get("applied_effect")).movePointRight(2))+" %");
                pdf.heading("Допущения прогнозирования");
                for (var assumption:forecast.path("assumptions")) pdf.line(assumption.asText());
            }
            pdf.close();
            document.save(out);
        }
        s.audit(Security.actor(jwt),"EXPORT_PDF","MODEL",id,Map.of());
        return download(id,"pdf",MediaType.APPLICATION_PDF,out.toByteArray());
    }

    private static List<Map<String,Object>> items(Map<String,Object> response) { return castRows(response.get("items")); }

    @SuppressWarnings("unchecked")
    private static List<Map<String,Object>> castRows(Object value) { return (List<Map<String,Object>>)value; }

    private static String scope(Map<String,Object> row) {
        return Objects.toString(row.get("activity_name"),Objects.toString(row.get("resource_name"),"Ресурс"));
    }

    private static String utc(Object value) {
        if (value instanceof java.sql.Timestamp time) {
            return time.toInstant().atOffset(ZoneOffset.UTC).format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm 'UTC'"));
        }
        return Objects.toString(value);
    }

    private static String label(Map<String,Object> row) { return LABELS.getOrDefault(row.get("metric_code"),row.get("metric_code").toString()); }

    private static String unit(Map<String,Object> row) {
        return switch (row.get("unit").toString()) {
            case "min" -> "мин";
            case "count" -> "шт.";
            case "count/day" -> "шт./день";
            case "currency" -> "ден. ед.";
            default -> row.get("unit").toString();
        };
    }

    private static String number(Object value) {
        if (value instanceof BigDecimal d) return d.setScale(4,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
        return value==null?"—":value.toString();
    }

    private static ResponseEntity<byte[]> download(long id,String ext, MediaType type,byte[] content) {
        return ResponseEntity.ok().contentType(type).header(HttpHeaders.CONTENT_DISPOSITION,
            "attachment; filename=logimind-model-"+id+"."+ext).body(content);
    }

    private static class Writer implements AutoCloseable {
        private final PDDocument document;
        private final PDType0Font font;
        private PDPageContentStream stream;
        private float y;

        Writer(PDDocument document,PDType0Font font) throws IOException {
            this.document=document; this.font=font; page();
        }

        private void page() throws IOException {
            if (stream!=null) stream.close();
            var page=new PDPage(PDRectangle.A4);
            document.addPage(page);
            stream=new PDPageContentStream(document,page);
            y=800;
        }

        void heading(String text) throws IOException {
            if (y<75) page();
            y-=10;
            line(text,13);
        }
        void line(String text) throws IOException { line(text,10); }

        void line(String value,int size) throws IOException {
            String safe=safeText(value);
            StringBuilder segment=new StringBuilder();
            float width=0;
            for (int code : safe.codePoints().toArray()) {
                var character=new String(Character.toChars(code));
                float next=font.getStringWidth(character)*size/1000;
                if (width+next>505) {
                    printRow(segment.toString(),size);
                    segment.setLength(0);
                    width=0;
                }
                segment.append(character);
                width+=next;
            }
            printRow(segment.toString(),size);
        }

        private String safeText(String value) {
            var text=new StringBuilder();
            value.codePoints().forEach(code->{
                String character=Character.isISOControl(code)?" ":new String(Character.toChars(code));
                try {
                    font.encode(character);
                    text.append(character);
                } catch (IllegalArgumentException | IOException ex) {
                    text.append('?');
                }
            });
            return text.toString();
        }

        void comparisonHeader() throws IOException {
            columns("Показатель","AS-IS","TO-BE","Δ","Δ, %");
        }

        void comparison(Map<String,Object> row) throws IOException {
            if (y<55) { page(); comparisonHeader(); }
            columns(label(row),number(row.get("as_is")),number(row.get("to_be")),
                number(row.get("absolute_change")),number(row.get("relative_change")));
        }

        private void columns(String... cols) throws IOException {
            int[] x={43,255,330,405,480};
            for (int i=0;i<cols.length;i++) draw(cols[i],8,x[i]);
            y-=16;
        }

        private void printRow(String line,int size) throws IOException {
            if (y<48) page();
            draw(line,size,43);
            y-=size+6;
        }

        private void draw(String line,int size,int x) throws IOException {
            stream.beginText();
            stream.setFont(font,size);
            stream.newLineAtOffset(x,y);
            stream.showText(line);
            stream.endText();
        }

        public void close() throws IOException { stream.close(); }
    }
}
