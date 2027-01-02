package com.ca.attendance.export;

import com.ca.attendance.common.ApiException;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.util.*;
import static com.ca.attendance.export.ReportEngine.*;
import static org.junit.jupiter.api.Assertions.*;

class ReportBooksTest {
    private static Config config(String kind,String source,List<String> fields) {
        return new Config(source,"detail",source.equals("members")||source.equals("schedule")?"ALL":"CUSTOM",
                "2026-11-30","2026-12-06",List.of(),false,fields,Map.of(),List.of(),"报表",true,false,false,"",
                new Output(kind,true,source.equals("members"),false,true,true,true,"auto","测试表",source));
    }
    private static Result build(Config c,List<Map<String,Object>> rows) {
        return ReportBooks.build(c,true,Map.of(c.source(),rows),Map.of("from",c.from(),"to",c.to()),
                List.of(1,3),List.of("14:00-15:00","15:00-16:00"));
    }
    private Map<String,Object> duty(String no,String date,String status,int hours) {
        return Map.of("studentNo",no,"name","同名","dutyDate",date,"effectiveStatus",status,"validHours",hours);
    }
    @Test void extrasAndPositiveTotalsKeepOriginalExceptionsInDetails() throws Exception {
        Config c=config("semester","attendance",List.of("studentNo","validHours"));
        var raw=List.of(duty("001","2026-11-30","有效",2),duty("001","2026-12-01","有效",3),
                duty("001","2026-12-01","有效",1),duty("002","2026-12-02","有效",0),
                duty("003","2026-12-02","无效",10));
        var result=build(c,raw);
        assertEquals(4,result.sheets().size());
        assertEquals(1,result.totalRows());
        assertEquals(5,result.sheets().getLast().totalRows());
        assertEquals(List.of("学号","姓名","2026-11","2026-12","总计"),result.headers());
        assertThrows(ApiException.class,()->build(c,raw.subList(0,4)).check(result.revision()));
        try(var book=WorkbookFactory.create(new ByteArrayInputStream(excel(c,result)))){
            var row=book.getSheet("学期汇总").getRow(3);
            assertEquals("001",row.getCell(0).getStringCellValue());
            assertEquals(2,row.getCell(2).getNumericCellValue());
            assertEquals(4,row.getCell(3).getNumericCellValue());
            assertEquals(6,row.getCell(4).getNumericCellValue());
            var daily=book.getSheet("每日明细").getRow(4);
            assertEquals(4,daily.getCell(3).getNumericCellValue());
            assertEquals(6,daily.getCell(5).getNumericCellValue());
            assertEquals(6,daily.getCell(6).getNumericCellValue());
            daily.getCell(3).setCellValue(7);
            var evaluator=book.getCreationHelper().createFormulaEvaluator();
            assertEquals(9,evaluator.evaluate(daily.getCell(6)).getNumberValue());
            assertTrue(book.getSheet("每日明细").getPaneInformation().isFreezePane());
        }
    }
    @Test void weeklyLedgerNeedsFullWeekAndRecalculatesTotal() throws Exception {
        Config c=config("weekly","attendance",List.of("studentNo","validHours"));
        var input=List.of(duty("001","2026-11-30","有效",2));
        assertThrows(ApiException.class,()->ReportBooks.build(c,true,Map.of("attendance",input),Map.of(),List.of(1),List.of()));
        assertThrows(ApiException.class,()->build(config("monthly","attendance",c.fields()),input));
        try(var book=WorkbookFactory.create(new ByteArrayInputStream(excel(c,build(c,input))))){
            var row=book.getSheet("周台账").getRow(3);
            assertEquals("SUM(C4:D4)",row.getCell(4).getCellFormula());
            assertEquals(2,row.getCell(4).getNumericCellValue());
        }
    }
    @Test void zeroHoursAndMissingParticipationStayDistinctForSameDaySessions() throws Exception {
        Config c=config("trainingBook","training",List.of("name","durationHours"));
        var a=Map.<String,Object>of("studentNo","001","name","甲","trainingDate","2026-12-01","title","培训","sessionId",1,"durationHours",0);
        var b=Map.<String,Object>of("trainingDate","2026-12-01","title","培训","sessionId",2);
        var result=build(c,List.of(a,b));
        var matrix=result.sheets().get(1);
        assertEquals(1,matrix.totalRows());
        assertEquals(1,matrix.rows().getFirst().get(4));
        assertNull(matrix.rows().getFirst().get(3));
        try(var book=WorkbookFactory.create(new ByteArrayInputStream(excel(c,result)))){
            var row=book.getSheet("培训台账").getRow(4);
            assertEquals(0,row.getCell(2).getNumericCellValue());
            assertEquals(org.apache.poi.ss.usermodel.CellType.BLANK,row.getCell(3).getCellType());
            assertEquals(2,book.getSheet("场次汇总").getLastRowNum()-2);
        }
    }
    @Test void skillsAreMemberOnlyAndSplitByGradeAndMissingSkill() {
        Config c=config("skills","members",List.of("name","grade","assessment"));
        var result=build(c,List.of(Map.of("role","成员","name","甲","grade","2025级","disassembly","通过"),
                Map.of("role","成员","name","乙","grade","","disassembly","通过","reinstall","通过"),
                Map.of("role","部长","name","丙","grade","2024级")));
        assertEquals(2,result.totalRows());
        assertEquals(List.of(2,1,0,1,1,1),result.sheets().stream().map(ReportBooks.Tab::totalRows).toList());
        assertEquals("部分通过",result.rows().getFirst().getLast());
        assertEquals("未设置年级",result.sheets().getLast().name());
    }
    @Test void activeWeekPreservesEmptyPeriodsAndDistinctGroups() {
        var c=config("week","schedule",List.of("weekday","period"));
        var rows=List.<Map<String,Object>>of(
            Map.of("period","14:00-15:00","slotId",1,"name","甲","weekday","星期一","enabled","显示"),
            Map.of("period","14:00-15:00","slotId",2,"name","乙","weekday","星期一","enabled","显示"),
            Map.of("period","14:00-15:00","slotId",3,"name","丙","weekday","星期三","enabled","隐藏"));
        assertEquals(List.of(List.of("14:00-15:00","甲\n乙",""),List.of("15:00-16:00","","")),build(c,rows).rows());
    }
    @Test void templatesCannotCrossSourceOrAdminBoundary(){
        assertThrows(ApiException.class,()->validate(config("logs","members",List.of("name")),false));
        assertThrows(ApiException.class,()->validate(config("logs","logs",List.of("actionType")),false));
    }
}
