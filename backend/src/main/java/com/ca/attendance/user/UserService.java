package com.ca.attendance.user;

import com.ca.attendance.access.RolePermissionPolicy;
import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.auth.TokenService;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.ExcelCellTextReader;
import com.ca.attendance.common.ExcelImportPolicy;
import com.ca.attendance.common.PaginationPolicy;
import com.ca.attendance.common.Role;
import com.ca.attendance.common.TransactionCommitActions;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.maintenance.BackupService;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import java.io.InputStream;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Set;

import static com.ca.attendance.common.JdbcWriteChecks.requireOne;

@Service
public class UserService {
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ca.attendance.common.ImportConfirmation confirmation;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ca.attendance.common.WebRevisions versions;

    private static final int IMPORT_ISSUE_LIMIT = 20;
    private final UserRepository users;
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;
    private final OperationLogService logs;
    private final BackupService backups;
    private final TokenService tokens;
    private final UserDeletionHistoryGuard deletionHistory;

    private WebInitialPassword webPasswords;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ca.attendance.auth.WebSecurityPolicy webSecurity;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void useWebPasswords(WebInitialPassword policy) {
        this.webPasswords = policy;
    }

    private String initialPassword(String number, String name) {
        return webPasswords == null ? UserInputPolicy.defaultPassword(number) : webPasswords.generate(number, name);
    }

    public UserService(UserRepository users, JdbcTemplate jdbc, PasswordEncoder passwordEncoder,
                       OperationLogService logs, BackupService backups, TokenService tokens,
                       UserDeletionHistoryGuard deletionHistory) {
        this.users = users;
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
        this.logs = logs;
        this.backups = backups;
        this.tokens = tokens;
        this.deletionHistory = deletionHistory;
    }

    @Transactional(readOnly = true)
    public List<UserSummary> search(String keyword, String role, String status, String grade) {
        requireManageUsers();
        SearchFilters filters = searchFilters(role, status, grade);
        return users.search(keyword, filters.role(), filters.status(), filters.grade());
    }

    @Transactional(readOnly = true)
    public UserRepository.UserPage searchPage(String keyword, String role, String status, String grade, int page, int pageSize) {
        requireManageUsers();
        PaginationPolicy.PageRequest paging = PaginationPolicy.normalize(page, pageSize);
        SearchFilters filters = searchFilters(role, status, grade);
        return users.searchPage(keyword, filters.role(), filters.status(), filters.grade(), paging.page(), paging.pageSize());
    }

    @Transactional(readOnly = true)
    public List<Long> searchSelectableIds(String keyword, String role, String status, String grade) {
        AuthUser current = AuthContext.current();
        requireManageUsers();
        SearchFilters filters = searchFilters(role, status, grade);
        return users.searchSelectableIds(
                keyword,
                filters.role(),
                filters.status(),
                filters.grade(),
                current.role(),
                current.id()
        );
    }

    @Transactional(readOnly = true)
    public List<String> grades() {
        requireManageUsers();
        return users.grades();
    }

    @Transactional
    public UserSummary create(CreateUserRequest request) {
        AuthUser current = AuthContext.current();
        requireCreateUsers();
        Role role = parseRole(request.role() == null || request.role().isBlank() ? "MEMBER" : request.role());
        validateRoleAssignment(current.role(), null, role);
        String studentNo = UserInputPolicy.newStudentNo(request.studentNo());
        String name = UserInputPolicy.name(request.name());
        String password = initialPassword(studentNo, name);
        String phone = UserInputPolicy.phone(request.phone());
        String college = UserInputPolicy.college(request.major());
        String grade = UserInputPolicy.grade(request.grade());
        String qq = UserInputPolicy.qq(request.qq());
        try {
            int inserted = jdbc.update("""
                    INSERT INTO users (
                      student_no, name, password_hash, role, status, phone, major, grade, qq,
                      must_change_password, created_by, updated_by
                    )
                    VALUES (?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, 1, ?, ?)
                    """,
                    studentNo,
                    name,
                    passwordEncoder.encode(password),
                    role.name(),
                    phone,
                    college,
                    grade,
                    qq,
                    current.id(),
                    current.id()
            );
            requireOne(inserted, "成员创建失败，请重试");
        } catch (DuplicateKeyException ex) {
            throw ApiException.badRequest("学号已存在");
        } catch (DataAccessException ex) {
            // SQLite unique violations may not be translated to DuplicateKeyException.
            if (ex.getMostSpecificCause() instanceof SQLiteException sqlite
                    && sqlite.getResultCode() == SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE) {
                throw ApiException.badRequest("学号已存在");
            }
            throw ex;
        }
        UserSummary created = users.findActiveByStudentNo(studentNo).orElseThrow();
        logs.log("CREATE_USER", "users", created.id(), null, created, "新增成员");
        return created;
    }

    @Transactional
    public ImportResult importMembers(MultipartFile file) {
        return importMembers(file, null);
    }

