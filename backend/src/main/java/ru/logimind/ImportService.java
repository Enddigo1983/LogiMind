package ru.logimind;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVRecord;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
class ImportService {
    static final List<String> HEADERS = List.of("order_id","activity","start_time","end_time","resource","cost");
    static final List<String> SHIFT_HEADERS = List.of("resource","start_time","end_time");
    static final int LIMIT = 200_000;
    private final Store s;

    record Event(long line, String order,String activity,String resource,OffsetDateTime start,OffsetDateTime end,BigDecimal cost) {}
    record Shift(long line,String resource,OffsetDateTime start,OffsetDateTime end) {}
    record Issue(long line, String message) {}
    record Preview(boolean valid,int rows,List<?> sample,List<Issue> errors,int error_count) {}
    record Parsed<T>(List<T> rows, List<Issue> errors,int errorCount) {
        Preview preview() {
            return new Preview(errorCount==0,rows.size(),rows.stream().limit(12).toList(),errors,errorCount);
        }
        void requireValid() {
            if (errorCount!=0) throw new InvalidCsv(preview());
        }
    }

    static class InvalidCsv extends RuntimeException {
        final Preview preview;
        InvalidCsv(Preview preview) { this.preview=preview; }
    }

    private static class Issues {
        private final List<Issue> entries = new ArrayList<>();
        private int count;
        void add(long line,String message) {
            count++;
            if (entries.size()<250) entries.add(new Issue(line,message));
        }
    }

    ImportService(Store s) { this.s=s; }

    @Transactional(readOnly=true)
    public Preview preview(long process, InputStream file, boolean shifts) {
        s.one("SELECT id FROM processes WHERE id=?",process);
        var resources=dictionary("resources",process,false);
        return (shifts ? parseShifts(file,resources) : parseEvents(file,dictionary("activities",process,false),resources)).preview();
    }

    @Transactional
    public Map<String,Object> ingest(long process,long actor,String name,InputStream file,InputStream shifts,String source) {
        s.one("SELECT id FROM processes WHERE id=? FOR KEY SHARE",process);
        var activities=dictionary("activities",process,true);
        var resources=dictionary("resources",process,true);
        var events=parseEvents(file,activities,resources);
        events.requireValid();
        var schedule=shifts==null ? new Parsed<Shift>(List.of(),List.of(),0) : parseShifts(shifts,resources);
        schedule.requireValid();
        long dataset=s.id("INSERT INTO datasets(process_id,uploaded_by,file_name,source_type) VALUES (?,?,?,?)",
            process,actor,name,source);
        var orders=events.rows().stream().map(Event::order).distinct().toList();
        s.db.batchUpdate("INSERT INTO process_instances(dataset_id,external_order_id) VALUES (?,?)",orders,1000,
            (stmt,order)->{ stmt.setLong(1,dataset); stmt.setString(2,order); });
        var instances=new HashMap<String,Long>();
        s.rows("SELECT id,external_order_id FROM process_instances WHERE dataset_id=?",dataset)
            .forEach(row->instances.put((String)row.get("external_order_id"),Store.number(row,"id")));
        var sequences=new HashMap<String,Integer>();
        s.db.batchUpdate("""
            INSERT INTO event_logs(instance_id,dataset_id,process_id,activity_id,resource_id,sequence_number,start_time,end_time,cost)
            VALUES (?,?,?,?,?,?,?,?,?)
            """,events.rows(),1000,(stmt,e)->{
                stmt.setLong(1,instances.get(e.order()));
                stmt.setLong(2,dataset);
                stmt.setLong(3,process);
                stmt.setLong(4,activities.get(e.activity()));
                stmt.setLong(5,resources.get(e.resource()));
                stmt.setInt(6,sequences.merge(e.order(),1,Integer::sum));
                times(stmt,7,e.start(),e.end());
                stmt.setBigDecimal(9,e.cost());
            });
        persistShifts(process,dataset,resources,schedule.rows());
        s.audit(actor,"IMPORT","DATASET",dataset,Map.of("events",events.rows().size(),"shifts",schedule.rows().size(),"source",source));
        return Map.of("id",dataset,"orders",orders.size(),"events",events.rows().size(),"shifts",schedule.rows().size());
    }

    @Transactional
    public Map<String,Object> addShifts(long dataset,long actor,InputStream file) {
        long process=Store.number(s.one("SELECT process_id FROM datasets WHERE id=? FOR UPDATE",dataset),"process_id");
        if (!s.rows("SELECT id FROM analysis_sessions WHERE dataset_id=? LIMIT 1",dataset).isEmpty()) {
            throw Store.conflict("После начала анализа смены фиксируются. Импортируйте новый набор данных");
        }
        var resources=dictionary("resources",process,true);
        var parsed=parseShifts(file,resources);
        parsed.requireValid();
        s.db.update("DELETE FROM resource_shifts WHERE dataset_id=?",dataset);
        persistShifts(process,dataset,resources,parsed.rows());
        s.audit(actor,"IMPORT_SHIFTS","DATASET",dataset,Map.of("count",parsed.rows().size()));
        return Map.of("shifts",parsed.rows().size());
    }

    private void persistShifts(long process,long dataset,Map<String,Long> resources,List<Shift> schedule) {
        s.db.batchUpdate("""
            INSERT INTO resource_shifts(resource_id,dataset_id,process_id,start_time,end_time) VALUES (?,?,?,?,?)
            """,schedule,1000,(stmt,row)->{
                stmt.setLong(1,resources.get(row.resource()));
                stmt.setLong(2,dataset);
                stmt.setLong(3,process);
                times(stmt,4,row.start(),row.end());
            });
    }

