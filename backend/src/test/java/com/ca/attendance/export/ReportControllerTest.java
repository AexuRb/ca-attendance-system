package com.ca.attendance.export;

import com.ca.attendance.auth.*;
import com.ca.attendance.common.*;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.settings.*;
import com.ca.attendance.stats.StatsService;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static com.ca.attendance.export.ReportEngine.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportControllerTest {
    final JdbcTemplate jdbc=mock(JdbcTemplate.class);
    final OperationLogService logs=mock(OperationLogService.class);
    final WebSettingsStore store=mock(WebSettingsStore.class);
    final ReportTemplates templates=new ReportTemplates(store);
    final WebSecurityPolicy security=mock(WebSecurityPolicy.class);
    final ObjectMapper json=new ObjectMapper();

    void as(Role role) { AuthContext.set(new AuthUser(1,"001","示例",role,Instant.now().plusSeconds(60))); }
    @AfterEach void clear() { AuthContext.clear(); }
    ReportController controller(JdbcTemplate database) {
        var calendar=mock(AcademicCalendar.class);
        when(calendar.read()).thenReturn(new WebSettingsStore.Versioned<>("0",new AcademicCalendar.Terms(List.of())));
        var source=new CustomExportService(database,logs,mock(StatsService.class));
        org.springframework.test.util.ReflectionTestUtils.setField(source,"calendar",calendar);
        return new ReportController(source,templates,calendar,security,Clock.systemUTC(),
                TransactionOperations.withoutTransaction(),logs,database);
    }
    Config config(String source,String group,List<String> fields) {
        return new Config(source,group,"ALL","","",List.of(),false,fields,Map.of(),List.of(),"报表",false,false,false,"");
    }
    @ParameterizedTest @EnumSource(Role.class)
    void directAccess(Role role) throws Exception {
        as(role);
        var mvc=MockMvcBuilders.standaloneSetup(controller(jdbc)).setControllerAdvice(new GlobalExceptionHandler()).build();
        boolean manager=role==Role.ADMIN || role==Role.PRESIDENT;
        var url="/api/exports/reports/";
        mvc.perform(get(url+"options")).andExpect(manager?status().isOk():status().isForbidden());
        for(String path:List.of("preview","excel")) {
            for(String source:List.of("members","logs")) {
                boolean allowed=source.equals("members")?manager:role==Role.ADMIN;
                var body=new ReportController.Request(config(source,"detail",List.of(source.equals("members")?"name":"actionType")),null);
                mvc.perform(post(url+path).contentType("application/json").content(json.writeValueAsBytes(body)))
                        .andExpect(allowed?status().isOk():status().isForbidden());
            }
        }
        if (role==Role.ADMIN) verify(security,times(2)).requireRecentVerification();
        if (!manager) verifyNoInteractions(logs);
    }

    @Test void privateAndSharedRecheckPrivileges() {
        as(Role.ADMIN);
        var item=new ReportTemplates.Template(UUID.randomUUID().toString(),"私有",config("members","detail",List.of("lastLoginAt")),null);
        var library=new ReportTemplates.Library(List.of(item));
        ReportTemplates.validateRestore("web.reports.1",library);
        assertThrows(ApiException.class,()->ReportTemplates.validateRestore("web.reports.shared",library));
        when(store.read(eq("web.reports.1"),eq(ReportTemplates.Library.class),any()))
                .thenReturn(new WebSettingsStore.Versioned<>("v",library));
        assertEquals(1,templates.read(false).value().items().size());
        as(Role.PRESIDENT);
        assertTrue(templates.read(false).value().items().isEmpty());
        assertThrows(ApiException.class,()->templates.change(false,new ReportTemplates.Change("old",item.id(),"x",item.config(),null,true)));
        assertThrows(ApiException.class,()->templates.change(false,new ReportTemplates.Change("v",item.id(),"x",item.config(),null,true)));
    }

    @Test void auditFailureRequestsRollbackOfTemplateChange() throws Exception {
        as(Role.ADMIN);
        var db=mock(javax.sql.DataSource.class);
        var connection=mock(java.sql.Connection.class);
        when(db.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        var target=new ReportTemplates(new WebSettingsStore(jdbc,json,logs));
        var proxy=new ProxyFactory(target);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(db),
                new AnnotationTransactionAttributeSource()));
        var service=(ReportTemplates)proxy.getProxy();
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1);
        doThrow(new IllegalStateException("audit")).when(logs).log(eq("UPDATE_WEB_SETTING"),eq("app_settings"),
                isNull(),eq("0"),any(),eq("web.reports.shared"));
        var change=new ReportTemplates.Change("0",null,"共享报表",ReportEngineTest.example(),null,false);
        assertThrows(IllegalStateException.class,()->service.change(true,change));
        verify(jdbc).update(contains("INSERT INTO app_settings"),any(Object[].class));
        verify(connection).rollback();
        verify(connection,never()).commit();
    }

    @Test void confirmOnlySameFileTargetOperatorAndStateOnce() {
        as(Role.ADMIN);
        var guard=new ImportConfirmation(jdbc,Clock.systemUTC());
        var f=new MockMultipartFile("file",new byte[]{1});
        var token=guard.preview("training/1",f,"hours=2");
        assertThrows(ApiException.class,()->guard.confirm(token,"training/2",f,"hours=2"));
        assertThrows(ApiException.class,()->guard.confirm(token,"training/1",f,"hours=3"));
        assertThrows(ApiException.class,()->guard.confirm(token,"training/1",new MockMultipartFile("file",new byte[]{2}),"hours=2"));
        AuthContext.set(new AuthUser(2,"002","乙",Role.ADMIN,Instant.now().plusSeconds(60)));
        assertThrows(ApiException.class,()->guard.confirm(token,"training/1",f,"hours=2"));
        verifyNoInteractions(jdbc);
        as(Role.ADMIN);
        when(jdbc.update(anyString(),any(Object[].class))).thenReturn(1,0);
        guard.confirm(token,"training/1",f,"hours=2");
        assertThrows(ApiException.class,()->guard.confirm(token,"training/1",f,"hours=2"));
    }

    // Explicit opt-in. No Spring startup, automatic migration, log table writes or member data in output.
    @Test @EnabledIfSystemProperty(named="reports.existing.readonly",matches="true")
    void readExistingAndRoundTripEveryLayout() throws Exception {
        var path=Path.of("../data/attendance.db").toRealPath();
        assertTrue(Files.isRegularFile(path));
        var db=new JdbcTemplate(new DriverManagerDataSource("jdbc:sqlite:"+path.toUri()+"?mode=ro&immutable=1"));
        var reports=controller(db);
        as(Role.ADMIN);
        for (var l:layouts(true)) {
            var c=config(l.source(),l.group(),l.fields().stream().map(Field::id).toList());
            var v=reports.preview(new ReportController.Request(c,null));
            var bytes=reports.file(new ReportController.Request(c,v.revision())).getBody();
            try(var book=WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
                var sheet=book.getSheetAt(0);
                assertEquals(v.totalRows(),sheet.getLastRowNum(),l.source()+"/"+l.group());
                assertEquals(v.headers().size(),sheet.getRow(0).getLastCellNum());
            }
        }
        var source=new CustomExportService(db,logs,new StatsService(db,logs));
        var from=LocalDate.of(2026,1,1);
        var to=from.plusYears(1).minusDays(1);
        var dates=Map.of("from",from.toString(),"to",to.toString());
        var combined=summary(source.reportRows("members",Map.of()),source.reportRows("attendance",dates),
                source.reportRows("training",dates));
        var standard=new StatsService(db,logs).summary(from,to);
        assertEquals(standard.stream().mapToInt(StatsService.SummaryItem::attendanceCount).sum(),
                combined.stream().mapToInt(row->(Integer) row.get("attendanceCount")).sum());
        assertEquals(standard.stream().mapToInt(StatsService.SummaryItem::trainingCount).sum(),
                combined.stream().mapToInt(row->(Integer) row.get("trainingCount")).sum());
        for (var item:standard) {
            var row=combined.stream().filter(m->((Number)m.get("memberId")).longValue()==item.userId()).findFirst().orElseThrow();
            assertEquals(0,item.totalHours().compareTo((java.math.BigDecimal)row.get("totalHours")));
        }
        var query=config("members","detail",List.of("name"));
        as(Role.PRESIDENT);
        assertEquals(db.queryForObject("SELECT COUNT(*) FROM users WHERE role<>'ADMIN'",Integer.class),
                reports.preview(new ReportController.Request(query,null)).totalRows());
    }
}
