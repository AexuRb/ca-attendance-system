package com.ca.attendance.export;

import com.ca.attendance.common.*;
import org.apache.poi.ss.util.CellRangeAddress;
import java.math.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import static com.ca.attendance.export.CustomExportService.*;

/** Pure report projection shared by the Web service and the isolated preview. Never accepts SQL. */
public final class ReportEngine {
    private ReportEngine() {}
    public record Condition(String field, String op, List<String> values) {}
    public record Sort(String field, boolean desc) {}
    public record Output(String kind, boolean multi, boolean split, boolean numbered, boolean period,
                         boolean freeze, boolean autoWidth, String orientation, String heading, String category) {}
    public record Config(String source, String group, String range, String from, String to,
                         List<Condition> conditions, boolean any, List<String> fields,
                         Map<String,String> aliases, List<Sort> sorts, String filename,
                         boolean title, boolean timestamp, boolean totals, String keyword, Output output) {
        public Config(String source,String group,String range,String from,String to,List<Condition> conditions,
                      boolean any,List<String> fields,Map<String,String> aliases,List<Sort> sorts,String filename,
                      boolean title,boolean timestamp,boolean totals,String keyword) {
            this(source,group,range,from,to,conditions,any,fields,aliases,sorts,filename,title,timestamp,totals,keyword,null);
        }
    }
    public record Field(String id, String label, boolean selected, String type, boolean additive) {}
    public record Layout(String source, String group, List<Field> fields) {}
    public record Result(List<String> headers, List<List<Object>> rows, List<Object> totals,
                         int totalRows, String revision, List<ReportBooks.Tab> sheets) {
        public Result(List<String> headers,List<List<Object>> rows,List<Object> totals,int totalRows,String revision) {
            this(headers,rows,totals,totalRows,revision,List.of());
        }
        public Result preview() {
            return new Result(headers, rows.stream().limit(50).toList(), totals, totalRows, revision,sheets.stream().map(ReportBooks.Tab::preview).toList());
        }
        public void check(String expected) {
            if (expected != null && !revision.equals(expected))
                throw ApiException.conflict("数据已变化，请重新预览");
        }
    }
    private static final Set<String> SUM = Set.of("durationMinutes","validHours","durationHours","plannedHours",
            "attendanceDays","invalidCount","recordCount","count","hours","attendanceCount","attendanceHours","trainingCount","trainingHours","totalHours","dutyCount");
    private static final Set<String> DATES = Set.of("dutyDate","trainingDate","receivedAt","completedAt","createdAt",
            "firstDuty","lastDuty","lastTraining","signedAt","lastLoginAt","checkInTime","checkOutTime");
    private static final Set<String> RANGES = Set.of("ALL","CUSTOM","WEEK","MONTH","CURRENT_TERM","PREVIOUS_TERM","SCHOOL_YEAR");
    private static Field field(String id, String label, boolean selected) {
        boolean add = SUM.contains(id);
        String type = add || id.equals("average") || id.equals("sortOrder") ? "number" : DATES.contains(id) ? "date" : "text";
        return new Field(id,label,selected,type,add);
    }
    public static List<Layout> layouts(boolean admin) {
        List<Layout> list = new ArrayList<>();
        for (String source : List.of("members","attendance","training","schedule","repairs","stats","logs")) {
            if (!admin && source.equals("logs")) continue;
            List<Field> fields = new ArrayList<>();
            for (var f : reportFields(source)) {
                if (admin || !f.id().equals("lastLoginAt"))
                    fields.add(field(f.id(),f.label(),f.defaultSelected()));
            }
            if (source.equals("members") || source.equals("stats")) {
                fields.add(field("disassembly","拆机考核",false));
                fields.add(field("reinstall","系统重装考核",false));
                fields.add(field("assessment","考核结果",false));
            }
            if (source.equals("stats")) {
                fields.add(field("role","角色",false));
                fields.add(field("status","账号状态",false));
                fields.add(field("major","学院",false));
                fields.add(field("phone","手机号",false));
                fields.add(field("qq","QQ",false));
                fields.add(field("firstDuty","首次值班日期",false));
                fields.add(field("lastDuty","最近值班日期",false));
                fields.add(field("lastTraining","最近培训日期",false));
                fields.add(field("attendanceDays","值班天数",false));
                fields.add(field("invalidCount","无效次数",false));
                fields.add(field("recordCount","记录数",false));
            }
            if (source.equals("training")) {
                fields.add(field("sessionId","培训场次",false));
                fields.add(field("signedAt","签退时间",false));
                fields.add(field("registration","登记方式",false));
            }
            if (source.equals("attendance")) fields.add(field("month","月份",false));
            if (source.equals("schedule")) fields.add(field("plannedHours","计划时长",false));
            if (Set.of("attendance","training").contains(source)) fields.add(field("grade","年级",false));
            list.add(new Layout(source,"detail",List.copyOf(fields)));
            List<String> groups = switch (source) {
                case "members" -> List.of("grade","role");
                case "stats" -> List.of("grade");
                case "repairs" -> List.of("status","handlerName");
                case "logs" -> List.of("actionType","operatorName");
                case "attendance" -> List.of("person","date","grade","month");
                case "training" -> List.of("person","date","grade","session");
                case "schedule" -> List.of("person","week","weekday");
                default -> List.of();
            };
            for (var group : groups) {
                List<Field> out = new ArrayList<>();
                List<String> keys = switch (group) {
                    case "person" -> List.of("studentNo","name","grade");
                    case "grade","role","month","status","handlerName","actionType","operatorName","weekday" -> List.of(group);
                    case "session" -> List.of("trainingDate","title","speaker","location","sessionId");
                    case "week" -> List.of("period");
                    default -> List.of(source.equals("training") ? "trainingDate" : "dutyDate");
                };
                for (var key : keys) fields.stream().filter(f -> f.id.equals(key)).findFirst()
                        .ifPresent(f -> out.add(field(key, f.label, !key.equals("sessionId"))));
                if (group.equals("week")) {
                    for (int i=1; i<=7; i++) out.add(field("day"+i,"星期"+"一二三四五六日".charAt(i-1),true));
                } else {
                    out.add(field("count",switch(source) {
                        case "members","stats" -> "成员人数";
                        case "training" -> group.equals("session") ? "参与人数" : "参与人次";
                        case "schedule" -> "排班次数";
                        case "repairs" -> "工单数";
                        case "logs" -> "操作次数";
                        default -> "值班次数";
                    },true));
                    if (!Set.of("members","repairs","logs").contains(source)) {
                        out.add(field("hours",switch(source) {
                            case "attendance" -> "有效时长";
                            case "schedule" -> "计划时长";
                            default -> "累计时长";
                        },true));
                        out.add(field("average","平均时长",false));
                    }
                }
                list.add(new Layout(source,group,List.copyOf(out)));
            }
        }
        return list;
    }