    private static void times(PreparedStatement stmt,int index,OffsetDateTime start,OffsetDateTime end) throws SQLException {
        stmt.setObject(index,start);
        stmt.setObject(index+1,end);
    }

    private Map<String,Long> dictionary(String table,long process,boolean lock) {
        var result=new HashMap<String,Long>();
        s.rows("SELECT id,code FROM "+table+" WHERE process_id=?"+(lock?" ORDER BY id FOR SHARE":""),process)
            .forEach(row->result.put((String)row.get("code"),Store.number(row,"id")));
        return result;
    }

    static Parsed<Event> parseEvents(InputStream file,Map<String,Long> activities,Map<String,Long> resources) {
        var duplicates=new HashSet<List<?>>();
        var parsed=parse(file,HEADERS,(line,row)->{
            String order=field(row,"order_id");
            String activity=known(row,"activity",activities);
            String resource=known(row,"resource",resources);
            var start=time(row,"start_time");
            var end=time(row,"end_time");
            if (end.isBefore(start)) throw new IllegalArgumentException("end_time раньше start_time");
            var cost=cost(row);
            if (!duplicates.add(List.of(order,activity,resource,start,end,cost.stripTrailingZeros()))) {
                throw new IllegalArgumentException("Полный дубликат события");
            }
            return new Event(line,order,activity,resource,start,end,cost);
        });
        var events=parsed.rows();
        events.sort(Comparator.comparing(Event::order).thenComparing(Event::start).thenComparingLong(Event::line));
        var issues=new Issues();
        issues.entries.addAll(parsed.errors());
        issues.count=parsed.errorCount();
        Event latest=null;
        for (var event:events) {
            if (latest!=null && event.order().equals(latest.order())) {
                if (event.start().isBefore(latest.end())) issues.add(event.line(),"Перекрытие со строкой "+latest.line());
                if (event.end().isAfter(latest.end())) latest=event;
            } else latest=event;
        }
        return new Parsed<>(events,issues.entries,issues.count);
    }

    static Parsed<Shift> parseShifts(InputStream file,Map<String,Long> resources) {
        var duplicates=new HashSet<List<?>>();
        return parse(file,SHIFT_HEADERS,(line,row)->{
            String resource=known(row,"resource",resources);
            var start=time(row,"start_time");
            var end=time(row,"end_time");
            if (!end.isAfter(start)) throw new IllegalArgumentException("Смена должна иметь положительную продолжительность");
            if (!duplicates.add(List.of(resource,start,end))) throw new IllegalArgumentException("Дубликат смены");
            return new Shift(line,resource,start,end);
        });
    }

    private interface RowReader<T> { T read(long line,CSVRecord row); }

    private static <T> Parsed<T> parse(InputStream input,List<String> headers,RowReader<T> convert) {
        var result=new ArrayList<T>();
        var issues=new Issues();
        long line=1;
        var utf8=StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        try (var reader=new PushbackReader(new BufferedReader(new InputStreamReader(input,utf8)),1)) {
            int first=reader.read();
            if (first!=-1 && first!=0xfeff) reader.unread(first);
            var format=CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).setIgnoreEmptyLines(false).get();
            try (var parser=format.parse(reader)) {
                if (parser.getHeaderNames().size()!=headers.size() || !new HashSet<>(parser.getHeaderNames()).equals(new HashSet<>(headers))) {
                    issues.add(1,"Ожидаемые столбцы: "+String.join(", ",headers));
                    return new Parsed<>(result,issues.entries,issues.count);
                }
                line=parser.getCurrentLineNumber()+1;
                int count=0;
                for (var row:parser) {
                    if (++count>LIMIT) {
                        issues.add(line,"Допускается не более "+LIMIT+" строк данных");
                        break;
                    }
                    try {
                        if (!row.isConsistent()) throw new IllegalArgumentException("Неверное количество столбцов");
                        result.add(convert.read(line,row));
                    } catch (IllegalArgumentException ex) {
                        issues.add(line,ex.getMessage());
                    }
                    line=parser.getCurrentLineNumber()+1;
                }
                if (count==0) issues.add(line,"Журнал не содержит строк данных");
            }
        } catch (IOException | UncheckedIOException | IllegalArgumentException e) {
            issues.add(line,"Неверный формат CSV или кодировка отличается от UTF-8");
        }
        return new Parsed<>(result,issues.entries,issues.count);
    }

    private static String known(CSVRecord row,String key,Map<String,Long> dictionary) {
        var value=field(row,key);
        if (!dictionary.containsKey(value)) throw new IllegalArgumentException("Неизвестный код "+key+": "+value);
        return value;
    }

    private static String field(CSVRecord row,String key) {
        var value=row.get(key).strip();
        if (value.isEmpty() || value.length()>160 || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Некорректное поле "+key);
        }
        return value;
    }

    private static OffsetDateTime time(CSVRecord row,String key) {
        try {
            var value=OffsetDateTime.parse(field(row,key)).withOffsetSameInstant(ZoneOffset.UTC);
            if (value.getYear()<1900 || value.getYear()>2200 || value.getNano()%1000!=0) {
                throw new IllegalArgumentException("Допустимы даты 1900–2200 с точностью до микросекунды: "+key);
            }
            return value.truncatedTo(ChronoUnit.MICROS);
        } catch (java.time.format.DateTimeParseException ex) {
            throw new IllegalArgumentException("Ожидается ISO 8601 с часовым поясом: "+key);
        }
    }

    private static BigDecimal cost(CSVRecord row) {
        var value=field(row,"cost");
        if (!value.matches("[0-9]{1,10}(\\.[0-9]{1,4})?")) {
            throw new IllegalArgumentException("cost должна быть неотрицательным числом с точкой и максимум 4 десятичными знаками");
        }
        return new BigDecimal(value);
    }
}