    @Transactional
    public ImportResult importMembers(MultipartFile file, String previewToken) {
        AuthUser current = AuthContext.current();
        RolePermissionPolicy.require(current.role(),
                RolePermissionPolicy.Permission.MEMBERS_MANAGE,
                "只有会长或管理员可以批量导入成员");
        ExcelImportPolicy.validateFile(file, "成员");

        try (InputStream input = file.getInputStream(); Workbook workbook = WorkbookFactory.create(input)) {
            Sheet sheet = workbook.getNumberOfSheets() == 0 ? null : workbook.getSheetAt(0);
            if (sheet == null) {
                throw ApiException.badRequest("Excel 文件没有工作表");
            }
            ValidatedImport prepared = validateImportSheet(sheet, current, new ExcelCellTextReader(workbook));
            if (confirmation != null) {
                confirmation.confirm(previewToken,"members",file,importPreview(prepared).token());
            } else if (previewToken != null && !previewToken.equals(importPreview(prepared).token())) {
                throw ApiException.conflict("成员数据或文件已变化，请重新校验预览后确认");
            }
            ImportResult result = applyImport(prepared, current);
            if (!result.errors().isEmpty()) {
                throw ApiException.badRequest(importFailureMessage("成员文件校验未通过", result.errors()));
            }
            logs.log("IMPORT_USERS", "users", null, null, result, "批量导入成员");
            return result;
        } catch (ApiException ex) {
            throw ex;
        } catch (DataAccessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badRequest("Excel 文件读取失败，请确认文件格式正确");
        }
    }

    @Transactional(readOnly = true)
    public ImportPreview previewImport(MultipartFile file) {
        AuthUser current = AuthContext.current();
        RolePermissionPolicy.require(current.role(), RolePermissionPolicy.Permission.MEMBERS_MANAGE,
                "只有会长或管理员可以批量导入成员");
        ExcelImportPolicy.validateFile(file, "成员");
        try (InputStream input = file.getInputStream(); Workbook workbook = WorkbookFactory.create(input)) {
            if (workbook.getNumberOfSheets() == 0) throw ApiException.badRequest("Excel 文件没有工作表");
            var preview = importPreview(validateImportSheet(workbook.getSheetAt(0), current, new ExcelCellTextReader(workbook)));
            if (confirmation == null) return preview;
            return new ImportPreview(preview.valid(),preview.created(),preview.updated(),preview.errorCount(),
                    preview.errors(),preview.changes(),confirmation.preview("members",file,preview.token()),preview.warnings());
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.badRequest("Excel 文件读取失败，请确认文件格式正确");
        }
    }

