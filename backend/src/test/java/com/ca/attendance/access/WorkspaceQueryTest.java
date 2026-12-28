package com.ca.attendance.access;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.common.Role;
import com.ca.attendance.settings.DutyWeekdayService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WorkspaceQueryTest {
    @Test
    void ministerCanReadStatisticsWithAnUnlinkedHistoricalParticipant() {
        var db = mock(JdbcTemplate.class);
        var course = new HashMap<String, Object>(Map.of("id", 1, "title", "private"));
        var participant = new HashMap<String, Object>(Map.of("sessionId", 1, "durationHours", 2, "name", "private"));
        participant.put("userId", null);
        when(db.queryForList(contains("FROM training_sessions"), any(Object[].class))).thenReturn(List.of(course));
        when(db.queryForList(contains("FROM training_participants WHERE"), any(Object[].class))).thenReturn(List.of(participant));

        AuthContext.set(new AuthUser(2, "", "", Role.MINISTER, Instant.now().plusSeconds(60)));
        try {
            var view = new WorkspaceQuery(db, mock(DutyWeekdayService.class), new ObjectMapper()).snapshot(true);
            assertEquals(List.of(Map.of("id", 1, "roster", List.of(participant))), view.get("sessions"));
            assertEquals(Set.of("userId", "durationHours"), participant.keySet());
            assertEquals(2, participant.get("durationHours"));
        } finally {
            AuthContext.clear();
        }
    }
}
