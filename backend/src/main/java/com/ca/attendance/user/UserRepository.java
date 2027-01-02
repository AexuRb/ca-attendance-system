package com.ca.attendance.user;

import com.ca.attendance.common.Role;
import com.ca.attendance.common.SqlLike;
import com.ca.attendance.common.PaginationPolicy;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.ca.attendance.common.JdbcTime.localDateTime;

@Repository
public class UserRepository {
    private static final String TODAY_ASSESSMENT_MEMBER = """
            u.role = 'MEMBER' AND u.status = 'ACTIVE' AND EXISTS (
                SELECT 1 FROM attendance_records ar
                WHERE ar.user_id = u.id AND ar.duty_date = ? AND ar.source = 'PUBLIC'
                  AND ar.check_in_status IN ('PENDING', 'APPROVED', 'AUTO_APPROVED')
            )
            """;
    private final JdbcTemplate jdbc;
    private boolean web;

    @org.springframework.beans.factory.annotation.Autowired
    void profile(org.springframework.core.env.Environment env) {
        web = env.matchesProfiles("web");
    }

    private boolean limitRoster() {
        return web && com.ca.attendance.auth.AuthContext.current().role() != Role.ADMIN;
    }

    private final RowMapper<UserSummary> summaryMapper = (rs, rowNum) -> new UserSummary(
            rs.getLong("id"),
            rs.getString("student_no"),
            rs.getString("name"),
            Role.valueOf(rs.getString("role")),
            rs.getString("status"),
            rs.getString("phone"),
            rs.getString("major"),
            rs.getString("grade"),
            rs.getString("qq"),
            rs.getBoolean("must_change_password"),
            localDateTime(rs, "created_at"),
            localDateTime(rs, "updated_at"),
            AssessmentStatus.valueOf(rs.getString("disassembly_assessment")),
            AssessmentStatus.valueOf(rs.getString("os_reinstall_assessment"))
    );

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<UserLoginRow> findLoginByStudentNo(String studentNo) {
        try {
            return Optional.ofNullable(jdbc.queryForObject("""
                    SELECT id, student_no, name, password_hash, role, status, must_change_password
                    FROM users
                    WHERE student_no = ?
                    """, (rs, rowNum) -> new UserLoginRow(
                    rs.getLong("id"),
                    rs.getString("student_no"),
                    rs.getString("name"),
                    rs.getString("password_hash"),
                    Role.valueOf(rs.getString("role")),
                    rs.getString("status"),
                    rs.getBoolean("must_change_password")
            ), studentNo));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public Optional<UserSummary> findSummaryById(long id) {
        try {
            return Optional.ofNullable(jdbc.queryForObject("SELECT * FROM users WHERE id = ?", summaryMapper, id));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    List<UserSummary> todayAssessmentMembers(LocalDate date) {
        return jdbc.query("SELECT u.* FROM users u WHERE " + TODAY_ASSESSMENT_MEMBER
                + "ORDER BY u.name, u.student_no, u.id", summaryMapper, date.toString());
    }

    Optional<UserSummary> todayAssessmentMember(long id, LocalDate date) {
        return jdbc.query("SELECT u.* FROM users u WHERE " + TODAY_ASSESSMENT_MEMBER
                + "AND u.id = ?", summaryMapper, date.toString(), id).stream().findFirst();
    }

    public Optional<UserSummary> findActiveByStudentNo(String studentNo) {
        try {
            return Optional.ofNullable(jdbc.queryForObject("SELECT * FROM users WHERE student_no = ? AND status = 'ACTIVE'", summaryMapper, studentNo));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    public List<UserSummary> findActiveByName(String name) {
        return jdbc.query("""
                SELECT *
                FROM users
                WHERE name = ? AND status = 'ACTIVE'
                ORDER BY student_no
                LIMIT 50
                """, summaryMapper, name == null ? "" : name.trim());
    }

    public List<UserCandidate> searchActiveCandidates(String keyword, int limit) {
        String normalized = keyword == null ? "" : keyword.trim();
        String like = SqlLike.contains(normalized);
        return jdbc.query("""
                SELECT id, student_no, name, role
                FROM users
                WHERE status = 'ACTIVE'
                  AND (? = '' OR student_no LIKE ? ESCAPE '\\' OR name LIKE ? ESCAPE '\\')
                ORDER BY
                  CASE role
                    WHEN 'ADMIN' THEN 1
                    WHEN 'PRESIDENT' THEN 2
                    WHEN 'MINISTER' THEN 3
                    ELSE 4
                  END,
                  student_no
                LIMIT ?
                """, (rs, rowNum) -> new UserCandidate(
                rs.getLong("id"),
                rs.getString("student_no"),
                rs.getString("name"),
                Role.valueOf(rs.getString("role"))
        ), normalized, like, like, Math.max(1, Math.min(limit, 1000)));
    }

    public List<UserSummary> search(String keyword, String role, String status, String grade) {
        SearchQuery query = searchQuery(keyword, role, status, grade);
        return jdbc.query("""
                SELECT *
                FROM users
                """ + query.where() + """

                ORDER BY role, student_no
                LIMIT 1000
                """, summaryMapper, query.args().toArray());
    }

    public UserPage searchPage(String keyword, String role, String status, String grade, int page, int pageSize) {
        SearchQuery query = searchQuery(keyword, role, status, grade);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM users " + query.where(), Long.class, query.args().toArray());
        long totalRows = total == null ? 0 : total;
        int resolvedPage = PaginationPolicy.resolvePage(page, totalRows, pageSize);
        List<Object> args = new ArrayList<>(query.args());
        args.add(pageSize);
        args.add((resolvedPage - 1) * pageSize);
        List<UserSummary> items = jdbc.query("""
                SELECT *
                FROM users
                """ + query.where() + """

                ORDER BY role, student_no
                LIMIT ? OFFSET ?
                """, summaryMapper, args.toArray());
        return new UserPage(items, totalRows, resolvedPage, pageSize);
    }

    public List<Long> searchIds(String keyword, String role, String status, String grade) {
        SearchQuery query = searchQuery(keyword, role, status, grade);
        return jdbc.queryForList("""
                SELECT id
                FROM users
                """ + query.where() + """

                ORDER BY role, student_no
                """, Long.class, query.args().toArray());
    }

    public List<Long> searchSelectableIds(String keyword, String role, String status, String grade,
                                          Role operatorRole, long operatorId) {
        SearchQuery query = searchQuery(keyword, role, status, grade);
        List<Object> args = new ArrayList<>(query.args());
        args.add(operatorId);
        String roleBoundary = operatorRole == Role.ADMIN ? "" : " AND role <> 'ADMIN'";
        return jdbc.queryForList("""
                SELECT id
                FROM users
                """ + query.where() + """
                 AND id <> ?
                """ + roleBoundary + """

                ORDER BY role, student_no
                """, Long.class, args.toArray());
    }

    public List<String> grades() {
        return jdbc.queryForList("""
                SELECT DISTINCT grade
                FROM users
                WHERE grade IS NOT NULL AND grade <> '' AND (? = 0 OR role <> 'ADMIN')
                ORDER BY grade DESC
                """, String.class, limitRoster() ? 1 : 0);
    }

    public record UserLoginRow(
            long id,
            String studentNo,
            String name,
            String passwordHash,
            Role role,
            String status,
            boolean mustChangePassword
    ) {
    }

    public record UserPage(List<UserSummary> items, long total, int page, int pageSize) {
    }

    public record UserCandidate(long id, String studentNo, String name, Role role) {
    }

    private SearchQuery searchQuery(String keyword, String role, String status, String grade) {
        String like = SqlLike.contains(keyword);
        StringBuilder where = new StringBuilder("""
                WHERE (student_no LIKE ? ESCAPE '\\' OR name LIKE ? ESCAPE '\\'
                       OR phone LIKE ? ESCAPE '\\' OR major LIKE ? ESCAPE '\\')
                """);
        List<Object> args = new ArrayList<>(List.of(like, like, like, like));
        if (limitRoster()) where.append(" AND role <> 'ADMIN'");
        if (role != null && !role.isBlank()) {
            where.append(" AND role = ?");
            args.add(role);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = ?");
            args.add(status);
        }
        if (grade != null && !grade.isBlank()) {
            where.append(" AND grade = ?");
            args.add(grade);
        }
        return new SearchQuery(where.toString(), args);
    }

    private record SearchQuery(String where, List<Object> args) {
    }
}