    private ImportPreview importPreview(ValidatedImport prepared) {
        List<ImportChange> changes = new ArrayList<>();
        StringBuilder revision = new StringBuilder(prepared.toString());
        int created = 0;
        int updated = 0;
        for (ValidatedImportMember member : prepared.members()) {
            Map<String, Object> before = member.existing() ? jdbc.queryForMap(
                    "SELECT id, name, phone, major, grade, qq, role, status, updated_at FROM users WHERE student_no = ?", member.studentNo()) : Map.of();
            revision.append(before);
            List<FieldChange> fields = new ArrayList<>();
            previewField(fields, "姓名", before.get("name"), member.name(), false);
            previewField(fields, "学院", before.get("major"), member.college(), false);
            previewField(fields, "年级", before.get("grade"), member.grade(), false);
            previewField(fields, "电话", before.get("phone"), member.phone(), true);
            previewField(fields, "QQ", before.get("qq"), member.qq(), true);
            if (member.existing()) updated++; else created++;
            changes.add(new ImportChange(member.studentNo(), member.name(), member.existing() ? "更新" : "新增", fields));
        }
        String token;
        try {
            token = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(revision.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
        return new ImportPreview(prepared.issues().isEmpty(), created, updated, prepared.skipped() - prepared.warnings().size(), prepared.issues(), changes, token, prepared.warnings());
    }

    private void previewField(List<FieldChange> fields, String label, Object rawBefore, String after, boolean sensitive) {
        String before = rawBefore == null ? "" : String.valueOf(rawBefore);
        if (after == null || before.equals(after)) return;
        fields.add(new FieldChange(label, sensitive ? (before.isBlank() ? "未填写" : "已填写") : before,
                sensitive ? "将更新" : after));
    }

    public record FieldChange(String field, String before, String after) {}
    public record ImportChange(String studentNo, String name, String action, List<FieldChange> fields) {}
    public record ImportPreview(boolean valid, int created, int updated, int errorCount, List<String> errors,
                                List<ImportChange> changes, String token, List<String> warnings) {}
    private record ValidatedImport(List<ValidatedImportMember> members, int skipped, List<String> issues, List<String> warnings) {}

    @Transactional
    public void updateProfile(ProfileRequest request) {
        AuthUser current = AuthContext.current();
        if (request.grade() != null && !request.grade().isBlank()) {
            throw ApiException.badRequest("年级只能由会长或管理员在成员管理中修改");
        }
        UserSummary before = users.findSummaryById(current.id())
                .orElseThrow(() -> ApiException.notFound("用户不存在"));
        String phone = UserInputPolicy.phone(request.phone());
        String college = UserInputPolicy.college(request.major());
        String qq = UserInputPolicy.qq(request.qq());
        int updated = jdbc.update("""
                UPDATE users
                SET phone = ?, major = ?, qq = ?, updated_by = ?, updated_at = datetime('now', 'localtime')
                WHERE id = ?
                """, phone, college, qq, current.id(), current.id());
        if (updated != 1) {
            throw ApiException.notFound("用户不存在");
        }
        UserSummary after = users.findSummaryById(current.id()).orElseThrow();
        logs.log("UPDATE_PROFILE", "users", current.id(), before, after, "修改个人资料");
    }

    @Transactional
    public UserSummary update(long id, UpdateUserRequest request) {
        AuthUser current = AuthContext.current();
        requireManageUsers();
        UserSummary before = users.findSummaryById(id).orElseThrow(() -> ApiException.notFound("用户不存在"));
        if (before.role() == Role.ADMIN && current.role() != Role.ADMIN) {
            throw ApiException.forbidden("只有管理员可以修改管理员账号");
        }
        if (versions != null) versions.check(before);
        Role targetRole = request.role() == null || request.role().isBlank() ? before.role() : parseRole(request.role());
        validateRoleAssignment(current.role(), before.role(), targetRole);
        AssessmentStatus disassembly = parseAssessmentStatus(request.disassemblyAssessment(), "拆机考核");
        AssessmentStatus reinstall = parseAssessmentStatus(request.osReinstallAssessment(), "重装系统考核");
        if (targetRole != Role.MEMBER) {
            requireEditableAssessments(targetRole, disassembly, reinstall);
            disassembly = AssessmentStatus.PASSED;
            reinstall = AssessmentStatus.PASSED;
        }
        String targetStatus = request.status() == null || request.status().isBlank() ? before.status() : request.status().trim().toUpperCase();
        if (!targetStatus.equals("ACTIVE") && !targetStatus.equals("DISABLED")) {
            throw ApiException.badRequest("账号状态只能是 ACTIVE 或 DISABLED");
        }
        protectAdminContinuity(current, before, targetRole, targetStatus);
        String name = UserInputPolicy.name(request.name() == null ? before.name() : request.name());
        String phone = UserInputPolicy.phone(request.phone() == null ? before.phone() : request.phone());
        String college = UserInputPolicy.college(request.major() == null ? before.major() : request.major());
        String grade = UserInputPolicy.grade(request.grade() == null ? before.grade() : request.grade());
        String qq = UserInputPolicy.qq(request.qq() == null ? before.qq() : request.qq());
        String reason = UserInputPolicy.reason(request.reason());
        int updated = jdbc.update("""
                UPDATE users
                SET name = ?, role = ?, status = ?, phone = ?, major = ?, grade = ?, qq = ?,
                    disassembly_assessment = COALESCE(?, disassembly_assessment),
                    os_reinstall_assessment = COALESCE(?, os_reinstall_assessment),
                    disabled_at = CASE WHEN ? = 'DISABLED' THEN COALESCE(disabled_at, datetime('now', 'localtime')) ELSE NULL END,
                    disabled_by = CASE WHEN ? = 'DISABLED' THEN ? ELSE NULL END,
                    updated_by = ?, updated_at = datetime('now', 'localtime')
                WHERE id = ?
                """,
                name,
                targetRole.name(),
                targetStatus,
                phone,
                college,
                grade,
                qq,
                disassembly == null ? null : disassembly.name(),
                reinstall == null ? null : reinstall.name(),
                targetStatus,
                targetStatus,
                current.id(),
                current.id(),
                id
        );
        requireOne(updated, "成员信息已经变化，请刷新后重试");
        TransactionCommitActions.runAfterCommit(() -> tokens.revokeUser(id));
        UserSummary after = users.findSummaryById(id).orElseThrow();
        logs.log("UPDATE_USER", "users", id, before, after, reason == null ? "修改成员信息" : reason);
        return after;
    }

    @Transactional
    public UserSummary updateAssessments(long id, AssessmentUpdateRequest request) {
        AuthUser current = AuthContext.current();
        requireManageUsers();
        AssessmentStatus disassembly = parseAssessmentStatus(request.disassemblyAssessment(), "拆机考核");
        AssessmentStatus reinstall = parseAssessmentStatus(request.osReinstallAssessment(), "重装系统考核");
        if (disassembly == null && reinstall == null) {
            throw ApiException.badRequest("至少提供一项考核状态");
        }
        String reason = UserInputPolicy.reason(request.reason());
        UserSummary before = users.findSummaryById(id).orElseThrow(() -> ApiException.notFound("用户不存在"));
        requireEditableAssessments(before.role(), disassembly, reinstall);
        if (versions != null) versions.check(before);
        return applyAssessmentChanges(current, before, disassembly, reinstall, reason == null ? "修改成员考核状态" : reason);
    }

    @Transactional(readOnly = true)
    public List<AssessmentMember> todayAssessmentMembers(LocalDate date) {
        requireConductAssessments();
        return users.todayAssessmentMembers(date).stream().map(AssessmentMember::of).toList();
    }

    @Transactional
    public AssessmentMember updateTodayAssessments(long id, LocalDate today, TodayAssessmentRequest request) {
        AuthUser current = AuthContext.current();
        requireConductAssessments();
        if (request.date() == null || request.disassemblyAssessment() == null || request.osReinstallAssessment() == null
                || request.previousDisassemblyAssessment() == null || request.previousOsReinstallAssessment() == null) {
            throw ApiException.badRequest("考核日期和两项考核状态均需提供");
        }
        if (!today.equals(request.date())) {
            throw ApiException.conflict("签到日期已变化，请刷新今日名单后重试");
        }
        UserSummary before = users.todayAssessmentMember(id, today)
                .orElseThrow(() -> ApiException.conflict("该成员已不在今日考核名单，请刷新后重试"));
        if (before.disassemblyAssessment() != request.previousDisassemblyAssessment()
                || before.osReinstallAssessment() != request.previousOsReinstallAssessment()) {
            throw ApiException.conflict("考核状态已被更新，请刷新名单后重试");
        }
        return AssessmentMember.of(applyAssessmentChanges(current, before, request.disassemblyAssessment(),
                request.osReinstallAssessment(), "部长登记技能考核"));
    }

    private void requireConductAssessments() {
        RolePermissionPolicy.require(AuthContext.current().role(), RolePermissionPolicy.Permission.SKILL_ASSESSMENT_CONDUCT,
                versions == null ? "技能考核登记仅供本机部长使用" : "仅部长可使用本入口登记技能考核");
    }

    private UserSummary applyAssessmentChanges(AuthUser current, UserSummary before, AssessmentStatus disassembly,
                                               AssessmentStatus reinstall, String reason) {
        AssessmentStatus nextDisassembly = disassembly == null ? before.disassemblyAssessment() : disassembly;
        AssessmentStatus nextReinstall = reinstall == null ? before.osReinstallAssessment() : reinstall;
        if (nextDisassembly == before.disassemblyAssessment() && nextReinstall == before.osReinstallAssessment()) {
            return before;
        }

        int updated = jdbc.update("""
                UPDATE users
                SET disassembly_assessment = ?, os_reinstall_assessment = ?,
                    updated_by = ?, updated_at = datetime('now', 'localtime')
                WHERE id = ? AND role = 'MEMBER'
                  AND disassembly_assessment = ? AND os_reinstall_assessment = ?
                """, nextDisassembly.name(), nextReinstall.name(), current.id(), before.id(),
                before.disassemblyAssessment().name(), before.osReinstallAssessment().name());
        requireOne(updated, "成员考核状态已经变化，请刷新后重试");
        UserSummary after = users.findSummaryById(before.id()).orElseThrow();
        logs.log("UPDATE_USER", "users", before.id(), before, after, reason);
        return after;
    }

    private AssessmentStatus parseAssessmentStatus(String value, String label) {
        if (value == null) return null;
        try {
            return AssessmentStatus.valueOf(value);
        } catch (IllegalArgumentException ex) {
            throw ApiException.badRequest(label + "只能是通过或未通过");
        }
    }

    private void requireEditableAssessments(Role role, AssessmentStatus disassembly, AssessmentStatus reinstall) {
        if (role != Role.MEMBER && (disassembly != null || reinstall != null)) {
            throw ApiException.badRequest("部长、会长和管理员的考核状态固定为通过");
        }
    }

    @Transactional
    public void resetPassword(long id, ResetPasswordRequest request) {
        AuthUser current = AuthContext.current();
        requireManageUsers();
        UserSummary target = users.findSummaryById(id).orElseThrow(() -> ApiException.notFound("用户不存在"));
        if (target.role() == Role.ADMIN && current.role() != Role.ADMIN) {
            throw ApiException.forbidden("只有管理员可以重置管理员密码");
        }
        if (webPasswords != null && current.role() != Role.ADMIN) {
            throw ApiException.forbidden("仅管理员可重置密码");
        }
        String password = request.newPassword();
        if (password == null || password.isBlank()) {
            password = initialPassword(target.studentNo(), target.name());
        } else {
            password = UserInputPolicy.password(password);
            if (webSecurity != null) webSecurity.current().validatePassword(password);
        }
        String reason = UserInputPolicy.reason(request.reason());
        int updated = jdbc.update("""
                UPDATE users
                SET password_hash = ?, must_change_password = 1, updated_by = ?, updated_at = datetime('now', 'localtime')
                WHERE id = ?
                """, passwordEncoder.encode(password), current.id(), id);
        requireOne(updated, "成员密码状态已经变化，请刷新后重试");
        TransactionCommitActions.runAfterCommit(() -> tokens.revokeUser(id));
        logs.log("RESET_PASSWORD", "users", id, Map.of("studentNo", target.studentNo()), Map.of("mustChangePassword", true),
                reason == null ? "重置密码" : reason);
    }

    @Transactional
    public void delete(long id, String reason) {
        AuthUser current = AuthContext.current();
        RolePermissionPolicy.require(current.role(),
                RolePermissionPolicy.Permission.MEMBERS_DELETE,
                "只有管理员可以删除成员");
        if (current.id() == id) {
            throw ApiException.badRequest("不能删除当前登录账号");
        }
        String normalizedReason = UserInputPolicy.reason(reason);
        if (normalizedReason == null) {
            throw ApiException.badRequest("删除成员必须填写原因");
        }
        int locked = jdbc.update("UPDATE users SET updated_at = updated_at WHERE id = ?", id);
        if (locked != 1) {
            throw ApiException.notFound("用户不存在或已被删除");
        }
        UserSummary target = users.findSummaryById(id).orElseThrow(() -> ApiException.notFound("用户不存在"));
        rejectDeletionWithHistory(id);
        BackupService.BackupItem safetyBackup = backups.create();
        int deleted = jdbc.update("DELETE FROM users WHERE id = ?", id);
        if (deleted != 1) {
            throw ApiException.notFound("用户不存在或已被删除");
        }
        logs.log("DELETE_USER", "users", id, target, Map.of("deleted", true),
                normalizedReason + "；删除前自动备份：" + safetyBackup.filename());
        TransactionCommitActions.runAfterCommit(() -> tokens.revokeUser(id));
    }

    private void rejectDeletionWithHistory(long id) {
        List<String> references = deletionHistory.findReferences(id);
        if (!references.isEmpty()) {
            throw ApiException.conflict(
                    "该成员已有" + String.join("、", references) + "，不能永久删除，请改为停用账号"
            );
        }
    }

    @Transactional
    public BulkStatusResult bulkStatus(BulkStatusRequest request) {
        AuthUser current = AuthContext.current();
        requireManageUsers();
        String reason = UserInputPolicy.reason(request.reason());
        SearchFilters filters = searchFilters(request.role(), request.statusFilter(), request.grade());
        List<Long> targetIds = request.ids() == null || request.ids().isEmpty()
                ? users.searchIds(request.keyword(), filters.role(), filters.status(), filters.grade())
                : request.ids();
        if (targetIds.isEmpty()) {
            throw ApiException.badRequest("请选择要处理的成员");
        }
        String targetStatus = request.status() == null ? "" : request.status().trim().toUpperCase();
        if (!targetStatus.equals("ACTIVE") && !targetStatus.equals("DISABLED")) {
            throw ApiException.badRequest("账号状态只能是 ACTIVE 或 DISABLED");
        }

        int unchanged = 0;
        int skipped = 0;
        List<String> issues = new ArrayList<>();
        Set<Long> seenIds = new LinkedHashSet<>();
        List<UserSummary> changes = new ArrayList<>();

        for (Long id : targetIds) {
            if (id == null || !seenIds.add(id)) {
                continue;
            }
            UserSummary target = users.findSummaryById(id).orElse(null);
            if (target == null) {
                skipped++;
                addBulkIssue(issues, "用户不存在：" + id);
                continue;
            }
            if (target.role() == Role.ADMIN && current.role() != Role.ADMIN) {
                skipped++;
                addBulkIssue(issues, target.name() + "：会长不能修改管理员账号");
                continue;
            }
            if (target.id() == current.id() && targetStatus.equals("DISABLED")) {
                skipped++;
                addBulkIssue(issues, target.name() + "：当前登录账号不会被批量停用");
                continue;
            }
            if (target.status().equals(targetStatus)) {
                unchanged++;
                continue;
            }
            changes.add(target);
        }

        BackupService.BackupItem safetyBackup = "DISABLED".equals(targetStatus) && !changes.isEmpty()
                ? backups.create()
                : null;
        List<Object[]> batchArgs = changes.stream()
                .map(target -> new Object[]{
                        targetStatus,
                        targetStatus,
                        targetStatus,
                        current.id(),
                        current.id(),
                        target.id()
                })
                .toList();
        int[] updateCounts = batchArgs.isEmpty()
                ? new int[0]
                : jdbc.batchUpdate("""
                        UPDATE users
                        SET status = ?,
                            disabled_at = CASE WHEN ? = 'DISABLED' THEN COALESCE(disabled_at, datetime('now', 'localtime')) ELSE NULL END,
                            disabled_by = CASE WHEN ? = 'DISABLED' THEN ? ELSE NULL END,
                            updated_by = ?, updated_at = datetime('now', 'localtime')
                        WHERE id = ?
                        """, batchArgs);
        if (updateCounts.length != changes.size()) {
            throw ApiException.badRequest("批量修改账号状态时返回的更新数量不正确");
        }
        for (int count : updateCounts) {
            if (count != 1 && count != Statement.SUCCESS_NO_INFO) {
                throw ApiException.badRequest("批量修改账号状态时有成员未成功更新");
            }
        }

        int updated = changes.size();
        BulkStatusResult result = new BulkStatusResult(updated, unchanged, skipped, issues, safetyBackup);
        logs.log("BULK_UPDATE_USER_STATUS", "users", null,
                Map.of("ids", seenIds, "targetStatus", targetStatus),
                result,
                bulkStatusReason(reason, safetyBackup));
        List<Long> changedUserIds = changes.stream().map(UserSummary::id).toList();
        TransactionCommitActions.runAfterCommit(() -> changedUserIds.forEach(tokens::revokeUser));
        return result;
    }

    private String bulkStatusReason(String reason, BackupService.BackupItem safetyBackup) {
        String text = reason == null ? "批量修改账号状态" : reason;
        return safetyBackup == null ? text : text + "；停用前自动备份：" + safetyBackup.filename();
    }

    private ValidatedImport validateImportSheet(Sheet sheet, AuthUser current, ExcelCellTextReader reader) {
        int headerRowIndex = findHeaderRow(sheet, reader);
        Map<String, Integer> columns = headerRowIndex >= 0
                ? readHeaderColumns(sheet.getRow(headerRowIndex), reader)
                : fallbackColumns();
        int startRow = headerRowIndex >= 0 ? headerRowIndex + 1 : 2;
        ExcelImportPolicy.validateRowCount(sheet, startRow, "成员");

        int skipped = 0;
        List<String> issues = new ArrayList<>();
        Set<String> seenStudentNos = new LinkedHashSet<>();
        List<ValidatedImportMember> validated = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (int i = startRow; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) {
                continue;
            }
            ImportCandidate candidate = readImportCandidate(row, columns, reader);
            if (candidate.isBlank()) {
                continue;
            }

            String studentNo;
            String name;
            String phone;
            String college;
            String grade;
            String qq;
            boolean existing;
            try {
                studentNo = UserInputPolicy.accountReference(candidate.studentNo());
                existing = userExists(studentNo);
                if (existing && userRole(studentNo) == Role.ADMIN && current.role() != Role.ADMIN) {
                    skipped++;
                    warnings.add("第 " + (i + 1) + " 行：管理员账号已跳过，未作修改");
                    continue;
                }
                if (!existing) studentNo = UserInputPolicy.newStudentNo(studentNo);
                name = UserInputPolicy.name(candidate.name());
                if (!existing && webPasswords != null) initialPassword(studentNo, name);
                phone = UserInputPolicy.phone(candidate.phone());
                college = UserInputPolicy.college(candidate.major());
                grade = UserInputPolicy.grade(candidate.grade());
                qq = UserInputPolicy.qq(reader.readExactIdentifier(row, columns.getOrDefault("qq", -1), "QQ"));
            } catch (ApiException ex) {
                skipped++;
                addImportIssue(issues, "第 " + (i + 1) + " 行：" + ex.getMessage());
                continue;
            }
            if (!seenStudentNos.add(studentNo)) {
                skipped++;
                addImportIssue(issues, "第 " + (i + 1) + " 行：学号在本次文件中重复");
                continue;
            }
            validated.add(new ValidatedImportMember(studentNo, name, phone, college, grade, qq, existing));
        }

        return new ValidatedImport(validated, skipped, issues, warnings);
    }

    private ImportResult applyImport(ValidatedImport prepared, AuthUser current) {
        List<ValidatedImportMember> validated = prepared.members();
        List<String> issues = prepared.issues();
        int skipped = prepared.skipped();
        if (!issues.isEmpty()) return new ImportResult(0, 0, skipped, issues);
        int created = 0;
        int updated = 0;
        for (ValidatedImportMember member : validated) {
            String studentNo = member.studentNo();
            String name = member.name();
            String phone = member.phone();
            String college = member.college();
            String grade = member.grade();
            String qq = member.qq();
            if (member.existing()) {
                int affected = jdbc.update("""
                        UPDATE users
                        SET name = ?, phone = COALESCE(?, phone), major = COALESCE(?, major),
                            grade = COALESCE(?, grade), qq = COALESCE(?, qq),
                            updated_by = ?, updated_at = datetime('now', 'localtime')
                        WHERE student_no = ?
                        """,
                        name,
                        phone,
                        college,
                        grade,
                        qq,
                        current.id(),
                        studentNo
                );
                requireOne(affected, "成员导入更新失败，请重试");
                updated++;
            } else {
                String password = initialPassword(studentNo, name);
                int affected = jdbc.update("""
                        INSERT INTO users (
                          student_no, name, password_hash, role, status, phone, major, grade, qq,
                          must_change_password, created_by, updated_by
                        )
                        VALUES (?, ?, ?, 'MEMBER', 'ACTIVE', ?, ?, ?, ?, 1, ?, ?)
                        """,
                        studentNo,
                        name,
                        passwordEncoder.encode(password),
                        phone,
                        college,
                        grade,
                        qq,
                        current.id(),
                        current.id()
                );
                requireOne(affected, "成员导入创建失败，请重试");
                created++;
            }
        }

        return new ImportResult(created, updated, skipped, issues, prepared.warnings());
    }

    private String importFailureMessage(String summary, List<String> issues) {
        return summary + "，未写入任何成员：" + String.join("；", issues);
    }

    private int findHeaderRow(Sheet sheet, ExcelCellTextReader reader) {
        int last = Math.min(sheet.getLastRowNum(), 9);
        for (int rowIndex = 0; rowIndex <= last; rowIndex++) {
            Row row = sheet.getRow(rowIndex);
            if (row == null) {
                continue;
            }
            boolean hasName = false;
            boolean hasStudentNo = false;
            for (int col = Math.max(row.getFirstCellNum(), 0); col < row.getLastCellNum(); col++) {
                String text = reader.read(row, col);
                if (text.contains("姓名")) {
                    hasName = true;
                }
                if (text.contains("学号")) {
                    hasStudentNo = true;
                }
            }
            if (hasName && hasStudentNo) {
                return rowIndex;
            }
        }
        return -1;
    }

    private Map<String, Integer> readHeaderColumns(Row row, ExcelCellTextReader reader) {
        Map<String, Integer> columns = new HashMap<>();
        if (row == null) {
            return fallbackColumns();
        }
        for (int col = Math.max(row.getFirstCellNum(), 0); col < row.getLastCellNum(); col++) {
            String header = reader.read(row, col).toLowerCase();
            if (header.contains("姓名")) {
                columns.putIfAbsent("name", col);
            }
            if (header.contains("学号")) {
                columns.putIfAbsent("studentNo", col);
            }
            if (header.contains("联系方式") || header.contains("手机号") || header.contains("手机") || header.contains("电话")) {
                columns.putIfAbsent("phone", col);
            }
            if (header.contains("学院")) {
                columns.putIfAbsent("major", col);
            }
            if (header.contains("年级")) {
                columns.putIfAbsent("grade", col);
            }
            if (header.contains("qq")) {
                columns.putIfAbsent("qq", col);
            }
        }
        if (!columns.containsKey("name") || !columns.containsKey("studentNo")) {
            return fallbackColumns();
        }
        columns.putIfAbsent("phone", -1);
        columns.putIfAbsent("major", -1);
        columns.putIfAbsent("grade", -1);
        columns.putIfAbsent("qq", -1);
        return columns;
    }

    private Map<String, Integer> fallbackColumns() {
        return Map.of(
                "name", 1,
                "major", 3,
                "grade", 4,
                "studentNo", 5,
                "phone", 8,
                "qq", -1
        );
    }

    private ImportCandidate readImportCandidate(Row row, Map<String, Integer> columns, ExcelCellTextReader reader) {
        return new ImportCandidate(
                cell(row, columns.get("studentNo"), reader),
                cell(row, columns.get("name"), reader),
                cell(row, columns.get("phone"), reader),
                cell(row, columns.get("major"), reader),
                cell(row, columns.get("grade"), reader),
                cell(row, columns.get("qq"), reader)
        );
    }

    private String cell(Row row, Integer index, ExcelCellTextReader reader) {
        if (row == null || index == null || index < 0) {
            return "";
        }
        return reader.read(row, index);
    }

    private boolean userExists(String studentNo) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE student_no = ?", Integer.class, studentNo);
        return count != null && count > 0;
    }

