package com.ca.attendance.auth;

import com.ca.attendance.common.Role;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.log.AuditKinds;
import com.ca.attendance.user.UserDeletionHistoryGuard;
import com.ca.attendance.log.OperationLogQueryService;
import com.ca.attendance.log.OperationLogService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;
import static org.mockito.Mockito.*;

/** 仅读取指定的已有库，导出使用内存工作簿和模拟审计写入。 */
@EnabledIfSystemProperty(named = "workspace.existing.readonly", matches = "true")
class WebLoginHistoryTest {
    @Test void oldAndNewLoginsShareOneFilterWithoutInventingSessions() throws Exception {
        var path = Path.of("../data/attendance.db").toRealPath();
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:sqlite:" + path.toUri() + "?mode=ro"));
        var admins = db.query("""
                SELECT id,student_no,name FROM users WHERE role='ADMIN' AND status='ACTIVE'
                AND must_change_password=0 LIMIT 1
                """, (rs,n) -> new AuthUser(rs.getLong(1),rs.getString(2),rs.getString(3),Role.ADMIN,Instant.MAX));
        assumeFalse(admins.isEmpty());
        var user = admins.getFirst();
        var tokens = new TokenService(1);
        var token = tokens.issue(user.id(),user.studentNo(),user.name(),user.role());
        var request = mock(HttpServletRequest.class);
        when(request.getCookies()).thenReturn(new Cookie[]{new Cookie(WebCookies.NAME,token)});
        var env = new StandardEnvironment();
        env.setActiveProfiles("web");
        var exports = new OperationLogQueryService(db, mock(OperationLogService.class), env);
        var audit = new WebAudit(db,tokens,exports);
        AuthContext.set(user);
        try {
            var old = new WebAuthController(null,tokens,null,db,null,null,null).history(null,10);
            var mine = audit.history(Map.of(),1,request);
            assertEquals(mine.items().stream().map(WebAudit.Row::action).toList(),
                    old.stream().map(e -> e.get("action_type")).toList());

            var failures = Map.of("tab","LOGIN","keyword","登录失败");
            var found = audit.list(failures,1,request);
            var byResult = audit.list(Map.of("tab","LOGIN","result","FAILURE"),1,request);
            assertEquals(byResult.total(),found.total());
            assertEquals(byResult.items().stream().map(WebAudit.Row::id).toList(),
                    found.items().stream().map(WebAudit.Row::id).toList());
            if (found.total()>0 && found.total()<=1000) {
                int count = Math.toIntExact(found.total());
                assertThrows(ApiException.class, () -> audit.export(failures,found.snapshot(),count-1));
                var file = audit.export(failures,found.snapshot(),count);
                try (var book = WorkbookFactory.create(new ByteArrayInputStream(file.getBody()))) {
                    var sheet = book.getSheet("登录日志");
                    assertEquals(count,sheet.getLastRowNum());
                    assertEquals(13,sheet.getRow(0).getLastCellNum());
                    for (int i=1;i<=count;i++) {
                        assertEquals("失败",sheet.getRow(i).getCell(4).getStringCellValue());
                        assertTrue(sheet.getRow(i).getCell(11).getStringCellValue().isEmpty());
                    }
                }
            }

            var filters = Map.of("tab","ALL","action","WEB_LOGIN_SUCCESS");
            var first = audit.list(filters,1,request);
            assertTrue(first.actions().stream().noneMatch(a -> a.startsWith("LOCAL_LOGIN_") || a.startsWith("REMOTE_LOGIN_")));
            var ids = db.queryForList("""
                    SELECT id FROM operation_logs WHERE action_type IN
                    ('LOGIN','LOCAL_LOGIN_SUCCESS','REMOTE_LOGIN_SUCCESS','WEB_LOGIN_SUCCESS')
                    ORDER BY created_at DESC,id DESC
                    """, Long.class);
            assertEquals(ids.size(),first.total());
            var legacy = db.queryForList("""
                    SELECT id FROM operation_logs WHERE action_type IN ('LOCAL_LOGIN_SUCCESS','REMOTE_LOGIN_SUCCESS')
                    ORDER BY created_at DESC,id DESC LIMIT 1
                    """, Long.class);
            assumeFalse(legacy.isEmpty());
            int index = ids.indexOf(legacy.getFirst());
            var row = audit.list(filters,index/10+1,request).items().get(index%10);
            assertEquals(legacy.getFirst().longValue(),row.id());
            assertEquals("",row.state());
            assertNull(row.ended());
            if (first.total() <= 1000) {
                var file = audit.export(Map.of("tab","LOGIN","result","SUCCESS"),first.snapshot(),ids.size());
                try (var book = WorkbookFactory.create(new ByteArrayInputStream(file.getBody()))) {
                    var sheet = book.getSheet("登录日志");
                    assertEquals(ids.size(),sheet.getLastRowNum());
                    var historical = sheet.getRow(index+1);
                    assertEquals("成功",historical.getCell(4).getStringCellValue());
                    for (int col=9;col<=12;col++) assertTrue(historical.getCell(col).getStringCellValue().isEmpty());
                    for (int i=0; i<first.items().size(); i++) {
                        var item = first.items().get(i);
                        if (item.ended()==null) continue;
                        var ended = sheet.getRow(i+1);
                        assertEquals(item.state(),ended.getCell(9).getStringCellValue());
                        assertEquals(item.ended(),ended.getCell(10).getStringCellValue());
                        assertFalse(ended.getCell(11).getStringCellValue().isEmpty());
                        assertEquals(item.endReason(),ended.getCell(12).getStringCellValue());
                    }
                }
            }
            var bytes = exports.exportSelected(legacy).bytes();
            try (var workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                var exported = workbook.getSheetAt(0).getRow(1);
                assertEquals("WEB_LOGIN_SUCCESS",row.action());
                assertEquals("登录成功",exported.getCell(2).getStringCellValue());
                assertFalse(exported.getCell(4).getStringCellValue().matches(".*(本机|远程).*"));
            }
        } finally {
            AuthContext.clear();
        }
    }

