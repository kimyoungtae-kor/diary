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
          FROM plans p LEFT JOIN review_followups f ON f.plan_id = p.id
        """;
    private static final String TASKS = "SELECT t.* FROM tasks t";
    private static final String TASK_ORDER = """
        ORDER BY t.due_date, CASE t.priority WHEN 'HIGH' THEN 0 WHEN 'MEDIUM' THEN 1 ELSE 2 END, t.id
        """;
    private static final String EXECUTIONS = """
        SELECT e.*, t.title AS task_title FROM execution_logs e JOIN tasks t ON t.id = e.task_id
        """;
    private static final String REVIEWS = """
        SELECT r.*, f.plan_id AS followup_plan_id
          FROM reviews r LEFT JOIN review_followups f ON f.review_id = r.id
        """;

    private final JdbcTemplate db;

    DiaryStore(JdbcTemplate db) { this.db = db; }

    boolean healthy() { return Integer.valueOf(1).equals(db.queryForObject("SELECT 1", Integer.class)); }

    List<Plan> plans() { return db.query(PLANS + "ORDER BY p.start_date DESC, p.id DESC", DiaryStore::planRow); }

    Optional<Plan> plan(long id) {
        return first(PLANS + "WHERE p.id = ?", DiaryStore::planRow, id);
    }

    boolean lockPlan(long id) { return lockRow("SELECT id FROM plans WHERE id = ? FOR UPDATE", id); }

    long insertPlan(PlanInput input, Instant now) {
        return insert("""
            INSERT INTO plans (title, start_date, end_date, priority, success_criteria,
                               estimated_minutes, version, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?)
            """, input.title().strip(), input.startDate(), input.endDate(), input.priority().name(),
            input.successCriteria().strip(), input.estimatedMinutes(), utc(now), utc(now));
    }

    void updatePlan(long id, int version, PlanInput input, Instant now) {
        db.update("""
            UPDATE plans SET title = ?, start_date = ?, end_date = ?, priority = ?,
                success_criteria = ?, estimated_minutes = ?, version = ?, updated_at = ? WHERE id = ?
            """, input.title().strip(), input.startDate(), input.endDate(), input.priority().name(),
            input.successCriteria().strip(), input.estimatedMinutes(), version, utc(now), id);
    }

    void addRevision(long id) {
        db.update("""
            INSERT INTO plan_revisions (plan_id, version, title, start_date, end_date, priority,
                                        success_criteria, estimated_minutes, created_at)
            SELECT id, version, title, start_date, end_date, priority,
                   success_criteria, estimated_minutes, updated_at FROM plans WHERE id = ?
            """, id);
    }

    List<Revision> revisions(Long id) {
        String columns = "SELECT * FROM plan_revisions";
        return id == null ? db.query(columns + " ORDER BY plan_id, version", DiaryStore::revisionRow)
            : db.query(columns + " WHERE plan_id = ? ORDER BY version", DiaryStore::revisionRow, id);
    }

    List<Task> tasks(long planId) {
        List<Task> rows = db.query(TASKS + " WHERE t.plan_id = ? AND t.deleted_at IS NULL " + TASK_ORDER,
            DiaryStore::taskRow, planId);
        List<Tag> tags = db.query("""
            SELECT g.* FROM task_tags g JOIN tasks t ON t.id = g.task_id
             WHERE t.plan_id = ? AND t.deleted_at IS NULL ORDER BY g.task_id, g.position_index
            """, DiaryStore::tagRow, planId);
        return addTags(rows, tags);
    }

    Optional<Task> task(long id) {
        return first(TASKS + " WHERE t.id = ? AND t.deleted_at IS NULL", DiaryStore::taskRow, id)
            .map(row -> withTags(row, db.queryForList("""
                SELECT tag FROM task_tags WHERE task_id = ? ORDER BY position_index
                """, String.class, id)));
    }

    boolean lockTask(long id) {
        return lockRow("SELECT id FROM tasks WHERE id = ? AND deleted_at IS NULL FOR UPDATE", id);
    }

    long insertTask(long planId, TaskInput input, List<String> tags, Instant now) {
        long id = insert("""
            INSERT INTO tasks (plan_id, title, notes, due_date, priority, estimated_minutes,
                               status, completion_cycle, created_at, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, 'IN_PROGRESS', 1, ?, ?)
            """, planId, input.title().strip(), text(input.notes()), input.dueDate(),
            input.priority().name(), input.estimatedMinutes(), utc(now), utc(now));
        replaceTags(id, tags);
        return id;
    }

    void updateTask(long taskId, TaskInput input, List<String> tags, Instant now) {
        db.update("""
            UPDATE tasks SET title = ?, notes = ?, due_date = ?, priority = ?, estimated_minutes = ?,
                updated_at = ? WHERE id = ?
            """, input.title().strip(), text(input.notes()), input.dueDate(), input.priority().name(),
            input.estimatedMinutes(), utc(now), taskId);
        replaceTags(taskId, tags);
    }

    void deleteTask(long taskId, Instant now) {
        db.update("UPDATE tasks SET deleted_at = ?, updated_at = ? WHERE id = ?", utc(now), utc(now), taskId);
    }

    boolean hasCompletionKey(long taskId, String key) {
        return !db.queryForList("SELECT id FROM task_completions WHERE task_id = ? AND request_key = ?",
            Long.class, taskId, key).isEmpty();
    }

    void complete(Task task, String key, Instant now) {
        db.update("""
            INSERT INTO task_completions (task_id, completion_cycle, request_key, completed_at)
            VALUES (?, ?, ?, ?)
            """, task.id(), task.completionCycle(), key, utc(now));
        db.update("UPDATE tasks SET status = 'COMPLETED', updated_at = ? WHERE id = ?", utc(now), task.id());
    }

    void reopen(Task task, Instant now) {
        db.update("""
            UPDATE tasks SET status = 'IN_PROGRESS', completion_cycle = completion_cycle + 1,
                updated_at = ? WHERE id = ?
            """, utc(now), task.id());
    }

    long addExecution(long taskId, ExecutionInput input, Instant now) {
        return insert("""
            INSERT INTO execution_logs (task_id, started_at, ended_at, actual_minutes, blocker, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """, taskId, utc(input.startedAt()), utc(input.endedAt()), input.actualMinutes(),
            text(input.blocker()), utc(now));
    }

    Optional<Execution> execution(long id) {
        return first(EXECUTIONS + " WHERE e.id = ?", DiaryStore::executionRow, id);
    }

    List<Execution> executions(Long planId) {
        String order = " ORDER BY e.started_at DESC, e.id DESC";
        return planId == null ? db.query(EXECUTIONS + order, DiaryStore::executionRow)
            : db.query(EXECUTIONS + " WHERE t.plan_id = ? AND t.deleted_at IS NULL" + order,
                DiaryStore::executionRow, planId);
    }

    boolean lockReview(long id) { return lockRow("SELECT id FROM reviews WHERE id = ? FOR UPDATE", id); }

    Optional<Review> review(long id) { return first(REVIEWS + "WHERE r.id = ?", DiaryStore::reviewRow, id); }

    List<Review> reviews(Long planId) {
        return planId == null ? db.query(REVIEWS + "ORDER BY r.id DESC", DiaryStore::reviewRow)
            : db.query(REVIEWS + "WHERE r.plan_id = ? ORDER BY r.id DESC", DiaryStore::reviewRow, planId);
    }

    long addReview(long planId, ReviewInput input, Instant now) {
        return insert("""
            INSERT INTO reviews (plan_id, from_date, to_date, reflection, improvement, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """, planId, input.fromDate(), input.toDate(), text(input.reflection()), input.improvement().strip(), utc(now));
    }

    void addFollowup(Review source, long planId, Instant now) {
        db.update("INSERT INTO review_followups (review_id, plan_id, improvement, created_at) VALUES (?, ?, ?, ?)",
            source.id(), planId, source.improvement(), utc(now));
    }

    ExportData export(Instant now, String timezone) {
        List<Tag> tags = db.query("SELECT * FROM task_tags ORDER BY task_id, position_index", DiaryStore::tagRow);
        return new ExportData(2, now, timezone, plans(), revisions(null),
            addTags(db.query(TASKS + " ORDER BY t.id", DiaryStore::taskRow), tags), tags, executions(null),
            db.query("SELECT * FROM task_completions ORDER BY id", (rs, n) -> new Completion(rs.getLong("id"),
                rs.getLong("task_id"), rs.getInt("completion_cycle"), rs.getString("request_key"), instant(rs, "completed_at"))),
            reviews(null), db.query("SELECT * FROM review_followups ORDER BY review_id", (rs, n) -> new Followup(
                rs.getLong("review_id"), rs.getLong("plan_id"), rs.getString("improvement"), instant(rs, "created_at"))));
    }

    private void replaceTags(long taskId, List<String> tags) {
        db.update("DELETE FROM task_tags WHERE task_id = ?", taskId);
        for (int position = 0; position < tags.size(); position++) {
            db.update("INSERT INTO task_tags (task_id, tag, position_index) VALUES (?, ?, ?)",
                taskId, tags.get(position), position);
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

    private boolean lockRow(String sql, long id) { return !db.queryForList(sql, Long.class, id).isEmpty(); }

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
