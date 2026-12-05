package com.example.moneybook.common;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.*; import org.springframework.web.bind.MethodArgumentNotValidException; import org.springframework.web.bind.annotation.*; import java.time.*; import java.util.*;
@RestControllerAdvice public class ApiExceptionHandler {
 public record ErrorBody(String code,String message,Instant timestamp){}
 @ExceptionHandler(IllegalArgumentException.class) ResponseEntity<ErrorBody> bad(IllegalArgumentException e){return ResponseEntity.badRequest().body(new ErrorBody("BAD_REQUEST",e.getMessage(),Instant.now()));}
 @ExceptionHandler(MethodArgumentNotValidException.class) ResponseEntity<ErrorBody> validation(MethodArgumentNotValidException e){var f=e.getBindingResult().getFieldErrors().getFirst(); return ResponseEntity.badRequest().body(new ErrorBody("VALIDATION_ERROR",f.getField()+": "+f.getDefaultMessage(),Instant.now()));}
 @ExceptionHandler(NoSuchElementException.class) ResponseEntity<ErrorBody> missing(NoSuchElementException e){return ResponseEntity.status(404).body(new ErrorBody("NOT_FOUND",e.getMessage(),Instant.now()));}
 @ExceptionHandler(ResponseStatusException.class)
 ResponseEntity<ErrorBody> status(ResponseStatusException e) {
  return ResponseEntity.status(e.getStatusCode())
      .body(new ErrorBody("HTTP_" + e.getStatusCode().value(), e.getReason(), Instant.now()));
 }
}
