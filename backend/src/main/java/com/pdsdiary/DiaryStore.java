package com.pdsdiary;

import static com.pdsdiary.DiaryTypes.*;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
class DiaryStore {
    private static final String PLANS = """
        SELECT p.*, f.review_id AS source_review_id, f.improvement AS carried_improvement
          FROM plans p
          LEFT JOIN (review_followups f
              JOIN reviews source_review ON source_review.id = f.review_id
              JOIN plans source_plan ON source_plan.id = source_review.plan_id)
            ON f.plan_id = p.id AND source_plan.owner_user_id = p.owner_user_id
        """;
    private static final String TASKS = "SELECT t.* FROM tasks t JOIN plans p ON p.id = t.plan_id";
    private static final String TASK_ORDER = """
        ORDER BY t.due_date, CASE t.priority WHEN 'HIGH' THEN 0 WHEN 'MEDIUM' THEN 1 ELSE 2 END, t.id
        """;
    private static final String EXECUTIONS = """
        SELECT e.*, t.title AS task_title FROM execution_logs e
          JOIN tasks t ON t.id = e.task_id JOIN plans p ON p.id = t.plan_id
        """;
    private static final String REVIEWS = """
        SELECT r.*, f.plan_id AS followup_plan_id
          FROM reviews r JOIN plans p ON p.id = r.plan_id
          LEFT JOIN (review_followups f JOIN plans next_plan ON next_plan.id = f.plan_id)
            ON f.review_id = r.id AND next_plan.owner_user_id = p.owner_user_id
        """;
    private static final String REVISIONS = """
        SELECT r.* FROM plan_revisions r JOIN plans p ON p.id = r.plan_id WHERE p.owner_user_id = ?
        """;
    private static final String TAGS = """
        SELECT g.* FROM task_tags g JOIN tasks t ON t.id = g.task_id
          JOIN plans p ON p.id = t.plan_id WHERE p.owner_user_id = ?
        """;

    private final JdbcTemplate db;

    DiaryStore(JdbcTemplate db) { this.db = db; }

    boolean healthy() { return Integer.valueOf(1).equals(db.queryForObject("SELECT 1", Integer.class)); }

    List<Plan> plans(long ownerId) {
        return db.query(PLANS + "WHERE p.owner_user_id = ? ORDER BY p.start_date DESC, p.id DESC",
            DiaryStore::planRow, ownerId);
    }

    Optional<Plan> plan(long ownerId, long id) {
        return first(PLANS + "WHERE p.owner_user_id = ? AND p.id = ?", DiaryStore::planRow, ownerId, id);
    }

    boolean lockPlan(long ownerId, long id) {
        return lockRow("SELECT id FROM plans WHERE owner_user_id = ? AND id = ? FOR UPDATE", ownerId, id);
    }

    long insertPlan(long ownerId, PlanInput input, Instant now) {
        return insert("""
            INSERT INTO plans (owner_user_id, title, start_date, end_date, priority, success_criteria,
                               estimated_minutes, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
            """, ownerId, input.title().strip(), input.startDate(), input.endDate(), input.priority().name(),
            input.successCriteria().strip(), input.estimatedMinutes(), utc(now), utc(now));
    }

    void updatePlan(long ownerId, long id, int version, PlanInput input, Instant now) {
        db.update("""
            UPDATE plans SET title = ?, start_date = ?, end_date = ?, priority = ?,
                success_criteria = ?, estimated_minutes = ?, version = ?, updated_at = ?
              WHERE owner_user_id = ? AND id = ?
            """, input.title().strip(), input.startDate(), input.endDate(), input.priority().name(),
            input.successCriteria().strip(), input.estimatedMinutes(), version, utc(now), ownerId, id);
    }

    void addRevision(long ownerId, long id) {
        db.update("""
            INSERT INTO plan_revisions (plan_id, version, title, start_date, end_date, priority,
                                        success_criteria, estimated_minutes, created_at)
            SELECT id, version, title, start_date, end_date, priority,
                   success_criteria, estimated_minutes, updated_at
              FROM plans WHERE owner_user_id = ? AND id = ?
            """, ownerId, id);
    }

    List<Revision> revisions(long ownerId, Long id) {
        return id == null ? db.query(REVISIONS + "ORDER BY r.plan_id, r.version", DiaryStore::revisionRow, ownerId)
            : db.query(REVISIONS + "AND r.plan_id = ? ORDER BY r.version", DiaryStore::revisionRow, ownerId, id);
    }