    private Role userRole(String studentNo) {
        String role = jdbc.queryForObject("SELECT role FROM users WHERE student_no = ?", String.class, studentNo);
        return Role.valueOf(role);
    }

    private void addImportIssue(List<String> issues, String issue) {
        if (issues.size() < IMPORT_ISSUE_LIMIT) {
            issues.add(issue);
        }
    }

    private void addBulkIssue(List<String> issues, String issue) {
        if (issues.size() < IMPORT_ISSUE_LIMIT) {
            issues.add(issue);
        }
    }

    private void requireManageUsers() {
        RolePermissionPolicy.require(AuthContext.current().role(),
                RolePermissionPolicy.Permission.MEMBERS_MANAGE,
                "无权管理成员");
    }

    private void requireCreateUsers() {
        RolePermissionPolicy.require(AuthContext.current().role(),
                RolePermissionPolicy.Permission.MEMBERS_MANAGE,
                "无权新增成员");
    }

    private void validateRoleAssignment(Role operator, Role oldRole, Role newRole) {
        if (oldRole == null && newRole == Role.MEMBER
                && RolePermissionPolicy.allows(operator, RolePermissionPolicy.Permission.MEMBERS_MANAGE)) {
            return;
        }
        if (newRole == Role.ADMIN && operator != Role.ADMIN) {
            throw ApiException.forbidden("管理员只能由管理员任命");
        }
        if (oldRole == Role.ADMIN && operator != Role.ADMIN) {
            throw ApiException.forbidden("只有管理员可以调整管理员角色");
        }
        if ((newRole == Role.PRESIDENT || newRole == Role.MINISTER || newRole == Role.MEMBER)
                && !(operator == Role.PRESIDENT || operator == Role.ADMIN)) {
            throw ApiException.forbidden("无权调整该角色");
        }
    }

