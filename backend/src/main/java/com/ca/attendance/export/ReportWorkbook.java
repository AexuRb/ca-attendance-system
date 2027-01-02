package com.ca.attendance.export;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.util.CellRangeAddress;
import static org.apache.poi.ss.util.CellReference.convertNumToColString;
import org.apache.poi.ss.util.WorkbookUtil;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.ca.attendance.export.CustomExportService.*;

final class ReportWorkbook {
    private ReportWorkbook(){}
    private static CellStyle tint(Workbook book,CellStyle base,IndexedColors color) {
        var style=book.createCellStyle();style.cloneStyleFrom(base);
        style.setFillForegroundColor(color.getIndex());
        style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return style;
    }
    private static void merged(Row row,int first,int last,String value,CellStyle style) {
        var c=row.createCell(first);c.setCellValue(value);c.setCellStyle(style);
        if(last>first)row.getSheet().addMergedRegion(new CellRangeAddress(row.getRowNum(),row.getRowNum(),first,last));
    }
    // Only generated ledger columns can contain formulas. Keep cached values for viewers without recalculation.
    private static void ledgerFormula(Cell cell, int first, int header, boolean subtotal, boolean grouped) {
        int row=cell.getRowIndex()+1;
        String start=convertNumToColString(first),end=convertNumToColString(cell.getColumnIndex()-1);
        String range=start+row+":"+end+row;
        if(subtotal)cell.setCellFormula("IF(COUNT("+range+")=0,\"\",SUM("+range+"))");
        else if(grouped)cell.setCellFormula("SUMIF("+start+"$"+header+":"+end+"$"+header+",\"周小计\","+range+")");
        else cell.setCellFormula("SUM("+range+")");
    }
    static byte[] write(ReportEngine.Config config,List<ReportBooks.Tab> tabs) {
        return workbookBytes(book->{
            var o=config.output();
            boolean ledger=Set.of("weekly","monthly","semester").contains(o.kind());
            if(ledger)book.setForceFormulaRecalculation(true);
            var title=titleStyle(book);title.setAlignment(HorizontalAlignment.CENTER);
            var head=headerStyle(book);head.setWrapText(true);
            var body=textStyle(book);body.setAlignment(HorizontalAlignment.CENTER);
            var green=tint(book,body,IndexedColors.LIGHT_TURQUOISE);
            var orange=tint(book,body,IndexedColors.LIGHT_YELLOW);
            var red=tint(book,body,IndexedColors.ROSE);
            var subtotal=tint(book,body,IndexedColors.LIGHT_CORNFLOWER_BLUE);
            for(var t:tabs) {
                String name=WorkbookUtil.createSafeSheetName(t.name()).trim();
                if(name.isEmpty())name="报表";
                String original=name;
                for(int i=2;book.getSheet(name)!=null;i++)name=original.substring(0,Math.min(25,original.length()))+" "+i;
                Sheet sheet=book.createSheet(name);
                int width=t.headers().size(),next=0;
                int titleEnd=width>16?7:width-1;
                boolean matrix=ledger&&t.headers().getLast().equals("总计");
                int firstValue=o.numbered()?3:2;
                sheet.setFitToPage(true);sheet.setHorizontallyCenter(true);
                var print=sheet.getPrintSetup();print.setPaperSize(PrintSetup.A4_PAPERSIZE);
                print.setLandscape(o.orientation().equals("landscape")||o.orientation().equals("auto")&&(width>6||o.kind().equals("week")));
                print.setFitWidth((short)(width>16?0:1));print.setFitHeight((short)0);
                if(config.title()){
                    var row=sheet.createRow(next++);row.setHeightInPoints(32);
                    String text=o.heading().isBlank()?config.filename():o.heading();
                    if(tabs.size()>1&&!text.endsWith(t.name()))text+=" · "+t.name();
                    merged(row,0,titleEnd,text,title);
                }
                String note=t.note();
                if(config.timestamp())note+="　导出时间 "+LocalDateTime.now(ZoneId.of("Asia/Shanghai")).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
                if(!note.isBlank()){
                    var row=sheet.createRow(next++);row.setHeightInPoints(Math.min(130,22+18*(note.length()/Math.max(width*7,10))));
                    merged(row,0,titleEnd,note,body);
                }
                if(!t.bands().isEmpty()) {
                    var band=sheet.createRow(next++);band.setHeightInPoints(34);
                    for(int i=0;i<width;){
                        int end=i;
                        var text=t.bands().get(i);
                        if(!text.isEmpty()&&!t.name().equals("培训台账"))while(end+1<width&&text.equals(t.bands().get(end+1)))end++;
                        merged(band,i,end,text,head);i=end+1;
                    }
                }
                var header=sheet.createRow(next++);header.setHeightInPoints(28);
                int frozen=0;
                for(int i=0;i<width;i++){
                    String label=t.headers().get(i);
                    merged(header,i,i,label,head);
                    if(i==frozen&&Set.of("序号","学号","姓名","时间").contains(label)&&i+1<width)frozen++;
                    int size=o.autoWidth()?Math.max(13,label.length()*2+4):19;
                    if(o.autoWidth())for(var row:t.rows()){
                        var value=row.get(i);
                        if(value!=null)size=Math.max(size,Math.min(46,Objects.toString(value).length()*(value instanceof Number?1:2)+4));
                        if(size>=46)break;
                    }
                    sheet.setColumnWidth(i,256*Math.min(size,56));
                }
                if(o.freeze())sheet.createFreezePane(frozen,next);
                sheet.setRepeatingRows(CellRangeAddress.valueOf("1:"+next));
                if(frozen>0)sheet.setRepeatingColumns(new CellRangeAddress(-1,-1,0,frozen-1));
                for(int i=0;i<t.rows().size()+(t.totals().isEmpty()?0:1);i++){
                    boolean total=i==t.rows().size();
                    var values=total?t.totals():t.rows().get(i);
                    var row=sheet.createRow(next++);
                    int lines=1,weekStart=firstValue;
                    for(int j=0;j<width;j++){
                        var cell=row.createCell(j); Object value=values.get(j);
                        boolean weeklySum=t.headers().get(j).equals("周小计");
                        if(matrix && j>firstValue && (weeklySum || j==width-1)) {
                            ledgerFormula(cell,weeklySum?weekStart:firstValue,header.getRowNum()+1,weeklySum,!t.bands().isEmpty());
                            weekStart=j+1;
                            if(value==null)value="";
                        }
                        setCellValue(cell,value);
                        String text=Objects.toString(value,"");
                        if(value instanceof String)lines=Math.max(lines,text.split("\n",-1).length+text.length()*2/Math.max(1,sheet.getColumnWidth(j)/256));
                        CellStyle style=total?head:Set.of("周小计","总计").contains(t.headers().get(j))?subtotal:body;
                        if((o.kind().equals("skills")||o.kind().equals("overview")) && Set.of("拆机考核","系统重装考核","考核结果").contains(t.headers().get(j)))
                            style=switch(text){case "通过","全部通过"->green;case "部分通过"->orange;case "均未通过","未通过"->red;default->style;};
                        cell.setCellStyle(style);
                    }
                    row.setHeightInPoints(Math.min(400,Math.max(o.kind().equals("week")?52:23,lines*17)));
                }
            }
        });
    }
}