    List<Task> tasks(long ownerId, long planId) {
        List<Task> rows = db.query(TASKS + " WHERE p.owner_user_id = ? AND t.plan_id = ? AND t.deleted_at IS NULL "
            + TASK_ORDER, DiaryStore::taskRow, ownerId, planId);
        List<Tag> tags = db.query(TAGS + """
            AND t.plan_id = ? AND t.deleted_at IS NULL ORDER BY g.task_id, g.position_index
            """, DiaryStore::tagRow, ownerId, planId);
        return addTags(rows, tags);
    }

    Optional<Task> task(long ownerId, long id) {
        return first(TASKS + " WHERE p.owner_user_id = ? AND t.id = ? AND t.deleted_at IS NULL",
            DiaryStore::taskRow, ownerId, id)
            .map(row -> withTags(row, db.queryForList("""
                SELECT g.tag FROM task_tags g JOIN tasks t ON t.id = g.task_id
                  JOIN plans p ON p.id = t.plan_id
                 WHERE p.owner_user_id = ? AND t.id = ? ORDER BY g.position_index
                """, String.class, ownerId, id)));
    }

    boolean lockTask(long ownerId, long id) {
        return lockRow("""
            SELECT t.id FROM tasks t JOIN plans p ON p.id = t.plan_id
             WHERE p.owner_user_id = ? AND t.id = ? AND t.deleted_at IS NULL FOR UPDATE
            """, ownerId, id);
    }

    long insertTask(long ownerId, long planId, TaskInput input, List<String> tags, Instant now) {
        long id = insert("""
            INSERT INTO tasks (plan_id, title, notes, due_date, priority, estimated_minutes,
                               status, completion_cycle, created_at, updated_at)
            SELECT p.id, ?, ?, ?, ?, ?, 'IN_PROGRESS', 1, ?, ?
              FROM plans p WHERE p.owner_user_id = ? AND p.id = ?
            """, input.title().strip(), text(input.notes()), input.dueDate(),
            input.priority().name(), input.estimatedMinutes(), utc(now), utc(now), ownerId, planId);
        replaceTags(ownerId, id, tags);
        return id;
    }

    void updateTask(long ownerId, long taskId, TaskInput input, List<String> tags, Instant now) {
        db.update("""
            UPDATE tasks t JOIN plans p ON p.id = t.plan_id
               SET t.title = ?, t.notes = ?, t.due_date = ?, t.priority = ?, t.estimated_minutes = ?, t.updated_at = ?
             WHERE p.owner_user_id = ? AND t.id = ?
            """, input.title().strip(), text(input.notes()), input.dueDate(), input.priority().name(),
            input.estimatedMinutes(), utc(now), ownerId, taskId);
        replaceTags(ownerId, taskId, tags);
    }

    void deleteTask(long ownerId, long taskId, Instant now) {
        db.update("""
            UPDATE tasks t JOIN plans p ON p.id = t.plan_id SET t.deleted_at = ?, t.updated_at = ?
             WHERE p.owner_user_id = ? AND t.id = ?
            """, utc(now), utc(now), ownerId, taskId);
    }

    boolean hasCompletionKey(long ownerId, long taskId, String key) {
        return !db.queryForList("""
            SELECT c.id FROM task_completions c JOIN tasks t ON t.id = c.task_id
              JOIN plans p ON p.id = t.plan_id
             WHERE p.owner_user_id = ? AND t.id = ? AND c.request_key = ?
            """, Long.class, ownerId, taskId, key).isEmpty();
    }

    void complete(long ownerId, Task task, String key, Instant now) {
        db.update("""
            INSERT INTO task_completions (task_id, completion_cycle, request_key, completed_at)
            SELECT t.id, ?, ?, ? FROM tasks t JOIN plans p ON p.id = t.plan_id
             WHERE p.owner_user_id = ? AND t.id = ?
            """, task.completionCycle(), key, utc(now), ownerId, task.id());
        db.update("""
            UPDATE tasks t JOIN plans p ON p.id = t.plan_id SET t.status = 'COMPLETED', t.updated_at = ?
             WHERE p.owner_user_id = ? AND t.id = ?
            """, utc(now), ownerId, task.id());
    }

    void reopen(long ownerId, Task task, Instant now) {
        db.update("""
            UPDATE tasks t JOIN plans p ON p.id = t.plan_id
               SET t.status = 'IN_PROGRESS', t.completion_cycle = t.completion_cycle + 1, t.updated_at = ?
             WHERE p.owner_user_id = ? AND t.id = ?
            """, utc(now), ownerId, task.id());
    }

    long addExecution(long ownerId, long taskId, ExecutionInput input, Instant now) {
        return insert("""
            INSERT INTO execution_logs (task_id, started_at, ended_at, actual_minutes, blocker, created_at)
            SELECT t.id, ?, ?, ?, ?, ? FROM tasks t JOIN plans p ON p.id = t.plan_id
             WHERE p.owner_user_id = ? AND t.id = ?
            """, utc(input.startedAt()), utc(input.endedAt()), input.actualMinutes(),
            text(input.blocker()), utc(now), ownerId, taskId);
    }

