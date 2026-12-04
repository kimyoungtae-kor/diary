package com.pdsdiary;

import static com.pdsdiary.DiaryTypes.*;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DiaryService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final DiaryStore store;
    private final Clock clock;

    DiaryService(DiaryStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public boolean healthy() { return store.healthy(); }
    public List<Plan> plans(long ownerId) { return store.plans(ownerId); }

    public Plan plan(long ownerId, long id) {
        return store.plan(ownerId, id).orElseThrow(() -> missing("계획을 찾을 수 없습니다."));
    }

    @Transactional
    public Plan createPlan(long ownerId, PlanInput input) {
        validateRange(input.startDate(), input.endDate());
        Review source = null;
        if (input.sourceReviewId() != null) {
            long reviewId = input.sourceReviewId();
            if (!store.lockReview(ownerId, reviewId)) throw missing("원래 회고를 찾을 수 없습니다.");
            source = store.review(ownerId, reviewId).orElseThrow();
            if (source.followupPlanId() != null) throw conflict("이 회고는 이미 다음 계획에 반영되어 있습니다.");
        }
        Instant now = clock.instant();
        long planId = store.insertPlan(ownerId, input, now);
        store.addRevision(ownerId, planId);
        if (source != null) store.addFollowup(ownerId, source, planId, now);
        return plan(ownerId, planId);
    }

    @Transactional
    public Plan updatePlan(long ownerId, long id, PlanInput input) {
        validateRange(input.startDate(), input.endDate());
        lockPlan(ownerId, id);
        Plan previous = plan(ownerId, id);
        if (input.sourceReviewId() != null && !input.sourceReviewId().equals(previous.sourceReviewId())) {
            throw invalid("계획을 만들 때 선택한 회고 연결은 수정할 수 없습니다.");
        }
        store.updatePlan(ownerId, id, previous.version() + 1, input, clock.instant());
        store.addRevision(ownerId, id);
        return plan(ownerId, id);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Revision> revisions(long ownerId, long planId) {
        plan(ownerId, planId);
        return store.revisions(ownerId, planId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Task> tasks(long ownerId, long planId, String query, TaskStatus status, Priority priority, String tag) {
        plan(ownerId, planId);
        String q = normalized(query);
        String requiredTag = normalized(tag);
        return store.tasks(ownerId, planId).stream()
            .filter(task -> status == null || status == task.status())
            .filter(task -> priority == null || priority == task.priority())
            .filter(task -> requiredTag.isEmpty() || task.tags().stream().anyMatch(t -> normalized(t).equals(requiredTag)))
            .filter(task -> q.isEmpty() || normalized(task.title()).contains(q) || normalized(task.notes()).contains(q)
                || task.tags().stream().anyMatch(t -> normalized(t).contains(q)))
            .toList();
    }

    @Transactional
    public Task createTask(long ownerId, long planId, TaskInput input) {
        lockPlan(ownerId, planId);
        validateDate(input.dueDate());
        return task(ownerId, store.insertTask(ownerId, planId, input, tags(input.tags()), clock.instant()));
    }

    @Transactional
    public Task updateTask(long ownerId, long id, TaskInput input) {
        validateDate(input.dueDate());
        lockTask(ownerId, id);
        store.updateTask(ownerId, id, input, tags(input.tags()), clock.instant());
        return task(ownerId, id);
    }

    @Transactional
    public void deleteTask(long ownerId, long id) {
        lockTask(ownerId, id);
        store.deleteTask(ownerId, id, clock.instant());
    }

    @Transactional
    public Task complete(long ownerId, long id, CompletionInput input) {
        lockTask(ownerId, id);
        Task task = task(ownerId, id);
        if (store.hasCompletionKey(ownerId, id, input.requestKey())) return task;
        checkCycle(task, input.completionCycle());
        if (task.status() == TaskStatus.COMPLETED) return task;
        store.complete(ownerId, task, input.requestKey(), clock.instant());
        return task(ownerId, id);
    }

    @Transactional
    public Task reopen(long ownerId, long id, ReopenInput input) {
        lockTask(ownerId, id);
        Task task = task(ownerId, id);
        // A retried cancellation in the same cycle observes the already-restored state.
        if (task.status() == TaskStatus.IN_PROGRESS && task.completionCycle() - 1 == input.completionCycle()) return task;
        checkCycle(task, input.completionCycle());
        if (task.status() == TaskStatus.IN_PROGRESS) return task;
        store.reopen(ownerId, task, clock.instant());
        return task(ownerId, id);
    }

    @Transactional
    public Execution addExecution(long ownerId, long taskId, ExecutionInput input) {
        Instant startedAt = input.startedAt();
        Instant endedAt = input.endedAt();
        validateInstant(startedAt);
        validateInstant(endedAt);
        Duration span = Duration.between(startedAt, endedAt);
        if (span.isNegative() || span.toMinutes() < input.actualMinutes()) {
            throw invalid("종료는 시작 이후여야 하며 실제 시간은 두 시각 사이의 분을 넘을 수 없습니다.");
        }
        lockTask(ownerId, taskId);
        long id = store.addExecution(ownerId, taskId, input, clock.instant());
        return store.execution(ownerId, id).orElseThrow();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Execution> executions(long ownerId, long planId) {
        plan(ownerId, planId);
        return store.executions(ownerId, planId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Review> reviews(long ownerId, long planId) {
        plan(ownerId, planId);
        return store.reviews(ownerId, planId);
    }

    @Transactional
    public Review createReview(long ownerId, long planId, ReviewInput input) {
        validateRange(input.fromDate(), input.toDate());
        lockPlan(ownerId, planId);
        return store.review(ownerId, store.addReview(ownerId, planId, input, clock.instant())).orElseThrow();
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary summary(long ownerId, long planId, LocalDate from, LocalDate to) {
        validateRange(from, to);
        plan(ownerId, planId);
        LocalDate today = LocalDate.now(clock.withZone(SEOUL));
        List<Task> tasks = store.tasks(ownerId, planId).stream()
            .filter(t -> (from == null || !t.dueDate().isBefore(from)) && (to == null || !t.dueDate().isAfter(to)))
            .toList();
        Set<Long> taskIds = tasks.stream().map(Task::id).collect(Collectors.toSet());
        List<Execution> executions = store.executions(ownerId, planId).stream()
            .filter(e -> taskIds.contains(e.taskId())).toList();
        Set<Long> blockedIds = executions.stream().filter(e -> !e.blocker().isBlank())
            .map(Execution::taskId).collect(Collectors.toSet());
        List<Task> completed = tasks.stream().filter(t -> t.status() == TaskStatus.COMPLETED).toList();
        List<Task> overdue = tasks.stream().filter(t -> t.status() == TaskStatus.IN_PROGRESS && t.dueDate().isBefore(today)).toList();
        List<Task> blocked = tasks.stream().filter(t -> blockedIds.contains(t.id())).toList();
        long estimated = tasks.stream().mapToLong(Task::estimatedMinutes).sum();
        long actual = executions.stream().mapToLong(Execution::actualMinutes).sum();
        Evidence evidence = new Evidence(tasks, completed, overdue, blocked, tasks, executions,
            new DifferenceEvidence(tasks, executions));
        return new Summary(tasks.size(), completed.size(), overdue.size(), blocked.size(), estimated, actual,
            actual - estimated, today, evidence, recommendations(tasks, executions, overdue, blocked));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ExportData export(long ownerId) { return store.export(ownerId, clock.instant(), SEOUL.getId()); }

    private static List<Recommendation> recommendations(List<Task> tasks, List<Execution> executions,
                                                         List<Task> overdue, List<Task> blocked) {
        List<Recommendation> result = new ArrayList<>();
        if (!overdue.isEmpty()) {
            Task first = overdue.getFirst();
            result.add(new Recommendation("밀린 일의 첫 단계 정하기", "%d건의 마감이 지났어요. 가장 이른 마감은 ‘%s’이에요."
                .formatted(overdue.size(), first.title()), "‘%s’에서 오늘 끝낼 수 있는 첫 단계만 따로 계획하기".formatted(first.title()), "overdue"));
        }
        if (!blocked.isEmpty()) {
            Map<String, Integer> frequencies = new LinkedHashMap<>();
            blocked.stream().map(Task::tags).flatMap(Collection::stream).map(DiaryService::normalized)
                .forEach(tag -> frequencies.merge(tag, 1, Integer::sum));
            Map.Entry<String, Integer> repeated = frequencies.entrySet().stream()
                .filter(entry -> entry.getValue() >= 2)
                .max(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry::getKey)).orElse(null);
            if (repeated != null) {
                result.add(new Recommendation("반복해서 막힌 태그 살피기", "‘%s’ 태그의 할 일 %d건에 막힘 기록이 있어요."
                    .formatted(repeated.getKey(), repeated.getValue()), "‘%s’ 계획을 시작하기 전에 공통으로 막힌 점을 준비 항목에 추가하기"
                    .formatted(repeated.getKey()), "blocked"));
            } else {
                result.add(new Recommendation("막힌 일의 준비 항목 만들기", "%d건에 막힘 기록이 있어요.".formatted(blocked.size()),
                    "다음 계획을 시작하기 전에 최근 막힘 사유 하나를 확인하고 준비 항목을 추가하기", "blocked"));
            }
        }
        Map<Long, Long> durationByTask = executions.stream().collect(Collectors.groupingBy(Execution::taskId,
            Collectors.summingLong(Execution::actualMinutes)));
        record Overrun(Task task, long minutes) {}
        tasks.stream().map(t -> new Overrun(t, durationByTask.getOrDefault(t.id(), 0L) - t.estimatedMinutes()))
            .filter(item -> item.minutes() > 0)
            .max(Comparator.comparingLong(Overrun::minutes).thenComparingLong(item -> -item.task().id()))
            .ifPresent(item -> result.add(new Recommendation("예상 시간 조정하기", "‘%s’에 예상보다 %d분 더 걸렸어요."
                .formatted(item.task().title(), item.minutes()), "‘%s’의 예상 시간에 %d분을 더 잡거나 일을 두 단계로 나누기"
                .formatted(item.task().title(), item.minutes()), "differenceMinutes")));
        return List.copyOf(result);
    }

    private Task task(long ownerId, long id) {
        return store.task(ownerId, id).orElseThrow(() -> missing("할 일을 찾을 수 없습니다."));
    }

    private void lockPlan(long ownerId, long id) {
        if (!store.lockPlan(ownerId, id)) throw missing("계획을 찾을 수 없습니다.");
    }

    private void lockTask(long ownerId, long id) {
        if (!store.lockTask(ownerId, id)) throw missing("할 일을 찾을 수 없습니다.");
    }

    private static void checkCycle(Task task, int expected) {
        if (task.completionCycle() != expected) throw conflict("완료 상태가 바뀌었습니다. 새로고침한 뒤 다시 확인해 주세요.");
    }

    private static List<String> tags(List<String> input) {
        if (input == null) return List.of();
        Map<String, String> unique = new LinkedHashMap<>();
        for (String tag : input) unique.putIfAbsent(normalized(tag), tag.strip());
        return List.copyOf(unique.values());
    }

    private static String normalized(String input) { return input == null ? "" : input.strip().toLowerCase(Locale.ROOT); }

    private static void validateRange(LocalDate from, LocalDate to) {
        if (from != null) validateDate(from);
        if (to != null) validateDate(to);
        if (from != null && to != null && to.isBefore(from)) throw invalid("종료 날짜는 시작 날짜와 같거나 이후여야 합니다.");
    }

    private static void validateDate(LocalDate value) {
        if (value.getYear() < 1000 || value.getYear() > 9999) throw invalid("날짜의 연도는 1000~9999 범위로 입력해 주세요.");
    }

    private static void validateInstant(Instant value) {
        if (value.isBefore(Instant.parse("1000-01-01T00:00:00Z")) || !value.isBefore(Instant.parse("+10000-01-01T00:00:00Z"))) {
            throw invalid("시각은 UTC 1000년에서 9999년 사이로 입력해 주세요.");
        }
    }

    static ApiProblem missing(String message) { return new ApiProblem(HttpStatus.NOT_FOUND, message); }
    static ApiProblem invalid(String message) { return new ApiProblem(HttpStatus.BAD_REQUEST, message); }
    static ApiProblem conflict(String message) { return new ApiProblem(HttpStatus.CONFLICT, message); }

    static final class ApiProblem extends RuntimeException {
        private final HttpStatus status;
        ApiProblem(HttpStatus status, String message) { super(message); this.status = status; }
        HttpStatus status() { return status; }
    }
}
