package com.ca.attendance.export;

import com.ca.attendance.common.ApiException;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;
import static com.ca.attendance.export.ReportBooks.*;

final class LedgerTabs {
    private LedgerTabs() {}
    private static final class Person {
        final String no,name;
        final Map<String,BigDecimal> hours=new HashMap<>();
        final Map<String,Integer> counts=new HashMap<>();
        Person(Map<String,Object> row) {no=str(row,"studentNo"); name=str(row,"name");}
        void add(String key,BigDecimal value) {
            hours.merge(key,value,BigDecimal::add);
            counts.merge(key,1,Integer::sum);
        }
    }
    private static void limit(long columns,long people) {
        if(columns>16000 || columns*Math.max(1,people)>950000) throw ApiException.badRequest("台账过大，请缩小统计范围");
    }
    static void duties(List<Tab> tabs,List<Map<String,Object>> data,String kind,boolean multi,
                       Map<String,String> range,List<Integer> weekdays) {
        LocalDate from,to;
        try {
            from=LocalDate.parse(range.getOrDefault("from",""));
            to=LocalDate.parse(range.getOrDefault("to",""));
        } catch(DateTimeException error) {
            throw ApiException.badRequest("请选择台账日期范围");
        }
        if(kind.equals("weekly") && (from.getDayOfWeek()!=DayOfWeek.MONDAY || !to.equals(from.plusDays(6))))
            throw ApiException.badRequest("周模板请选择完整的周一至周日");
        if(kind.equals("monthly") && (from.getDayOfMonth()!=1 || !to.equals(from.withDayOfMonth(from.lengthOfMonth()))))
            throw ApiException.badRequest("月模板请选择完整月份");
        if(from.isAfter(to)||ChronoUnit.DAYS.between(from,to)>3660)throw ApiException.badRequest("日期范围无效或过大");
        var people=new TreeMap<String,Person>();
        var extra=new HashSet<LocalDate>();
        LocalDate start=from.minusDays(from.getDayOfWeek().getValue()-1);
        for(var r:data) {
            if(!"有效".equals(r.get("effectiveStatus"))) continue;
            var date=LocalDate.parse(str(r,"dutyDate"));
            var hours=num(r,"validHours");
            extra.add(date);
            var person=people.computeIfAbsent(str(r,"studentNo"),k->new Person(r));
            person.add(date.toString(),hours);
            person.add(YearMonth.from(date).toString(),hours);
            person.add("week"+ChronoUnit.WEEKS.between(start,date),hours);
            person.add("total",hours);
        }
        people.values().removeIf(p->p.hours.get("total").signum()<=0);
        var dates=from.datesUntil(to.plusDays(1)).filter(d->weekdays.contains(d.getDayOfWeek().getValue())||extra.contains(d)).toList();
        var weeks=dates.stream().collect(Collectors.groupingBy(d->ChronoUnit.WEEKS.between(start,d),TreeMap::new,Collectors.toList()));
        var cols=new ArrayList<>(List.of("学号","姓名"));
        var bands=new ArrayList<>(List.of("",""));
        var keys=new ArrayList<String>();
        var weekNames=new ArrayList<String>();
        boolean weekly=kind.equals("weekly");
        for(var w:weeks.entrySet()) {
            LocalDate mon=start.plusWeeks(w.getKey());
            String label="第"+(w.getKey()+1)+"周（"+shortDate(mon.isBefore(from)?from:mon)+"—"+shortDate(mon.plusDays(6).isAfter(to)?to:mon.plusDays(6))+"）";
            weekNames.add(label);
            for(var d:w.getValue()) {
                cols.add("周"+"一二三四五六日".charAt(d.getDayOfWeek().getValue()-1)+"（"+shortDate(d)+"）");
                bands.add(label);keys.add(d.toString());
            }
            if(!weekly){cols.add("周小计");bands.add(label);keys.add("week"+w.getKey());}
        }
        cols.add("总计");bands.add("");keys.add("total");
        String name=weekly?"周台账":kind.equals("monthly")?"月台账":"学期台账";
        if(multi&&!weekly) {
            if(kind.equals("semester")) {
                var months=from.withDayOfMonth(1).datesUntil(to.plusDays(1),Period.ofMonths(1)).map(d->YearMonth.from(d).toString()).toList();
                tabs.add(summary("学期汇总",months,months,people.values()));
            }
            tabs.add(summary(kind.equals("monthly")?"月度汇总":"每周汇总",weekNames,weeks.keySet().stream().map(i->"week"+i).toList(),people.values()));
        }
        tabs.add(tab(multi&&!weekly?"每日明细":name,cols,weekly?List.of():bands,matrix(keys,people.values()),""));
        if(multi&&!weekly)tabs.add(columns("值班记录","日期 学号 姓名 签到时间 签退时间 签到审核 签退审核 有效状态 有效时长 来源 补录原因",
            "dutyDate studentNo name checkInTime checkOutTime checkInStatus checkOutStatus effectiveStatus validHours source reason",data,"含未签退、待审核和无效记录"));
    }
    private static String shortDate(LocalDate d) {return d.toString().substring(5);}
    private static Tab summary(String name,List<String> labels,List<String> keys,Collection<Person> people) {
        var cols=new ArrayList<>(List.of("学号","姓名"));cols.addAll(labels);cols.add("总计");
        var ids=new ArrayList<>(keys);ids.add("total");
        return tab(name,cols,List.of(),matrix(ids,people),"");
    }
    private static List<List<Object>> matrix(List<String> keys,Collection<Person> people) {
        limit(keys.size()+2,people.size());
        var rows=new ArrayList<List<Object>>();
        for(var p:people) {
            var row=line(p.no,p.name);
            for(var key:keys)row.add(key.equals("count")?p.counts.get("total"):p.hours.get(key));
            rows.add(row);
        }
        return rows;
    }
    static void training(List<Tab> tabs,List<Map<String,Object>> data,List<Map<String,Object>> raw,boolean multi) {
        var people=new TreeMap<String,Person>();
        var sessions=new LinkedHashMap<String,Map<String,Object>>();
        var months=new TreeSet<String>();
        var hours=new HashMap<String,BigDecimal>();
        var counts=new HashMap<String,Integer>();
        raw.stream().sorted(Comparator.comparing(r->str(r,"trainingDate"))).forEach(r->{
            sessions.putIfAbsent(str(r,"sessionId"),r);
            months.add(str(r,"trainingDate").substring(0,7));
        });
        for(var r:data) {
            var person=people.computeIfAbsent(str(r,"studentNo"),k->new Person(r));
            var id=str(r,"sessionId"); var h=num(r,"durationHours");
            person.add(id,h); person.add(str(r,"trainingDate").substring(0,7),h);person.add("total",h);
            hours.merge(id,h,BigDecimal::add); counts.merge(id,1,Integer::sum);
        }
        if(multi) {
            var head=new ArrayList<>(List.of("学号","姓名"));
            var group=new ArrayList<>(List.of("",""));
            for(var m:months){head.addAll(List.of("次数","时长"));group.addAll(List.of(m,m));}
            head.addAll(List.of("参与次数","累计时长"));group.addAll(List.of("学期合计","学期合计"));
            limit(head.size(),people.size());
            var rows=new ArrayList<List<Object>>();
            for(var p:people.values()) {
                var row=line(p.no,p.name);
                for(var m:months){row.add(p.counts.getOrDefault(m,0));row.add(p.hours.getOrDefault(m,BigDecimal.ZERO));}
                row.add(p.counts.get("total"));row.add(p.hours.get("total"));rows.add(row);
            }
            tabs.add(tab("学期汇总",head,group,rows,""));
        }
        var head=new ArrayList<>(List.of("学号","姓名"));
        var bands=new ArrayList<>(List.of("",""));
        var ids=new ArrayList<>(sessions.keySet());
        for(var r:sessions.values()){head.add(str(r,"trainingDate"));bands.add(str(r,"title"));}
        ids.addAll(List.of("count","total"));head.addAll(List.of("参与次数","累计时长"));bands.addAll(List.of("",""));
        tabs.add(tab("培训台账",head,bands,matrix(ids,people.values()),"空白表示未参加，0 表示已参加但未计时"));
        if(multi) {
            var rows=new ArrayList<List<Object>>();
            sessions.forEach((id,r)->rows.add(line(r.get("trainingDate"),r.get("title"),r.get("speaker"),r.get("location"),duration(r),
                    counts.getOrDefault(id,0),hours.getOrDefault(id,BigDecimal.ZERO))));
            tabs.add(tab("场次汇总",List.of("培训日期","培训名称","主讲人","地点","统一时长","参与人数","累计人时"),List.of(),rows,""));
            tabs.add(columns("参与明细","日期 培训名称 学号 姓名 年级 签退时间 培训时长 登记方式 备注",
                "trainingDate title studentNo name grade signedAt durationHours registration remark",data,""));
        }
    }
}
