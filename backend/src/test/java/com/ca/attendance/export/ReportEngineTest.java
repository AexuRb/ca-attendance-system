package com.ca.attendance.export;

import com.ca.attendance.common.ApiException;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.util.*;
import static com.ca.attendance.export.ReportEngine.*;
import static org.junit.jupiter.api.Assertions.*;

class ReportEngineTest {
    static Config example() {
        return new Config("stats","detail","CURRENT_TERM","","",
                List.of(new Condition("attendanceHours","lt",List.of("10"))),false,
                List.of("name","studentNo","attendanceCount","trainingCount","attendanceHours"),
                Map.of("attendanceHours","值班小时"),List.of(new Sort("attendanceHours",false),new Sort("studentNo",false)),
                "时长检查",false,false,true,"");
    }
    @Test void includesZeroWithoutMultiplyingSessionsAndRetainsStudentNumber() throws Exception {
        var members=List.<Map<String,Object>>of(Map.of("memberId",1,"studentNo","001","name","甲"),
                Map.of("memberId",2,"studentNo","002","name","乙"),Map.of("memberId",3,"studentNo","003","name","丙"));
        var duties=List.<Map<String,Object>>of(Map.of("memberId",1,"effectiveStatus","有效","validHours",2.5),
                Map.of("memberId",1,"effectiveStatus","有效","validHours",4),
                Map.of("memberId",1,"effectiveStatus","无效","validHours",6),
                Map.of("memberId",2,"effectiveStatus","有效","validHours",10));
        var session=Map.<String,Object>of("memberId",1,"studentNo","001","durationHours",2);
        var data=summary(members,duties,List.of(session,session,session));
        var config=example();
        var result=run(config,false,data);
        assertEquals(2,result.totalRows());
        assertEquals("003",result.preview().rows().getFirst().get(1));
        assertThrows(ApiException.class,()->run(config,false,List.of()).check(result.revision()));
        try (var workbook=WorkbookFactory.create(new ByteArrayInputStream(excel(config,result)))) {
            var sheet=workbook.getSheetAt(0);
            assertEquals("值班小时",sheet.getRow(0).getCell(4).getStringCellValue());
            assertEquals("001",sheet.getRow(2).getCell(1).getStringCellValue());
            assertEquals(2,sheet.getRow(2).getCell(2).getNumericCellValue());
            assertEquals(3,sheet.getRow(2).getCell(3).getNumericCellValue());
            assertEquals(6.5,sheet.getRow(3).getCell(4).getNumericCellValue());
        }
    }
    @Test void detailAndAggregateFiltersHaveSeparateStages() {
        var c=new Config("training","session","ALL","","",List.of(
                new Condition("sessionId","in",List.of("1","3")),new Condition("count","lte",List.of("1"))),
                false,List.of("sessionId","count"),Map.of(),List.of(),"培训",false,false,false,"");
        var result=run(c,true,List.of(Map.of("sessionId",1), Map.of("sessionId",2),
                Map.of("sessionId",3,"studentNo","1"),Map.of("sessionId",3,"studentNo","2")));
        assertEquals(List.of(List.of(1,0)),result.rows());
    }
}
