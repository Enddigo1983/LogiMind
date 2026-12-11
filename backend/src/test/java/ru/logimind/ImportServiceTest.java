package ru.logimind;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ImportServiceTest {
    private static final String HEADER=String.join(",",ImportService.HEADERS)+"\n";
    private static final Map<String,Long> ACTIVITY=Map.of("PICKING",1L,"PACKAGING",2L);
    private static final Map<String,Long> RESOURCE=Map.of("EMP01",1L);

    private ImportService.Parsed<ImportService.Event> parse(String text) {
        return ImportService.parseEvents(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),ACTIVITY,RESOURCE);
    }

    @Test void parsesBomAndPreservesRowOrderForTies() {
        var result=parse("\ufeff"+HEADER+"""
            1,PACKAGING,2026-12-01T09:00:00Z,2026-12-01T09:00:00Z,EMP01,0
            1,PICKING,2026-12-01T10:00:00+01:00,2026-12-01T09:10:00Z,EMP01,1.00
            """);
        assertThat(result.preview().valid()).isTrue();
        assertThat(result.rows()).extracting(ImportService.Event::activity).containsExactly("PACKAGING","PICKING");
    }

    @Test void reportsLineNamesForOverlapDuplicateAndInvalidCost() {
        var result=parse(HEADER+"""
            1,PICKING,2026-12-01T09:00:00Z,2026-12-01T09:10:00Z,EMP01,1
            1,PICKING,2026-12-01T09:00:00Z,2026-12-01T09:10:00Z,EMP01,1.0
            1,PACKAGING,2026-12-01T09:05:00Z,2026-12-01T09:15:00Z,EMP01,2
            1,PACKAGING,2026-12-01T09:17:00Z,2026-12-01T09:18:00Z,EMP01,-1
            """);
        assertThat(result.errors()).extracting(ImportService.Issue::line).containsExactlyInAnyOrder(3L,4L,5L);
    }

    @Test void rejectsBadHeaderMissingZoneAndUnknownResource() {
        assertThat(parse("other,columns\n1,2").preview().valid()).isFalse();
        var result=parse(HEADER+"""
            1,PICKING,2026-12-01T09:00:00,2026-12-01T09:10:00Z,EMP01,1
            2,PICKING,2026-12-01T09:00:00Z,2026-12-01T09:10:00Z,OTHER,1
            """);
        assertThat(result.errorCount()).isEqualTo(2);
    }
}
