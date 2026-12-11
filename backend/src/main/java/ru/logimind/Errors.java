package ru.logimind;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Map;

@RestControllerAdvice
class Errors extends ResponseEntityExceptionHandler {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<Map<String, String>> status(ResponseStatusException error) {
        return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, String>> constraint(DataIntegrityViolationException error) {
        return ResponseEntity.status(409).body(Map.of("message", "Запись уже существует, связана с другими данными или нарушает ограничение"));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Map<String, String>> forbidden() {
        return ResponseEntity.status(403).body(Map.of("message", "Недостаточно прав"));
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
        HttpHeaders headers, HttpStatusCode status, org.springframework.web.context.request.WebRequest request) {
        var fields = ex.getBindingResult().getFieldErrors().stream().map(error -> error.getField()).distinct().toList();
        return ResponseEntity.badRequest().body(Map.of("message", "Проверьте значения полей", "fields", fields));
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
        HttpHeaders headers, HttpStatusCode status, org.springframework.web.context.request.WebRequest request) {
        return ResponseEntity.badRequest().body(Map.of("message", "Некорректный формат JSON"));
    }

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException ex,
        HttpHeaders headers, HttpStatusCode status, org.springframework.web.context.request.WebRequest request) {
        return ResponseEntity.status(413).body(Map.of("message", "Максимальный размер файла — 32 МБ"));
    }
}
