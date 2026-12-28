package com.ca.attendance.kiosk;

import com.ca.attendance.attendance.KioskPresenceService;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.schedule.application.FixedScheduleCalendarService;
import com.ca.attendance.schedule.domain.FixedScheduleDay;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

@Service
@Profile("web")
public class KioskService {
    private final DeviceRegistry registry;
    private final DeviceProofs proofs;
    private final KioskCheckins checkins;
    private final ObjectMapper json;
    private final FixedScheduleCalendarService calendar;
    private final KioskPresenceService presence;
    private final Clock clock;

    public KioskService(DeviceRegistry registry, DeviceProofs proofs, KioskCheckins checkins, ObjectMapper json,
                        FixedScheduleCalendarService calendar, KioskPresenceService presence, Clock clock) {
        this.registry = registry;
        this.proofs = proofs;
        this.checkins = checkins;
        this.json = json;
        this.calendar = calendar;
        this.presence = presence;
        this.clock = clock;
    }

    @Transactional
    public Object execute(DeviceProofs.Signed signed) {
        DeviceRegistry.Device device = registry.verify(signed);
        Command command;
        try {
            command = json.readValue(signed.payload(), Command.class);
        } catch (JacksonException ex) {
            throw ApiException.badRequest("签到台请求格式无效");
        }
        if (command == null || command.op == null) throw ApiException.badRequest("签到台请求缺少操作");
        // 登录页和工作区只核验签名及授权，不占用签到台，也不刷新签到台心跳。
        if (command.op.equals("VERIFY")) return new Grant(device.id(), device.expiresAt());
        Object result;
        if (command.op.equals("ACQUIRE") || command.op.equals("TAKEOVER")) {
            result = new Status(device, proofs.acquire(device.id(), command.op.equals("TAKEOVER")), checkins.stationInfo(device));
        } else {
            proofs.renew(device.id(), command.lease, command.op.equals("RELEASE"));
            if (command.op.equals("STATUS") || command.op.equals("RELEASE")) {
                result = new Status(device, null, command.op.equals("STATUS") ? checkins.stationInfo(device) : null);
            } else {
                device.requireCurrent(command.revision);
                result = switch (command.op) {
                    case "BOARD" -> board(device);
                    case "LOOKUP" -> checkins.lookup(device, command);
                    case "SUBMIT" -> checkins.confirm(device, command);
                    default -> throw ApiException.badRequest("未知签到台操作");
                };
            }
        }
        registry.heartbeat(device);
        return result;
    }

    private Board board(DeviceRegistry.Device device) {
        if (!"DUTY".equals(device.mode())) throw ApiException.forbidden("仅值班签到台可读取排班和在场名单");
        LocalDate now = LocalDate.now(clock);
        var slots = calendar.week(now).stream().flatMap(day -> day.slots().stream().map(slot ->
                new Slot(day.date(), slot.startTime(), slot.endTime(), slot.title(), slot.location(),
                        slot.assignees().stream().map(FixedScheduleDay.Assignee::name).toList()))).toList();
        return new Board(now, presence.current(), slots);
    }

    record Command(String op, String lease, long revision, String query, String selection, String action, String requestId) {}
    record Grant(String deviceId, Long expiresAt) {}
    record Status(DeviceRegistry.Device device, String lease, com.ca.attendance.training.WebTrainingRules.StationInfo training) {}
    record Board(LocalDate today, KioskPresenceService.Snapshot present, List<Slot> week) {}
    record Slot(LocalDate date, LocalTime start, LocalTime end, String title, String location, List<String> names) {}
}