    private static void check(boolean ok) {
        if (!ok) throw ApiException.badRequest("报表配置无效，请检查字段、筛选值和排序");
    }
    private static Map<String,Field> index(List<Layout> layouts,String source,String group) {
        return layouts.stream().filter(l -> l.source.equals(source) && l.group.equals(group)).findFirst()
                .orElseThrow(() -> ApiException.badRequest("不支持的报表来源或统计方式")).fields.stream()
                .collect(Collectors.toMap(Field::id,Function.identity()));
    }
    public static void validate(Config c, boolean admin) {
        check(c != null && c.source != null && c.group != null && c.range != null && RANGES.contains(c.range));
        if (!admin && c.source.equals("logs")) throw ApiException.forbidden("仅管理员可以导出日志");
        var layouts = layouts(admin);
        if(c.output!=null){
            ReportBooks.validate(c);
            if(!admin && "logs".equals(c.output.category()))throw ApiException.forbidden("仅管理员可用系统管理分类");
        }
        var in = index(layouts,c.source,"detail");
        var out = index(layouts,c.source,c.group);
        check(c.fields != null && !c.fields.isEmpty() && c.fields.size() <= out.size() &&
                new HashSet<>(c.fields).size()==c.fields.size() && out.keySet().containsAll(c.fields));
        check(c.filename != null && !c.filename.isBlank() && c.filename.length()<=80 && c.aliases != null
                && c.fields.containsAll(c.aliases.keySet()) && c.aliases.values().stream().allMatch(v -> v!=null && v.length()<=48));
        var sortFields=new HashSet<>(out.keySet());
        if(c.output!=null && Set.of("hours","trainingHours").contains(c.output.kind()))
            sortFields.addAll(List.of("attendanceHours","attendanceDays","attendanceCount","trainingCount","trainingHours"));
        check(c.sorts != null && c.sorts.size()<=8 && c.sorts.stream().allMatch(s -> s!=null && sortFields.contains(s.field))
                && c.sorts.stream().map(Sort::field).distinct().count()==c.sorts.size());
        check(c.keyword==null || c.keyword.length()<=200);
        check(c.conditions != null && c.conditions.size()<=24);
        if (c.totals) check(c.fields.stream().anyMatch(id -> out.get(id).additive));
        if (c.source.equals("members") || c.source.equals("schedule")) check(c.range.equals("ALL"));
        if (c.range.equals("CUSTOM")) {
            check(c.from!=null && c.to!=null);
            check(!date(c.from).isAfter(date(c.to)));
        }
        for (var condition : c.conditions) {
            check(condition!=null && condition.field!=null && condition.op!=null && condition.values!=null);
            Field f = in.getOrDefault(condition.field,out.get(condition.field));
            check(f!=null);
            var v = condition.values;
            if (Set.of("empty","present").contains(condition.op)) {check(v.isEmpty());continue;}
            check(!v.isEmpty() && v.size()<=200 && v.stream().allMatch(x -> x!=null && !x.isBlank() && x.length()<=200));
            check(switch(condition.op) {
                case "in" -> true;
                case "contains","excludes" -> f.type.equals("text") && v.size()==1;
                case "eq","ne" -> v.size()==1;
                case "lt","lte","gt","gte" -> !f.type.equals("text") && v.size()==1;
                case "between" -> !f.type.equals("text") && v.size()==2 && compare(f,v.getFirst(),v.getLast())<=0;
                default -> false;
            });
            for (String value:v) {
                if (f.type.equals("number")) number(value);
                if (f.type.equals("date")) date(value);
            }
        }
    }
    private static BigDecimal number(Object value) {
        try {
            var n = new BigDecimal(Objects.toString(value,"0"));
            check(n.precision()<=30 && n.scale()>=-20 && n.scale()<=20);
            return n;
        } catch (NumberFormatException ex) { throw ApiException.badRequest("请输入有效数值"); }
    }
    private static LocalDate date(String value) {
        try { return LocalDate.parse(value); }
        catch (DateTimeException ex) { throw ApiException.badRequest("请选择有效日期"); }
    }
    private static int compare(Field f, Object a,Object b) {
        String x=Objects.toString(a,""), y=Objects.toString(b,"");
        if (x.isEmpty() || y.isEmpty()) return x.compareTo(y);
        return switch (f.type) {
            case "number" -> number(a).compareTo(number(b));
            case "date" -> x.substring(0,Math.min(10,x.length())).compareTo(y.substring(0,Math.min(10,y.length())));
            default -> x.compareToIgnoreCase(y);
        };
    }
    private static boolean matches(Map<String,Object> row, List<Condition> rules, Map<String,Field> fields,boolean any) {
        if (rules.isEmpty()) return true;
        for (Condition rule:rules) {
            var field=fields.get(rule.field);
            var raw=row.get(rule.field);
            boolean blank=raw==null || raw.toString().isBlank();
            if (rule.op.equals("empty") || rule.op.equals("present")) {
                if (any==(blank==rule.op.equals("empty"))) return any;
                continue;
            }
            var value=rule.values.getFirst();
            int cmp=compare(field,raw,value);
            boolean hit=raw!=null && !raw.toString().isBlank() && switch(rule.op) {
                case "in" -> rule.values.stream().anyMatch(v -> compare(field,raw,v)==0);
                case "excludes" -> !raw.toString().toLowerCase(Locale.ROOT).contains(value.toLowerCase(Locale.ROOT));
                case "contains" -> raw.toString().toLowerCase(Locale.ROOT).contains(value.toLowerCase(Locale.ROOT));
                case "ne" -> cmp!=0;
                case "gt" -> cmp>0;
                case "gte" -> cmp>=0;
                case "lt" -> cmp<0;
                case "lte" -> cmp<=0;
                case "between" -> cmp>=0 && compare(field,raw,rule.values.getLast())<=0;
                default -> cmp==0;
            };
            if (any==hit) return any;
        }
        return !any;
    }
    private static String key(Map<String,Object> row,String name) {
        return Objects.toString(row.get(name),"");
    }
    private static String member(Map<String,Object> row) {
        return key(row,"memberId").isBlank() ? "s"+key(row,"studentNo") : "m"+key(row,"memberId");
    }
    private static final class Bucket {
        final Map<String,Object> row;
        int count;
        BigDecimal sum=BigDecimal.ZERO;
        Bucket(Map<String,Object> first) { row=new LinkedHashMap<>(first); }
        void add(Map<String,Object> item, String hours) {
            count++;
            if (hours!=null) sum=sum.add(number(item.get(hours)));
        }
        Map<String,Object> finish() {
            row.put("count",count);
            row.put("hours",sum);
            row.put("average",count==0 ? null : sum.divide(BigDecimal.valueOf(count),2,RoundingMode.HALF_UP));
            return row;
        }
    }
    private static boolean empty(Map<String,Object> row) {
        return key(row,"studentNo").isBlank() && key(row,"name").isBlank();
    }
    private static List<Map<String,Object>> group(Config c, List<Map<String,Object>> rows) {
        String metric=switch(c.source) {
            case "attendance" -> "validHours";
            case "training" -> "durationHours";
            case "schedule" -> "plannedHours";
            case "stats" -> "totalHours";
            default -> null;
        };
        Map<String,Bucket> groups=new LinkedHashMap<>();
        for (var item:rows) {
            boolean vacant=empty(item);
            if (vacant && c.source.equals("training") && !c.group.equals("session")) continue;
            if (vacant && c.source.equals("schedule") && c.group.equals("person")) continue;
            String id=switch(c.group) {
                case "person" -> member(item);
                case "grade","role","month","status","handlerName","actionType","operatorName","weekday" -> key(item,c.group);
                case "week" -> key(item,"period");
                case "session" -> key(item,"sessionId");
                default -> key(item,c.source.equals("attendance") ? "dutyDate" : "trainingDate");
            };
            Bucket bucket=groups.computeIfAbsent(id,k -> new Bucket(item));
            if (c.group.equals("week")) {
                String day=key(item,"weekday");
                if (day.length()<2) continue;
                int index="一二三四五六日".indexOf(day.charAt(day.length()-1));
                if (index>=0) bucket.row.merge("day"+(index+1),vacant ? "未安排" : key(item,"name"),(a,b)->a+"、"+b);
            } else if (!vacant || !c.source.equals("training")) {
                bucket.add(item,metric);
            }
        }
        return groups.values().stream().map(Bucket::finish).toList();
    }
    // Aggregate separately before joining so multiple events never multiply each other.
    public static List<Map<String,Object>> summary(List<Map<String,Object>> members,List<Map<String,Object>> duties,
                                                    List<Map<String,Object>> trainings) {
        Map<String,Bucket> duty=new HashMap<>(), training=new HashMap<>();
        Map<String,SortedSet<String>> days=new HashMap<>(), courses=new HashMap<>();
        Map<String,Integer> invalid=new HashMap<>(), records=new HashMap<>();
        for (var r:duties) {
            String id=member(r);
            records.merge(id,1,Integer::sum);
            if ("无效".equals(r.get("effectiveStatus"))) invalid.merge(id,1,Integer::sum);
            if (!"有效".equals(r.get("effectiveStatus"))) continue;
            duty.computeIfAbsent(id,k->new Bucket(Map.of())).add(r,"validHours");
            days.computeIfAbsent(id,k->new TreeSet<>()).add(key(r,"dutyDate"));
        }
        for (var r:trainings) if (!empty(r)) {
            training.computeIfAbsent(member(r),k->new Bucket(Map.of())).add(r,"durationHours");
            courses.computeIfAbsent(member(r),k->new TreeSet<>()).add(key(r,"trainingDate"));
        }
        Bucket zero=new Bucket(Map.of());
        return members.stream().map(m -> {
            var d=duty.getOrDefault(member(m),zero);
            var t=training.getOrDefault(member(m),zero);
            Map<String,Object> result=new LinkedHashMap<>(m);
            var dates=days.get(member(m));
            var sessions=courses.get(member(m));
            result.put("firstDuty",dates==null?null:dates.first());
            result.put("lastDuty",dates==null?null:dates.last());
            result.put("lastTraining",sessions==null?null:sessions.last());
            result.put("invalidCount",invalid.getOrDefault(member(m),0));
            result.put("recordCount",records.getOrDefault(member(m),0)+t.count);
            result.put("attendanceDays",dates==null?0:dates.size());
            result.put("attendanceCount",d.count);
            result.put("attendanceHours",d.sum);
            result.put("trainingCount",t.count);
            result.put("trainingHours",t.sum);
            result.put("dutyCount",d.count+t.count);
            result.put("totalHours",d.sum.add(t.sum));
            return result;
        }).toList();
    }
    static List<Map<String,Object>> filter(Config c,boolean admin,List<Map<String,Object>> raw) {
        validate(c,admin);
        ExportRowLimit.requireWithinLimit(raw.size());
        var layouts=layouts(admin);
        var in=index(layouts,c.source,"detail");
        var out=index(layouts,c.source,c.group);
        var before=c.conditions.stream().filter(f->in.containsKey(f.field)).toList();
        var after=c.conditions.stream().filter(f->!in.containsKey(f.field)).toList();
        String keyword=Objects.toString(c.keyword,"").trim().toLowerCase(Locale.ROOT);
        var rows=raw.stream().map(row -> {
            if(c.source.equals("attendance") || c.source.equals("stats") || c.source.equals("members")) {
                Map<String,Object> copy=new LinkedHashMap<>(row);
                if(c.source.equals("attendance")) {
                    String day=key(row,"dutyDate");
                    copy.put("month",day.substring(0,Math.min(7,day.length())));
                } else {
                    for(String skill:List.of("disassembly","reinstall"))
                        if(key(row,skill).isBlank())copy.put(skill,"未通过");
                    int passed=("通过".equals(row.get("disassembly"))?1:0)+("通过".equals(row.get("reinstall"))?1:0);
                    copy.put("assessment",List.of("均未通过","部分通过","全部通过").get(passed));
                }
                return copy;
            }
            return row;
        })
                .filter(row -> keyword.isEmpty() || in.keySet().stream()
                        .anyMatch(id->key(row,id).toLowerCase(Locale.ROOT).contains(keyword)))
                .filter(row -> !c.source.equals("training") || c.group.equals("session") || !empty(row))
                .filter(row->matches(row,before,in,c.any)).toList();
        if (!c.group.equals("detail")) rows=group(c,rows);
        Comparator<Map<String,Object>> comparator=(a,b)->0;
        for (var sort:c.sorts) {
            var type=out.get(sort.field);
            if(type==null)continue;
            Comparator<Map<String,Object>> part=type.type.equals("date")
                    ? Comparator.comparing(row -> key(row,sort.field))
                    : (a,b)->compare(type,a.get(sort.field),b.get(sort.field));
            comparator=comparator.thenComparing(sort.desc ? part.reversed() : part);
        }
        return rows.stream().filter(row -> matches(row,after,out,c.any)).sorted(comparator).toList();
    }
    public static Result run(Config c,boolean admin,List<Map<String,Object>> raw) {
        return project(c,admin,filter(c,admin,raw));
    }
    static Result project(Config c,boolean admin,List<Map<String,Object>> rows) {
        var out=index(layouts(admin),c.source,c.group);
        List<List<Object>> projected=rows.stream().map(row -> c.fields.stream().map(row::get).toList()).toList();
        List<String> headers=c.fields.stream().map(id -> {
            String alias=c.aliases.getOrDefault(id,"").trim();
            return alias.isEmpty() ? out.get(id).label : alias;
        }).toList();
        if (new HashSet<>(headers).size()!=headers.size()) throw ApiException.badRequest("请使用不重复的表头");
        List<Object> totals=new ArrayList<>();
        if (c.totals) {
            boolean label=false;
            for (int i=0;i<c.fields.size();i++) {
                if (out.get(c.fields.get(i)).additive) {
                    int column=i;
                    totals.add(projected.stream().map(row -> number(row.get(column))).reduce(BigDecimal.ZERO,BigDecimal::add));
                } else {
                    totals.add(label ? "" : "合计");
                    label=true;
                }
            }
        }
        var revision=WebRevisions.fingerprint(List.of(c,headers,projected,totals));
        return new Result(headers,projected,totals,projected.size(),revision);
    }