    Optional<Execution> execution(long ownerId, long id) {
        return first(EXECUTIONS + "WHERE p.owner_user_id = ? AND e.id = ?", DiaryStore::executionRow, ownerId, id);
    }

    List<Execution> executions(long ownerId, Long planId) {
        String scope = EXECUTIONS + "WHERE p.owner_user_id = ?";
        String order = " ORDER BY e.started_at DESC, e.id DESC";
        return planId == null ? db.query(scope + order, DiaryStore::executionRow, ownerId)
            : db.query(scope + " AND t.plan_id = ? AND t.deleted_at IS NULL" + order,
                DiaryStore::executionRow, ownerId, planId);
    }

    boolean lockReview(long ownerId, long id) {
        return lockRow("""
            SELECT r.id FROM reviews r JOIN plans p ON p.id = r.plan_id
             WHERE p.owner_user_id = ? AND r.id = ? FOR UPDATE
            """, ownerId, id);
    }

    Optional<Review> review(long ownerId, long id) {
        return first(REVIEWS + "WHERE p.owner_user_id = ? AND r.id = ?", DiaryStore::reviewRow, ownerId, id);
    }

    List<Review> reviews(long ownerId, Long planId) {
        String scope = REVIEWS + "WHERE p.owner_user_id = ?";
        return planId == null ? db.query(scope + " ORDER BY r.id DESC", DiaryStore::reviewRow, ownerId)
            : db.query(scope + " AND r.plan_id = ? ORDER BY r.id DESC", DiaryStore::reviewRow, ownerId, planId);
    }

    long addReview(long ownerId, long planId, ReviewInput input, Instant now) {
        return insert("""
            INSERT INTO reviews (plan_id, from_date, to_date, reflection, improvement, created_at)
            SELECT p.id, ?, ?, ?, ?, ? FROM plans p WHERE p.owner_user_id = ? AND p.id = ?
            """, input.fromDate(), input.toDate(), text(input.reflection()), input.improvement().strip(), utc(now),
            ownerId, planId);
    }

    void addFollowup(long ownerId, Review source, long planId, Instant now) {
        db.update("""
            INSERT INTO review_followups (review_id, plan_id, improvement, created_at)
            SELECT r.id, next_plan.id, ?, ? FROM reviews r
              JOIN plans source_plan ON source_plan.id = r.plan_id
              JOIN plans next_plan ON next_plan.id = ?
             WHERE source_plan.owner_user_id = ? AND next_plan.owner_user_id = ? AND r.id = ?
            """, source.improvement(), utc(now), planId, ownerId, ownerId, source.id());
    }

    ExportData export(long ownerId, Instant now, String timezone) {
        List<Tag> tags = db.query(TAGS + "ORDER BY g.task_id, g.position_index", DiaryStore::tagRow, ownerId);
        List<Task> tasks = db.query(TASKS + " WHERE p.owner_user_id = ? ORDER BY t.id", DiaryStore::taskRow, ownerId);
        List<Completion> completions = db.query("""
            SELECT c.* FROM task_completions c JOIN tasks t ON t.id = c.task_id
              JOIN plans p ON p.id = t.plan_id
             WHERE p.owner_user_id = ? ORDER BY c.id
            """, (rs, n) -> new Completion(rs.getLong("id"), rs.getLong("task_id"), rs.getInt("completion_cycle"),
            rs.getString("request_key"), instant(rs, "completed_at")), ownerId);
        List<Followup> followups = db.query("""
            SELECT f.* FROM review_followups f JOIN reviews r ON r.id = f.review_id
              JOIN plans source_plan ON source_plan.id = r.plan_id
              JOIN plans next_plan ON next_plan.id = f.plan_id
             WHERE source_plan.owner_user_id = ? AND next_plan.owner_user_id = ? ORDER BY f.review_id
            """, (rs, n) -> new Followup(rs.getLong("review_id"), rs.getLong("plan_id"),
            rs.getString("improvement"), instant(rs, "created_at")), ownerId, ownerId);
        return new ExportData(2, now, timezone, plans(ownerId), revisions(ownerId, null), addTags(tasks, tags),
            tags, executions(ownerId, null), completions, reviews(ownerId, null), followups);
    }