    private void protectAdminContinuity(AuthUser current, UserSummary before, Role targetRole, String targetStatus) {
        if (before.role() != Role.ADMIN) {
            return;
        }
        boolean roleChanged = targetRole != Role.ADMIN;
        boolean disabled = !"ACTIVE".equals(targetStatus);
        if (!roleChanged && !disabled) {
            return;
        }
        if (before.id() == current.id()) {
            throw ApiException.badRequest("不能停用或调整当前管理员账号的角色，请由另一名管理员操作");
        }
        Integer remainingActiveAdmins = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM users
                WHERE role = 'ADMIN' AND status = 'ACTIVE' AND id <> ?
                """, Integer.class, before.id());
        if (remainingActiveAdmins == null || remainingActiveAdmins == 0) {
            throw ApiException.badRequest("系统必须保留至少一个启用的管理员账号");
        }
    }

    private Role parseRole(String value) {
        try {
            return Role.valueOf(value.trim().toUpperCase());
        } catch (Exception ex) {
            throw ApiException.badRequest("角色不合法");
        }
    }

    private SearchFilters searchFilters(String role, String status, String grade) {
        String normalizedRole = null;
        if (role != null && !role.isBlank()) {
            normalizedRole = parseRole(role).name();
        }
        String normalizedStatus = null;
        if (status != null && !status.isBlank()) {
            normalizedStatus = status.trim().toUpperCase();
            if (!normalizedStatus.equals("ACTIVE") && !normalizedStatus.equals("DISABLED")) {
                throw ApiException.badRequest("账号状态只能是 ACTIVE 或 DISABLED");
            }
        }
        return new SearchFilters(normalizedRole, normalizedStatus, UserInputPolicy.grade(grade));
    }

    public record CreateUserRequest(String studentNo, String name, String role, String phone, String major, String grade, String qq) {
    }

    public record UpdateUserRequest(String name, String role, String status, String phone, String major, String grade,
                                    String qq, String reason, String disassemblyAssessment, String osReinstallAssessment) {
        public UpdateUserRequest(String name, String role, String status, String phone, String major, String grade,
                                 String qq, String reason) {
            this(name, role, status, phone, major, grade, qq, reason, null, null);
        }
    }

    public record ProfileRequest(String phone, String major, String grade, String qq) {
    }

    public record AssessmentUpdateRequest(String disassemblyAssessment, String osReinstallAssessment, String reason) {
    }

    public record TodayAssessmentRequest(LocalDate date, AssessmentStatus disassemblyAssessment,
                                         AssessmentStatus osReinstallAssessment,
                                         AssessmentStatus previousDisassemblyAssessment,
                                         AssessmentStatus previousOsReinstallAssessment) {
    }

    public record AssessmentMember(long id, String name, String studentNo,
                                   AssessmentStatus disassemblyAssessment, AssessmentStatus osReinstallAssessment) {
        private static AssessmentMember of(UserSummary member) {
            return new AssessmentMember(member.id(), member.name(), member.studentNo(),
                    member.disassemblyAssessment(), member.osReinstallAssessment());
        }
    }

    public record ResetPasswordRequest(String newPassword, String reason) {
    }

    public record DeleteUserRequest(String reason) {
    }

    public record BulkStatusRequest(List<Long> ids, String keyword, String role, String statusFilter, String grade, String status, String reason) {
    }

    public record BulkStatusResult(int updated, int unchanged, int skipped, List<String> errors, BackupService.BackupItem safetyBackup) {
    }

    public record ImportResult(int created, int updated, int skipped, List<String> errors, List<String> warnings) {
        public ImportResult(int created, int updated, int skipped, List<String> errors) {
            this(created, updated, skipped, errors, List.of());
        }
    }

    private record ValidatedImportMember(String studentNo, String name, String phone, String college,
                                        String grade, String qq, boolean existing) {
    }

    private record ImportCandidate(String studentNo, String name, String phone, String major, String grade, String qq) {
        boolean isBlank() {
            return studentNo.isBlank() && name.isBlank() && phone.isBlank() && major.isBlank() && grade.isBlank() && qq.isBlank();
        }
    }

    private record SearchFilters(String role, String status, String grade) {
    }
}
