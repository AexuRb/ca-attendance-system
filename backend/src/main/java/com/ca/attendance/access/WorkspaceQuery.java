package com.ca.attendance.access;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.Role;
import com.ca.attendance.log.AuditKinds;
import com.ca.attendance.settings.DutyWeekdayService;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import static com.ca.attendance.access.RolePermissionPolicy.Permission.*;

/** Shared read model for the local reader and the authenticated Web shell. */
public final class WorkspaceQuery {
    private final JdbcTemplate db;
    private final DutyWeekdayService weekdays;
    private final ObjectMapper json;

    public WorkspaceQuery(JdbcTemplate db, DutyWeekdayService weekdays, ObjectMapper json) {
        this.db = db;
        this.weekdays = weekdays;
        this.json = json;
    }

    private boolean allowed(RolePermissionPolicy.Permission permission) {
        return RolePermissionPolicy.allows(AuthContext.current().role(), permission);
    }
    private List<Integer> days() {
        return weekdays.list().stream().filter(row->Boolean.TRUE.equals(row.get("enabled")))
                .map(row->((Number)row.get("weekday")).intValue()).sorted().toList();
    }
    private String setting(String key,String fallback) {
        return db.queryForList("SELECT setting_value FROM app_settings WHERE setting_key=?",String.class,key)
                .stream().findFirst().orElse(fallback);
    }
    public List<Map<String,Object>> sessions(boolean self) {
        String sql="""
            SELECT id, title, training_date trainingDate, coalesce(start_time,'') startTime,
              coalesce(end_time,'') endTime, coalesce(location,'') location, coalesce(speaker,'') speaker,
              coalesce(description,'') description, status,
              (SELECT duration_hours FROM web_training_rules WHERE session_id=training_sessions.id) durationHours,
              COALESCE((SELECT revision FROM web_training_rules WHERE session_id=training_sessions.id),0) durationRevision, 1 revision
            FROM training_sessions WHERE status<>'ARCHIVED'
            """;
        if(self) sql+=" AND EXISTS(SELECT 1 FROM training_participants p WHERE p.session_id=training_sessions.id AND p.user_id=?)";
        return db.queryForList(sql+" ORDER BY training_date DESC,id DESC",params(self));
    }
    private Object[] params(boolean self) {
        return self ? new Object[]{AuthContext.current().id()} : new Object[0];
    }
    public Map<String,Object> snapshot() { return snapshot(false); }
    public Map<String,Object> snapshot(boolean web) {
        var me=AuthContext.current();
        boolean self=!allowed(STATS_VIEW), leader=allowed(MEMBERS_MANAGE);
        var out=new LinkedHashMap<String,Object>();
        var modules=new ArrayList<String>();
        if(allowed(STATS_VIEW)) modules.addAll(List.of("OVERVIEW","REVIEWS","ATTENDANCE","STATISTICS","SCHEDULES","REPAIRS"));
        if(leader) modules.addAll(List.of("MEMBERS","TRAINING","DATA"));
        if(allowed(OPERATION_LOGS)) modules.add("LOGS");
        out.put("modules",modules);
        String profiles="""
            SELECT id,student_no studentNo,name,role,status,grade,
              coalesce(phone,'') phone,coalesce(qq,'') qq,coalesce(major,'') major,
              disassembly_assessment disassemblyAssessment,os_reinstall_assessment osReinstallAssessment,
              created_at createdAt,1 revision
            FROM users
            """;
        if(!leader) profiles+=" WHERE id=?";
        else if(me.role()==Role.PRESIDENT) profiles+=" WHERE role<>'ADMIN'";
        out.put("members",db.queryForList(profiles+" ORDER BY student_no",params(!leader)));
        // A duty can count toward standard statistics even when the viewer cannot open its owner's profile.
        if(me.role()==Role.MINISTER || me.role()==Role.PRESIDENT) {
            String missing=leader?"role='ADMIN'":"id<>?";
            out.put("recordPeople",db.queryForList("""
                SELECT id,student_no studentNo,name,role,grade,
                  CASE WHEN id IN (SELECT user_id FROM duty_schedule_assignees) THEN status END status
                FROM users WHERE id IN (
                  SELECT user_id FROM attendance_records UNION SELECT user_id FROM training_participants
                  UNION SELECT user_id FROM duty_schedule_assignees
                ) AND
                """+missing,params(!leader)));
        }
        out.put("duties",db.queryForList("""
            SELECT a.id,a.user_id userId,a.student_no_snapshot studentNo,a.name_snapshot name,u.role userRole,
              a.duty_date dutyDate,substr(a.check_in_time,12,5) checkInTime,
              a.check_in_time exactIn,a.check_out_time exactOut,
              coalesce(substr(a.check_out_time,12,5),'') checkOutTime,substr(a.check_out_time,1,10) checkOutDate,
              a.check_in_status checkInStatus,a.check_out_status checkOutStatus,
              coalesce(a.check_in_reject_reason,'') checkInRejectReason,coalesce(a.check_out_reject_reason,'') checkOutRejectReason,
              a.is_duty_day dutyDay,a.within_duty_period withinDutyPeriod,a.require_duty_day requireDutyDay,
              a.require_duty_period requireDutyPeriod,CASE a.source WHEN 'PUBLIC' THEN 'KIOSK' ELSE 'MANUAL' END source,
              a.effective_status storedState,a.valid_hours storedHours,a.duration_minutes storedMinutes,
              CASE WHEN ? THEN coalesce(a.manual_reason,'') ELSE '' END manualReason,1 revision
            FROM attendance_records a JOIN users u ON u.id=a.user_id WHERE (?=0 OR a.user_id=?)
            ORDER BY a.duty_date DESC,a.check_in_time DESC,a.id DESC
            """,self?0:1,self?1:0,me.id()));
        var courses=sessions(self);
        var people=db.queryForList("""
            SELECT id,session_id sessionId,user_id userId,student_no_snapshot studentNo,name_snapshot name,
                 duration_hours durationHours,CASE WHEN ? OR user_id=? THEN coalesce(remark,'') ELSE '' END remark,source,CASE WHEN source='KIOSK' THEN created_at END signedAt
            FROM training_participants WHERE (?=0 OR user_id=?) ORDER BY session_id,id
            """,leader?1:0,me.id(),self?1:0,me.id());
        var roster=new HashMap<Object,List<Map<String,Object>>>();
        for(var p:people) roster.computeIfAbsent(p.get("sessionId"),k->new ArrayList<>()).add(p);
        for(var course:courses) course.put("roster",roster.getOrDefault(course.get("id"),List.of()));
        if (me.role() == Role.MINISTER) {
            // Only the member's own course details and the fields needed for standard statistics.
            for (var course : courses) {
                var participants = roster.getOrDefault(course.get("id"), List.of());
                boolean attended = false;
                for (var participant : participants) {
                    if (participant.get("userId") instanceof Number id && id.longValue() == me.id()) attended = true;
                    else participant.keySet().retainAll(Set.of("userId", "durationHours"));
                }
                if (!attended) course.keySet().retainAll(Set.of("id", "trainingDate", "status", "roster"));
            }
        }
        out.put("sessions",courses);
        if(allowed(SCHEDULE_VIEW)) {
            var shifts=db.queryForList("""
                SELECT id,weekday,substr(start_time,1,5) startTime,substr(end_time,1,5) endTime,
                 title,coalesce(location,'') location,coalesce(note,'') note,enabled,1 revision
                FROM duty_schedule_slots WHERE status='ACTIVE' ORDER BY weekday,start_time,end_time,id
                """);
            var assignees=new HashMap<Object,List<Object>>();
            for(var r:db.queryForList("SELECT slot_id,user_id FROM duty_schedule_assignees WHERE user_id IS NOT NULL ORDER BY slot_id,sort_order,id"))
                assignees.computeIfAbsent(r.get("slot_id"),k->new ArrayList<>()).add(r.get("user_id"));
            for(var slot:shifts) slot.put("people",assignees.getOrDefault(slot.get("id"),List.of()));
            out.put("shifts",shifts);
            if(allowed(REPAIR_MANAGE)) out.put("repairs",db.queryForList("""
                SELECT id,case_no caseNo,agreement_type agreementType,owner_name ownerName,owner_phone ownerPhone,
                   device_type deviceType,device_brand deviceBrand,device_model deviceModel,accessories,
                   fault_description faultDescription,service_description serviceDescription,
                   data_backup_confirmed dataBackupConfirmed,risk_acknowledged riskAcknowledged,
                   privacy_acknowledged privacyAcknowledged,status,received_at receivedAt,completed_at completedAt,
                   handler_user_id handlerUserId,handler_name_snapshot handlerName,remark,1 revision
                FROM repair_cases WHERE deleted_at IS NULL ORDER BY received_at DESC,id DESC
                """));
            out.put("weekdays",days());
            out.put("periods",json.readTree(setting("DUTY_TIME_PERIODS","[]")));
            out.put("policy",Map.of("requireDutyDay",Boolean.parseBoolean(setting("ATTENDANCE_REQUIRE_DUTY_DAY","false")),
                    "requireDutyPeriod",Boolean.parseBoolean(setting("ATTENDANCE_REQUIRE_DUTY_PERIOD","false"))));
        }
        if(allowed(OPERATION_LOGS)) {
            out.put("logCount", db.queryForObject("SELECT count(*) FROM operation_logs", Long.class));
            // Web 的日志页单独分页查询。设备管理仅需最近的设备变更。
            out.put("logs",db.queryForList("""
            SELECT id,created_at time,coalesce(operator_name,'') actor,coalesce(operator_student_no,'') account,
              action_type action,coalesce(target_type,'') area,coalesce(reason,'') detail
            FROM %s
            """.formatted(web ? "operation_logs" : AuditKinds.WEB_LOGS) + (web ? "WHERE target_type='web_devices' OR action_type='DEVICE_LIMIT' " : "")
                    + "ORDER BY created_at DESC,id DESC" + (web ? " LIMIT 50" : "")));
        }
        normalizeFlags(out.get("duties"),"dutyDay","withinDutyPeriod","requireDutyDay","requireDutyPeriod");
        normalizeFlags(out.get("shifts"),"enabled");
        normalizeFlags(out.get("repairs"),"dataBackupConfirmed","riskAcknowledged","privacyAcknowledged");
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void normalizeFlags(Object rows, String... keys) {
        if(rows==null) return;
        for(var row:(List<Map<String,Object>>)rows) for(String key:keys)
            if(row.get(key) instanceof Number value) row.put(key,value.intValue()!=0);
    }
}