    @Test void failedAttemptsAreNotActionsByTheTargetAccount() throws Exception {
        var path = Path.of("../data/attendance.db").toRealPath();
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:sqlite:" + path.toUri() + "?mode=ro"));
        var env = new StandardEnvironment();
        env.setActiveProfiles("web");
        var guard = new UserDeletionHistoryGuard(db,env);
        var affected = db.queryForList("SELECT DISTINCT operator_user_id FROM operation_logs WHERE " +
                AuditKinds.FAILED_ATTEMPT + " AND operator_user_id IS NOT NULL", Long.class);
        assumeFalse(affected.isEmpty());
        // 这些账号可能同时有成功登录。用只读 CTE 隔离其真实失败记录，验证两种入口的区别。
        var failuresOnly = new JdbcTemplate(db.getDataSource()) {
            @Override public <T> T queryForObject(String sql, Class<T> type, Object... args) {
                return super.queryForObject("""
                        WITH operation_logs AS (SELECT * FROM main.operation_logs
                          WHERE target_type='authentication' AND (action_type GLOB '*_LOGIN_FAILURE' OR action_type GLOB '*_LOGIN_LOCKED')
                            AND coalesce(reason,'')<>'身份确认失败')
                        """ + sql, type, args);
            }
        };
        for (long id: affected) {
            assertTrue(new UserDeletionHistoryGuard(failuresOnly).findReferences(id).contains("操作日志"));
            assertFalse(new UserDeletionHistoryGuard(failuresOnly,env).findReferences(id).contains("操作日志"));
            boolean other = db.queryForObject("""
                    SELECT EXISTS(SELECT 1 FROM operation_logs WHERE operator_user_id=?
                        AND (target_type<>'authentication' OR reason='身份确认失败'
                            OR action_type NOT GLOB '*_LOGIN_FAILURE' AND action_type NOT GLOB '*_LOGIN_LOCKED'))
                    """, Boolean.class,id);
            assertEquals(other,guard.findReferences(id).contains("操作日志"));
            assertTrue(new UserDeletionHistoryGuard(db).findReferences(id).contains("操作日志"));
        }
    }
}
