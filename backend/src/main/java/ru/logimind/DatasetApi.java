package ru.logimind;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/datasets")
class DatasetApi {
    static final String ANALYST="hasRole('ANALYST')";
    static final String DATA_ROLE="hasAnyRole('ANALYST','ADMIN')";
    private final Store s;
    private final ImportService importer;
    private final boolean demo;

    DatasetApi(Store s,ImportService importer,@Value("${logimind.demo}") boolean demo) {
        this.s=s; this.importer=importer; this.demo=demo;
    }

    @GetMapping
    Map<String,Object> list(@RequestParam(defaultValue="") String q,@RequestParam(required=false) Long processId,
        @RequestParam(required=false) String sort,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        long process=processId==null?0:processId;
        return s.page("d.*,p.name AS process_name, (SELECT count(*) FROM process_instances i WHERE i.dataset_id=d.id) AS orders",
            "FROM datasets d JOIN processes p ON p.id=d.process_id WHERE (?=0 OR d.process_id=?) "
                +"AND lower(d.file_name || ' ' || p.name) LIKE ? ESCAPE '!'",
            Store.order(sort,Map.of("file_name","d.file_name","uploaded_at","d.uploaded_at"),"d.id DESC"),page,size,
            process,process,Store.search(q));
    }

    @GetMapping("/{id}")
    Map<String,Object> dataset(@PathVariable long id) {
        return s.one("""
            SELECT d.*,p.name AS process_name,
                (SELECT count(*) FROM process_instances i WHERE i.dataset_id=d.id) AS orders,
                (SELECT count(*) FROM event_logs e WHERE e.dataset_id=d.id) AS events,
                (SELECT count(*) FROM resource_shifts f WHERE f.dataset_id=d.id) AS shifts
            FROM datasets d JOIN processes p ON p.id=d.process_id WHERE d.id=?
            """,id);
    }

    @PostMapping("/preview") @PreAuthorize(ANALYST)
    ImportService.Preview preview(@RequestParam long processId,@RequestParam MultipartFile file,
        @RequestParam(defaultValue="false") boolean shifts) throws IOException {
        return importer.preview(processId,file.getInputStream(),shifts);
    }

    @PostMapping("/import") @PreAuthorize(ANALYST) @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> upload(@AuthenticationPrincipal Jwt jwt,@RequestParam long processId,
        @RequestParam MultipartFile file,@RequestParam(required=false) MultipartFile shifts,
        @RequestParam(defaultValue="false") boolean synthetic) throws IOException {
        var filename=file.getOriginalFilename();
        if (filename==null || !filename.toLowerCase(java.util.Locale.ROOT).endsWith(".csv")) throw Store.bad("Загрузите файл CSV");
        filename=filename.replace('\\','/');
        filename=filename.substring(filename.lastIndexOf('/')+1);
        if (filename.length()>255 || filename.chars().anyMatch(Character::isISOControl)) throw Store.bad("Недопустимое имя файла");
        return importer.ingest(processId,Security.actor(jwt),filename,file.getInputStream(),
            shifts==null || shifts.isEmpty()?null:shifts.getInputStream(),synthetic?"DEMO":"CSV");
    }

    @GetMapping("/template") @PreAuthorize(ANALYST)
    ResponseEntity<String> template(@RequestParam(defaultValue="false") boolean shifts) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename="+(shifts?"shifts":"events")+".csv")
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .body(String.join(",",shifts?ImportService.SHIFT_HEADERS:ImportService.HEADERS)+"\r\n");
    }

    @PostMapping("/demo") @PreAuthorize(ANALYST) @ResponseStatus(HttpStatus.CREATED)
    Map<String,Object> demo(@AuthenticationPrincipal Jwt jwt) throws IOException {
        if (!demo) throw Store.missing("Демонстрационные данные отключены");
        long id=Store.number(s.one("SELECT id FROM processes WHERE name='Обработка заказов склада'"),"id");
        return importer.ingest(id,Security.actor(jwt),"logimind-demo-100.csv",
            new ClassPathResource("demo/events.csv").getInputStream(),new ClassPathResource("demo/shifts.csv").getInputStream(),"DEMO");
    }

    @GetMapping("/{id}/events") @PreAuthorize(DATA_ROLE)
    Map<String,Object> events(@PathVariable long id,@RequestParam(defaultValue="") String q,
        @RequestParam(defaultValue="") String activity,@RequestParam(defaultValue="") String resource,
        @RequestParam(required=false) String sort,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size) {
        dataset(id);
        return s.page("""
            e.id,i.external_order_id AS order_id,a.code AS activity,r.code AS resource,
            e.sequence_number,e.start_time,e.end_time,e.cost,
            extract(epoch from (e.end_time-e.start_time))/60 AS duration
            ""","""
            FROM event_logs e JOIN process_instances i ON i.id=e.instance_id
            JOIN activities a ON a.id=e.activity_id JOIN resources r ON r.id=e.resource_id
            WHERE e.dataset_id=? AND lower(i.external_order_id || ' ' || a.code || ' ' || r.code) LIKE ? ESCAPE '!'
            AND (?='' OR a.code=?) AND (?='' OR r.code=?)
            """,Store.order(sort,Map.of("order_id","i.external_order_id","start_time","e.start_time","cost","e.cost",
                "duration","extract(epoch from (e.end_time-e.start_time))","activity","a.code"),"e.id"),page,size,
            id,Store.search(q),activity,activity,resource,resource);
    }

    @GetMapping("/{id}/shifts") @PreAuthorize(DATA_ROLE)
    Map<String,Object> shifts(@PathVariable long id,@RequestParam(defaultValue="0") int page,
        @RequestParam(defaultValue="50") int size) {
        dataset(id);
        return s.page("s.id,r.code AS resource,s.start_time,s.end_time",
            "FROM resource_shifts s JOIN resources r ON r.id=s.resource_id WHERE s.dataset_id=?",
            "s.start_time,s.id",page,size,id);
    }

    @PostMapping("/{id}/shifts") @PreAuthorize(ANALYST)
    Map<String,Object> shifts(@AuthenticationPrincipal Jwt jwt,@PathVariable long id,@RequestParam MultipartFile file) throws IOException {
        return importer.addShifts(id,Security.actor(jwt),file.getInputStream());
    }

    @ExceptionHandler(ImportService.InvalidCsv.class)
    ResponseEntity<ImportService.Preview> invalid(ImportService.InvalidCsv error) {
        return ResponseEntity.unprocessableEntity().body(error.preview);
    }
}
