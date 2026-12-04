package com.pdsdiary;

import static com.pdsdiary.DiaryTypes.*;

import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestController
@RequestMapping("/api")
class DiaryController {
    private final DiaryService diary;

    DiaryController(DiaryService diary) { this.diary = diary; }

    @GetMapping("/health")
    Map<String, String> health() {
        if (!diary.healthy()) throw new DiaryService.ApiProblem(HttpStatus.SERVICE_UNAVAILABLE, "저장소에 연결할 수 없습니다.");
        return Map.of("status", "ok");
    }

    @GetMapping("/plans")
    List<Plan> plans(@AuthenticationPrincipal PdsPrincipal principal) {
        return diary.plans(principal.userId());
    }

    @PostMapping("/plans")
    @ResponseStatus(HttpStatus.CREATED)
    Plan createPlan(@AuthenticationPrincipal PdsPrincipal principal, @Valid @RequestBody PlanInput input) {
        return diary.createPlan(principal.userId(), input);
    }

    @GetMapping("/plans/{id}")
    Plan plan(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id) {
        return diary.plan(principal.userId(), id);
    }

    @PutMapping("/plans/{id}")
    Plan updatePlan(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                    @Valid @RequestBody PlanInput input) {
        return diary.updatePlan(principal.userId(), id, input);
    }

    @GetMapping("/plans/{id}/revisions")
    List<Revision> revisions(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id) {
        return diary.revisions(principal.userId(), id);
    }

    @GetMapping("/plans/{id}/tasks")
    List<Task> tasks(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                     @RequestParam(name = "q", required = false) String query,
                     @RequestParam(name = "status", required = false) TaskStatus status,
                     @RequestParam(name = "priority", required = false) Priority priority,
                     @RequestParam(name = "tag", required = false) String tag) {
        return diary.tasks(principal.userId(), id, query, status, priority, tag);
    }

    @PostMapping("/plans/{id}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    Task createTask(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                    @Valid @RequestBody TaskInput input) {
        return diary.createTask(principal.userId(), id, input);
    }

    @PutMapping("/tasks/{id}")
    Task updateTask(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                    @Valid @RequestBody TaskInput input) {
        return diary.updateTask(principal.userId(), id, input);
    }

    @DeleteMapping("/tasks/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteTask(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id) {
        diary.deleteTask(principal.userId(), id);
    }

    @PostMapping("/tasks/{id}/complete")
    Task complete(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                  @Valid @RequestBody CompletionInput input) {
        return diary.complete(principal.userId(), id, input);
    }

    @PostMapping("/tasks/{id}/reopen")
    Task reopen(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                @Valid @RequestBody ReopenInput input) {
        return diary.reopen(principal.userId(), id, input);
    }

    @GetMapping("/plans/{id}/executions")
    List<Execution> executions(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id) {
        return diary.executions(principal.userId(), id);
    }

    @PostMapping("/tasks/{id}/executions")
    @ResponseStatus(HttpStatus.CREATED)
    Execution addExecution(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                           @Valid @RequestBody ExecutionInput input) {
        return diary.addExecution(principal.userId(), id, input);
    }

    @GetMapping("/plans/{id}/summary")
    Summary summary(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                    @RequestParam(name = "from", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                    @RequestParam(name = "to", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return diary.summary(principal.userId(), id, from, to);
    }

    @GetMapping("/plans/{id}/reviews")
    List<Review> reviews(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id) {
        return diary.reviews(principal.userId(), id);
    }

    @PostMapping("/plans/{id}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    Review createReview(@AuthenticationPrincipal PdsPrincipal principal, @PathVariable("id") long id,
                        @Valid @RequestBody ReviewInput input) {
        return diary.createReview(principal.userId(), id, input);
    }

    @GetMapping("/export")
    ResponseEntity<ExportData> export(@AuthenticationPrincipal PdsPrincipal principal) {
        String attachment = ContentDisposition.attachment().filename("pds-diary-export.json").build().toString();
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
            .header(HttpHeaders.CONTENT_DISPOSITION, attachment).body(diary.export(principal.userId()));
    }
}

@RestControllerAdvice(assignableTypes = DiaryController.class)
class DiaryErrors {
    @ExceptionHandler(DiaryService.ApiProblem.class)
    ResponseEntity<Map<String, String>> problem(DiaryService.ApiProblem error) {
        return ResponseEntity.status(error.status()).body(Map.of("message", error.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badFields(MethodArgumentNotValidException error) {
        String name = error.getFieldError() == null ? "" : error.getFieldError().getField();
        String field = switch (name) {
            case "title" -> "제목";
            case "priority" -> "우선순위";
            case "startDate", "endDate", "fromDate", "toDate" -> "기간";
            case "dueDate" -> "마감일";
            case "successCriteria" -> "성공 기준";
            case "estimatedMinutes" -> "예상 시간";
            case "actualMinutes", "startedAt", "endedAt" -> "실행 시각 혹은 소요 시간";
            case "improvement" -> "개선점";
            case "blocker" -> "막힘 사유";
            case "notes", "reflection" -> "본문";
            default -> name.startsWith("tags") ? "태그" : "입력값";
        };
        return Map.of("message", field + "의 필수 여부, 길이와 범위를 확인해 주세요.");
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> badFormat() { return Map.of("message", "입력값의 형식과 날짜를 확인해 주세요."); }

    @ExceptionHandler(DataAccessException.class)
    @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
    Map<String, String> storageUnavailable() { return Map.of("message", "저장소와 통신할 수 없습니다. 잠시 후 다시 시도해 주세요."); }
}
