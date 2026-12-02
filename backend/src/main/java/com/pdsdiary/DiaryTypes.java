package com.pdsdiary;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class DiaryTypes {
    private DiaryTypes() {}

    public enum Priority { HIGH, MEDIUM, LOW }
    public enum TaskStatus { IN_PROGRESS, COMPLETED }

    public record PlanInput(
        @NotBlank @Size(max = 120) String title,
        @NotNull LocalDate startDate,
        @NotNull LocalDate endDate,
        @NotNull Priority priority,
        @NotBlank @Size(max = 1000) String successCriteria,
        @NotNull @Min(0) @Max(525600) Integer estimatedMinutes,
        @Positive Long sourceReviewId
    ) {}

    public record TaskInput(
        @NotBlank @Size(max = 120) String title,
        @Size(max = 3000) String notes,
        @NotNull LocalDate dueDate,
        @NotNull Priority priority,
        @NotNull @Min(0) @Max(525600) Integer estimatedMinutes,
        @Size(max = 12) List<@NotBlank @Size(max = 32) String> tags
    ) {}

    public record CompletionInput(
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_:-]{1,80}") String requestKey,
        @NotNull @Min(1) Integer completionCycle
    ) {}

    public record ReopenInput(@NotNull @Min(1) Integer completionCycle) {}

    public record ExecutionInput(
        @NotNull Instant startedAt,
        @NotNull Instant endedAt,
        @NotNull @Min(0) @Max(525600) Integer actualMinutes,
        @Size(max = 1500) String blocker
    ) {}

    public record ReviewInput(
        LocalDate fromDate,
        LocalDate toDate,
        @Size(max = 3000) String reflection,
        @NotBlank @Size(max = 500) String improvement
    ) {}

    public record Plan(
        long id, String title, LocalDate startDate, LocalDate endDate, Priority priority,
        String successCriteria, int estimatedMinutes, int version, Instant createdAt, Instant updatedAt,
        Long sourceReviewId, String carriedImprovement
    ) {}

    public record Revision(
        long planId, int version, String title, LocalDate startDate, LocalDate endDate,
        Priority priority, String successCriteria, int estimatedMinutes, Instant createdAt
    ) {}

    public record Task(
        long id, long planId, String title, String notes, LocalDate dueDate, Priority priority,
        int estimatedMinutes, List<String> tags, TaskStatus status, int completionCycle,
        Instant createdAt, Instant updatedAt, Instant deletedAt
    ) {}

    public record Execution(
        long id, long taskId, String taskTitle, Instant startedAt, Instant endedAt, int actualMinutes,
        String blocker, Instant createdAt
    ) {}

    public record Completion(long id, long taskId, int completionCycle, String requestKey, Instant completedAt) {}

    public record Review(
        long id, long planId, LocalDate fromDate, LocalDate toDate, String reflection,
        String improvement, Instant createdAt, Long followupPlanId
    ) {}

    public record Followup(long reviewId, long planId, String improvement, Instant createdAt) {}
    public record Tag(long taskId, String tag, int positionIndex) {}

    public record DifferenceEvidence(List<Task> tasks, List<Execution> executions) {}

    public record Evidence(
        List<Task> planned, List<Task> completed, List<Task> overdue, List<Task> blocked,
        List<Task> estimatedMinutes, List<Execution> actualMinutes, DifferenceEvidence differenceMinutes
    ) {}

    public record Recommendation(String title, String reason, String suggestion, String metric) {}

    public record Summary(
        int planned, int completed, int overdue, int blocked, long estimatedMinutes, long actualMinutes,
        long differenceMinutes, LocalDate today, Evidence evidence, List<Recommendation> recommendations
    ) {}

    public record ExportData(
        int schemaVersion, Instant exportedAt, String timezone, List<Plan> plans, List<Revision> planRevisions,
        List<Task> tasks, List<Tag> taskTags, List<Execution> executionLogs, List<Completion> taskCompletions,
        List<Review> reviews, List<Followup> reviewFollowups
    ) {}
}
