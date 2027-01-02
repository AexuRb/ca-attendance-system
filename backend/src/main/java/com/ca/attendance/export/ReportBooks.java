package com.ca.attendance.export;

import com.ca.attendance.common.*;
import java.math.BigDecimal;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.*;
import java.util.stream.Collectors;
import static com.ca.attendance.export.ReportEngine.*;

/** One projection for browser previews, XLSX, printing and schedule images. */
public final class ReportBooks {
    private ReportBooks() {}
    public record Tab(String name, List<String> headers, List<String> bands, List<List<Object>> rows,
                      List<Object> totals, int totalRows, String note) {
        public Tab preview() {
            return new Tab(name,headers,bands,rows.stream().limit(50).toList(),totals,totalRows,note);
        }
    }
    private static final Map<String,String> SOURCES=Map.ofEntries(
        Map.entry("weekly","attendance"),Map.entry("monthly","attendance"),Map.entry("semester","attendance"),
        Map.entry("detail","attendance"),Map.entry("hours","attendance"),Map.entry("lesson","training"),
        Map.entry("trainingBook","training"),Map.entry("trainingHours","training"),Map.entry("roster","members"),
        Map.entry("skills","members"),Map.entry("overview","stats"),Map.entry("week","schedule"),
        Map.entry("personal","schedule"),Map.entry("repairs","repairs"),Map.entry("logs","logs"));
    static void validate(Config c) {
        var o=c.output();
        if(o.kind()==null || !("custom".equals(o.kind()) || (c.source().equals(SOURCES.get(o.kind())) && c.group().equals("detail")))
                || o.heading()==null || o.heading().length()>100
                || !Set.of("auto","portrait","landscape").contains(Objects.toString(o.orientation(),""))
                || !SOURCES.containsValue(Objects.toString(o.category(),"")))
            throw ApiException.badRequest("导出格式无效");
    }
    static String str(Map<String,Object> row,String key) {return Objects.toString(row.get(key),"");}
    static BigDecimal num(Map<String,Object> row,String key) {return new BigDecimal(Objects.toString(row.get(key),"0"));}
    static List<Object> line(Object... values) {return new ArrayList<>(Arrays.asList(values));}
    static Tab tab(String name,List<String> headers,List<String> bands,List<List<Object>> rows,String note) {
        if (headers.size()>16384 || (long)rows.size()*headers.size()>1_000_000)
            throw ApiException.badRequest("表格过大，请缩小范围");
        return new Tab(name,headers,bands,rows,List.of(),rows.size(),note);
    }
    static Tab columns(String name,String labels,String keys,List<Map<String,Object>> data,String note) {
        var ids=keys.split(" ");
        return tab(name,List.of(labels.split(" ")),List.of(),data.stream()
                .map(r->Arrays.stream(ids).map(r::get).toList()).toList(),note);
    }
    private static Tab serial(Tab t) {
        List<String> head=new ArrayList<>(t.headers());
        head.addFirst("序号");
        List<List<Object>> body=new ArrayList<>();
        for(var r:t.rows()) {var v=line(body.size()+1);v.addAll(r);body.add(v);}
        var totals=new ArrayList<>(t.totals());
        if(!totals.isEmpty())totals.addFirst("");
        var bands=new ArrayList<>(t.bands());
        if(!bands.isEmpty())bands.addFirst("");
        return new Tab(t.name(),head,bands,body,totals,t.totalRows(),t.note());
    }
    public static Result query(Config c,boolean admin,Map<String,String> dates,
                               BiFunction<String,Map<String,String>,List<Map<String,Object>>> source,
                               org.springframework.jdbc.core.JdbcTemplate jdbc,boolean web) {
        ReportEngine.validate(c,admin);
        Map<String,List<Map<String,Object>>> data=new HashMap<>();
        for(var key:c.source().equals("stats")?List.of("members","attendance","training"):List.of(c.source()))
            data.put(key,source.apply(key,key.equals("members")?Map.of():dates));
        if(web&&c.source().equals("training")&&Set.of("lesson","trainingBook").contains(c.output().kind())) {
            var hours=new HashMap<String,Object>();
            for(var r:jdbc.queryForList("SELECT session_id,duration_hours FROM web_training_rules WHERE duration_hours IS NOT NULL"))
                hours.put(str(r,"session_id"),r.get("duration_hours"));
            data.put("training",data.get("training").stream().map(r->{
                Map<String,Object> copy=new LinkedHashMap<>(r);
                copy.put("standardHours",hours.get(str(r,"sessionId")));
                return copy;
            }).toList());
        }
        List<Integer> days=List.of();
        List<String> periods=List.of();
        if(Set.of("week","personal","weekly","monthly","semester").contains(c.output().kind())) {
            days=jdbc.queryForList("SELECT weekday FROM duty_weekday_settings WHERE enabled=1 ORDER BY weekday",Integer.class);
            if(c.source().equals("schedule"))
                periods=new com.ca.attendance.settings.DutyPeriodService(jdbc,tools.jackson.databind.json.JsonMapper.builder().build(),null)
                        .listEnabled().stream().map(p->p.startTime()+"-"+p.endTime()).toList();
        }
        return build(c,admin,data,dates,days,periods);
    }
    public static Result build(Config c,boolean admin,Map<String,List<Map<String,Object>>> input,
                               Map<String,String> dates,List<Integer> weekdays,List<String> periods) {
        var kind=c.output().kind();
        var raw=c.source().equals("stats") ? summary(input.get("members"),input.get("attendance"),input.get("training"))
                :input.get(c.source());
        var data=filter(c,admin,raw);
        var tabs=new ArrayList<Tab>();
        String range=dates.containsKey("from")?dates.get("from")+" 至 "+dates.get("to"):"";
        if(kind.equals("skills")) data=data.stream().filter(r->"成员".equals(r.get("role"))).toList();
        if(kind.equals("lesson")) {
            var session=c.conditions().stream().filter(f->f.field().equals("sessionId")&&f.op().equals("eq")).findFirst()
                    .orElseThrow(()->ApiException.badRequest("请选择培训场次")).values().getFirst();
            var first=raw.stream().filter(r->session.equals(str(r,"sessionId"))).findFirst()
                    .orElseThrow(()->ApiException.badRequest("场次已变更，请重新选择"));
            data=data.stream().filter(r->session.equals(str(r,"sessionId"))).toList();
            String note=str(first,"title")+"　"+str(first,"trainingDate")+" "+str(first,"startTime")+"–"+str(first,"endTime")
                +"　"+str(first,"location")+"　主讲人 "+str(first,"speaker")+"　"+data.size()+" 人　统一时长 "+duration(first);
            tabs.add(columns("单场培训名单","学号 姓名 年级 签退时间 培训时长 登记方式 备注",
                    "studentNo name grade signedAt durationHours registration remark",data,note));
        } else if(Set.of("weekly","monthly","semester").contains(kind)) {
            LedgerTabs.duties(tabs,data,kind,c.output().multi(),dates,weekdays);
        } else if(kind.equals("trainingBook")) {
            LedgerTabs.training(tabs,data,raw,c.output().multi());
        } else if(kind.equals("hours") || kind.equals("trainingHours")) {
            var people=new TreeMap<String,Map<String,Object>>();
            for(var r:data) people.putIfAbsent(str(r,"studentNo"),r);
            var values=summary(new ArrayList<>(people.values()),kind.equals("hours")?data:List.of(),
                    kind.equals("hours")?List.of():data);
            values=new ArrayList<>(values);
            for(var sort:c.sorts().reversed()) {
                var key=sort.field();
                if(!Set.of("studentNo","attendanceDays","attendanceCount","attendanceHours","trainingCount","trainingHours").contains(key))continue;
                Comparator<Map<String,Object>> cmp=key.equals("studentNo")?Comparator.comparing(r->str(r,key)):Comparator.comparing(r->num(r,key));
                values.sort(sort.desc()?cmp.reversed():cmp);
            }
            tabs.add(kind.equals("hours")?
                columns("值班时长统计","学号 姓名 年级 值班天数 有效次数 无效次数 有效时长",
                    "studentNo name grade attendanceDays attendanceCount invalidCount attendanceHours",values,""):
                columns("培训时长统计","学号 姓名 年级 参与次数 累计培训时长","studentNo name grade trainingCount trainingHours",values,""));
        } else if(kind.equals("week") || kind.equals("personal")) {
            tabs.add(schedule(kind,data,weekdays,periods));
        } else {
            standard(tabs,c,admin,data,c.filename());
            if(kind.equals("skills") && c.output().multi()) {
                standard(tabs,c,admin,data.stream().filter(r->"全部通过".equals(r.get("assessment"))).toList(),"全部通过");
                standard(tabs,c,admin,data.stream().filter(r->"未通过".equals(r.get("disassembly"))).toList(),"拆装未通过");
                standard(tabs,c,admin,data.stream().filter(r->"未通过".equals(r.get("reinstall"))).toList(),"重装未通过");
            }
            if(c.output().split() && !data.isEmpty() && data.getFirst().containsKey("grade")
                    && Set.of("detail","person","grade").contains(c.group())) {
                var groups=data.stream().collect(Collectors.groupingBy(r->str(r,"grade").isBlank()?"未设置年级":str(r,"grade"),
                        TreeMap::new,Collectors.toList()));
                if(groups.size()>100)throw ApiException.badRequest("工作表过多，请缩小年级范围");
                groups.forEach((name,group)->standard(tabs,c,admin,group,name));
            }
        }
        var ready=tabs.stream().map(t->{
            String note=(c.output().period()&&!range.isEmpty()?range+"　":"")+t.note();
            var sheet=new Tab(t.name(),t.headers(),t.bands(),t.rows(),t.totals(),t.totalRows(),note.strip());
            return c.output().numbered()?serial(sheet):sheet;
        }).toList();
        var first=ready.getFirst();
        return new Result(first.headers(),first.rows(),first.totals(),first.totalRows(),
                WebRevisions.fingerprint(List.of(c,ready)),ready);
    }
    static String duration(Map<String,Object> r) {
        if(r.get("standardHours")!=null)return r.get("standardHours")+" 小时";
        if(str(r,"startTime").isBlank()||str(r,"endTime").isBlank())return "0 小时";
        long minutes=ChronoUnit.MINUTES.between(LocalTime.parse(str(r,"startTime")),LocalTime.parse(str(r,"endTime")));
        return BigDecimal.valueOf(Math.max(0,minutes)).divide(BigDecimal.valueOf(60),2,java.math.RoundingMode.HALF_UP).stripTrailingZeros()+" 小时";
    }
    private static void standard(List<Tab> tabs,Config c,boolean admin,List<Map<String,Object>> rows,String name) {
        var result=project(c,admin,rows);
        boolean overview=c.output().kind().equals("overview");
        var bands=overview?c.fields().stream().map(k-> switch(k) {
            case "disassembly","reinstall" -> "技能考核";
            case "attendanceDays","attendanceCount","attendanceHours" -> "值班情况";
            case "trainingCount","trainingHours" -> "培训情况";
            default -> "基本信息";
        }).toList():List.<String>of();
        var note=overview||c.output().kind().equals("skills")?"技能状态截至 "+LocalDate.now(ZoneId.of("Asia/Shanghai")):"";
        tabs.add(new Tab(name,result.headers(),bands,result.rows(),result.totals(),result.totalRows(),note));
    }
    private static Tab schedule(String kind,List<Map<String,Object>> data,List<Integer> weekdays,List<String> periods) {
        List<String> days=weekdays.stream().map(i->"星期"+"一二三四五六日".charAt(i-1)).toList();
        var enabled=data.stream().filter(r->"显示".equals(r.get("enabled")) && days.contains(str(r,"weekday"))).toList();
        var rows=new ArrayList<List<Object>>();
        if(kind.equals("personal")) {
            var people=enabled.stream().filter(r->!str(r,"studentNo").isBlank()).collect(
                    Collectors.groupingBy(r->str(r,"studentNo"),TreeMap::new,Collectors.toList()));
            people.forEach((no,group)->{
                var first=group.getFirst();
                var slots=group.stream().map(r->str(r,"weekday")+" "+str(r,"period")).collect(Collectors.joining("\n"));
                rows.add(line(no,first.get("name"),first.get("role"),slots,group.size(),
                        group.stream().map(r->num(r,"plannedHours")).reduce(BigDecimal.ZERO,BigDecimal::add)));
            });
            return tab("个人排班统计",List.of("学号","姓名","身份","排班时段","每周排班次数","每周计划时长"),List.of(),rows,"");
        }
        var times=new TreeSet<>(periods);
        var cells=new HashMap<String,Map<String,String>>();
        for(var r:enabled) {
            var time=str(r,"period");
            times.add(time);
            if(!str(r,"name").isBlank())cells.computeIfAbsent(time+str(r,"weekday"),k->new LinkedHashMap<>())
                    .merge(str(r,"slotId"),str(r,"name"),(a,b)->a+"、"+b);
        }
        for(var t:times) {
            var row=line(t);
            for(var day:days)row.add(String.join("\n",cells.getOrDefault(t+day,Map.of()).values()));
            rows.add(row);
        }
        var headers=new ArrayList<>(days);
        headers.addFirst("时间");
        return tab("整周排班表",headers,List.of(),rows,"");
    }
}
