package org.example.synthetic.rollup;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/records")
public class RecordController {
    /** rollupMarking is accepted so old clients keep working, and is always ignored. */
    public record PutRequest(String parentId, String title, String marking, String rollupMarking) {
    }

    private final RecordService service;

    public RecordController(RecordService service) {
        this.service = service;
    }

    @PutMapping("/{id}")
    public RecordView put(@PathVariable String id, @RequestBody PutRequest request) {
        return service.put(id, request.parentId(), request.title(), request.marking());
    }

    @GetMapping("/{id}")
    public ResponseEntity<RecordView> get(@PathVariable String id) {
        return ResponseEntity.of(service.find(id));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        return service.delete(id) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }

    @ExceptionHandler(RollupException.class)
    public ResponseEntity<Map<String, String>> rejected(RollupException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(Map.of("code", e.code(), "message", e.getMessage()));
    }
}
