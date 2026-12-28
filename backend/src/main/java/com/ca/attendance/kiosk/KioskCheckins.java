package com.ca.attendance.kiosk;

import com.ca.attendance.attendance.AttendanceRecord;
import com.ca.attendance.attendance.AttendanceRepository;
import com.ca.attendance.attendance.AttendanceService;
import com.ca.attendance.attendance.PublicAttendanceRequestGuard;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.TransactionCommitActions;
import com.ca.attendance.common.WebReceipts;
import com.ca.attendance.common.WebRevisions;
import com.ca.attendance.common.JdbcWriteChecks;
import com.ca.attendance.training.WebTrainingRules;
import com.ca.attendance.user.UserRepository;
import com.ca.attendance.user.UserSummary;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
@Profile("web")
class KioskCheckins {
    private final Map<String, Choice> selections = new ConcurrentHashMap<>();
    private final UserRepository users;
    private final AttendanceRepository records;
    private final AttendanceService duty;
    private final WebTrainingRules training;
    private final WebReceipts receipts;
    private final PublicAttendanceRequestGuard guard;
    private final Clock clock;
    private final JdbcTemplate jdbc;

    KioskCheckins(UserRepository users, AttendanceRepository records, AttendanceService duty, WebTrainingRules training,
                  WebReceipts receipts, PublicAttendanceRequestGuard guard, Clock clock, JdbcTemplate jdbc) {
        this.users = users;
        this.records = records;
        this.duty = duty;
        this.training = training;
        this.receipts = receipts;
        this.guard = guard;
        this.clock = clock;
        this.jdbc = jdbc;
    }

    WebTrainingRules.StationInfo stationInfo(DeviceRegistry.Device device) {
        if (device.paused() || !"TRAINING".equals(device.mode())
                || !("PLANNED".equals(device.trainingStatus()) || "COMPLETED".equals(device.trainingStatus()))) return null;
        return training.stationInfo(device.trainingId());
    }

    List<Candidate> lookup(DeviceRegistry.Device device, KioskService.Command command) {
        guard.requireLookup(device.id());
        String input = command.query() == null ? "" : command.query().trim();
        if (input.length() < 2 || input.length() > 64) throw ApiException.badRequest("请输入学号或完整姓名");
        var matches = users.findActiveByStudentNo(input).map(List::of).orElseGet(() -> users.findActiveByName(input));
        if (matches.isEmpty()) throw ApiException.notFound("未找到启用的成员");
        selections.values().removeIf(choice -> choice.expiresAt <= clock.millis());
        if (selections.size() + matches.size() > 10000) throw ApiException.tooManyRequests("查询过多，请稍后重试");
        return matches.stream().map(member -> {
            Snapshot state = snapshot(member, device);
            String token = DeviceProofs.id();
            String number = member.studentNo();
            String masked = "****" + number.substring(number.length() - (number.length() >= 8 ? 4 : number.length() >= 4 ? 2 : 0));
            selections.put(token, new Choice(device.id(), command.lease(), device.revision(), member.id(),
                    number, member.name(), state, clock.millis() + 120_000));
            return new Candidate(token, masked, member.name(), member.grade(), state.action);
        }).toList();
    }

    private Snapshot snapshot(UserSummary member, DeviceRegistry.Device device) {
        LocalDate date = LocalDate.now(clock);
        if ("TRAINING".equals(device.mode())) {
            int prior = jdbc.queryForObject("""
                    SELECT COUNT(*) FROM training_participants WHERE session_id=? AND (user_id=? OR student_no_snapshot=?)
                    """, Integer.class, device.trainingId(), member.id(), member.studentNo());
            return new Snapshot(date, prior == 0 ? "TRAINING" : "REGISTERED", 0, "");
        }
        long open = records.findOpenToday(member.id(), date).map(AttendanceRecord::id).orElse(0L);
        var segments = jdbc.queryForList("""
                SELECT id,check_in_time,check_out_time,check_in_status,check_out_status,manual_reason
                FROM attendance_records WHERE user_id=? AND duty_date=? ORDER BY id
                """, member.id(), date.toString());
        return new Snapshot(date, open == 0 ? "CHECK_IN" : "CHECK_OUT", open, WebRevisions.fingerprint(segments));
    }

    Result confirm(DeviceRegistry.Device device, KioskService.Command command) {
        guard.requireSubmission(device.id());
        if (command.selection() == null || command.action() == null) throw ApiException.badRequest("请先查询并确认操作");
        return receipts.once("kiosk:" + device.id(), command.requestId(),
                List.of(device.revision(), command.action(), command.selection()), Result.class,
                () -> write(device, command));
    }

    private Result write(DeviceRegistry.Device device, KioskService.Command command) {
        Choice choice = selections.get(command.selection());
        if (choice == null || choice.expiresAt <= clock.millis() || !choice.device.equals(device.id())
                || !choice.lease.equals(command.lease()) || choice.revision != device.revision()
                || !choice.snapshot.action.equals(command.action())) {
            throw ApiException.conflict("原确认已失效，请重新查询");
        }
        UserSummary member = users.findActiveByStudentNo(choice.number)
                .orElseThrow(() -> ApiException.conflict("成员已不可用"));
        if (member.id() != choice.member || !choice.name.equals(member.name())) throw ApiException.conflict("成员已变化");
        Snapshot latest = snapshot(member, device);
        if (latest.action.equals("REGISTERED")) throw ApiException.conflict("本场培训已登记");
        if (!latest.equals(choice.snapshot)) throw ApiException.conflict("在场状态已变化，请重新查询");
        Result result;
        if ("TRAINING".equals(latest.action)) {
            var row = training.register(device.trainingId(), member);
            result = new Result(row.participantId(), "TRAINING", row.hours(), "PRESENT", "培训登记成功");
        } else {
            var row = duty.submitConfirmed(member.studentNo(), latest.action, latest.date);
            result = new Result(row.recordId(), row.action(), null, row.status(), row.message());
        }
        JdbcWriteChecks.requireOne(jdbc.update("""
                INSERT INTO operation_logs(operator_name,action_type,target_type,target_id,reason)
                VALUES(?,?,?,?,?)
                """, device.name(), "KIOSK_" + latest.action,
                "TRAINING".equals(latest.action) ? "training_participants" : "attendance_records",
                result.recordId, "签到设备 " + device.id() + " 任务版本 " + device.revision()), "现场登记审计未完成");
        TransactionCommitActions.runAfterCommit(() -> selections.remove(command.selection(), choice));
        return result;
    }

    private record Snapshot(LocalDate date, String action, long open, String revision) {}
    private record Choice(String device, String lease, long revision, long member, String number,
                          String name, Snapshot snapshot, long expiresAt) {}
    record Candidate(String selection, String maskedStudentNo, String name, String grade, String action) {}
    record Result(long recordId, String action, BigDecimal hours, String status, String message) {}
}