    public static byte[] excel(Config c,Result result) {
        if (!result.sheets().isEmpty()) return ReportWorkbook.write(c,result.sheets());
        return workbookBytes(book -> {
            var sheet=book.createSheet("报表");
            int next=0;
            int n=result.headers.size();
            var titleStyle=titleStyle(book);
            var head=headerStyle(book);
            var text=textStyle(book);
            if (c.title) {
                var cell=sheet.createRow(next++).createCell(0);
                cell.setCellValue(c.filename);
                cell.setCellStyle(titleStyle);
                if (n>1) sheet.addMergedRegion(new CellRangeAddress(0,0,0,n-1));
            }
            if (c.timestamp) sheet.createRow(next++).createCell(0).setCellValue("导出时间 "+
                    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
            var header=sheet.createRow(next++);
            for (int i=0;i<n;i++) {
                var cell=header.createCell(i);
                cell.setCellValue(result.headers.get(i));
                cell.setCellStyle(head);
                sheet.setColumnWidth(i,256*Math.min(48,Math.max(21,4+2*result.headers.get(i).length())));
            }
            sheet.createFreezePane(0,next);
            for (int i=0;i<result.rows.size()+(c.totals ? 1 : 0);i++) {
                var line=sheet.createRow(next++);
                boolean total=i==result.rows.size();
                var values=total ? result.totals : result.rows.get(i);
                for (int j=0;j<n;j++) {
                    var cell=line.createCell(j);
                    setCellValue(cell,values.get(j));
                    cell.setCellStyle(total ? head : text);
                }
            }
        });
    }
}