    private void replaceTags(long ownerId, long taskId, List<String> tags) {
        db.update("""
            DELETE g FROM task_tags g JOIN tasks t ON t.id = g.task_id JOIN plans p ON p.id = t.plan_id
             WHERE p.owner_user_id = ? AND t.id = ?
            """, ownerId, taskId);
        for (int position = 0; position < tags.size(); position++) {
            db.update("""
                INSERT INTO task_tags (task_id, tag, position_index)
                SELECT t.id, ?, ? FROM tasks t JOIN plans p ON p.id = t.plan_id
                 WHERE p.owner_user_id = ? AND t.id = ?
                """, tags.get(position), position, ownerId, taskId);
        }
    }

    private long insert(String sql, Object... args) {
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        db.update(connection -> {
            PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < args.length; i++) statement.setObject(i + 1, args[i]);
            return statement;
        }, keys);
        Number value = keys.getKey();
        if (value == null) throw new IllegalStateException("저장된 ID를 확인할 수 없습니다.");
        return value.longValue();
    }

    private <T> Optional<T> first(String sql, RowMapper<T> mapper, Object... args) {
        return db.query(sql, mapper, args).stream().findFirst();
    }

    private boolean lockRow(String sql, long ownerId, long id) {
        return !db.queryForList(sql, Long.class, ownerId, id).isEmpty();
    }

    private static Plan planRow(ResultSet rs, int row) throws SQLException {
        return new Plan(rs.getLong("id"), rs.getString("title"), date(rs, "start_date"), date(rs, "end_date"),
            Priority.valueOf(rs.getString("priority")), rs.getString("success_criteria"), rs.getInt("estimated_minutes"),
            rs.getInt("version"), instant(rs, "created_at"), instant(rs, "updated_at"),
            rs.getObject("source_review_id", Long.class), rs.getString("carried_improvement"));
    }

    private static Revision revisionRow(ResultSet rs, int row) throws SQLException {
        return new Revision(rs.getLong("plan_id"), rs.getInt("version"), rs.getString("title"), date(rs, "start_date"),
            date(rs, "end_date"), Priority.valueOf(rs.getString("priority")), rs.getString("success_criteria"),
            rs.getInt("estimated_minutes"), instant(rs, "created_at"));
    }

    private static Task taskRow(ResultSet rs, int row) throws SQLException {
        return new Task(rs.getLong("id"), rs.getLong("plan_id"), rs.getString("title"), rs.getString("notes"),
            date(rs, "due_date"), Priority.valueOf(rs.getString("priority")), rs.getInt("estimated_minutes"),
            List.of(), TaskStatus.valueOf(rs.getString("status")), rs.getInt("completion_cycle"),
            instant(rs, "created_at"), instant(rs, "updated_at"), instant(rs, "deleted_at"));
    }

    private static Execution executionRow(ResultSet rs, int row) throws SQLException {
        return new Execution(rs.getLong("id"), rs.getLong("task_id"), rs.getString("task_title"),
            instant(rs, "started_at"), instant(rs, "ended_at"), rs.getInt("actual_minutes"), rs.getString("blocker"),
            instant(rs, "created_at"));
    }

    private static Review reviewRow(ResultSet rs, int row) throws SQLException {
        return new Review(rs.getLong("id"), rs.getLong("plan_id"), date(rs, "from_date"), date(rs, "to_date"),
            rs.getString("reflection"), rs.getString("improvement"), instant(rs, "created_at"),
            rs.getObject("followup_plan_id", Long.class));
    }

    private static Tag tagRow(ResultSet rs, int row) throws SQLException {
        return new Tag(rs.getLong("task_id"), rs.getString("tag"), rs.getInt("position_index"));
    }

    private static Task withTags(Task row, List<String> tags) {
        return new Task(row.id(), row.planId(), row.title(), row.notes(), row.dueDate(), row.priority(),
            row.estimatedMinutes(), tags, row.status(), row.completionCycle(), row.createdAt(), row.updatedAt(), row.deletedAt());
    }

    private static List<Task> addTags(List<Task> rows, List<Tag> tags) {
        Map<Long, List<String>> byTask = tags.stream().collect(Collectors.groupingBy(Tag::taskId,
            LinkedHashMap::new, Collectors.mapping(Tag::tag, Collectors.toList())));
        return rows.stream().map(row -> withTags(row, byTask.getOrDefault(row.id(), List.of()))).toList();
    }

    private static LocalDate date(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        // The DATETIME fields store UTC by convention. Use a proleptic Gregorian UTC calendar for the full supported range.
        Timestamp value = rs.getTimestamp(column, GregorianCalendar.from(Instant.EPOCH.atZone(ZoneOffset.UTC)));
        return value == null ? null : value.toInstant();
    }

    private static LocalDateTime utc(Instant value) {
        return LocalDateTime.ofInstant(value.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }
    private static String text(String input) { return input == null ? "" : input.strip(); }
}
