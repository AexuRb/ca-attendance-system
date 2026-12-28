package com.ca.attendance.settings;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.settings.WebSettingsStore.Versioned;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

@Service
@Profile("web")
public class AcademicCalendar {
    private static final String KEY = "web.calendar";
    private static final Terms EMPTY = new Terms(List.of());
    private final WebSettingsStore store;
    private final Clock clock;

    public AcademicCalendar(WebSettingsStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public Versioned<Terms> read() {
        AuthContext.current();
        return store.read(KEY, Terms.class, EMPTY);
    }

    @Transactional
    public Versioned<Terms> change(Versioned<Terms> request) {
        var role = AuthContext.current().role();
        if (role != Role.PRESIDENT && role != Role.ADMIN) throw ApiException.forbidden("仅会长或管理员可维护学期");
        return store.update(KEY, request.revision(), validated(request.value()), Terms.class, EMPTY);
    }

    public static Terms validated(Terms value) {
        if (value == null || value.terms == null || value.terms.size() > 200) {
            throw ApiException.badRequest("请提供学期列表，最多 200 项");
        }
        for (var term : value.terms) {
            if (term == null || term.name == null || term.name.isBlank() || term.name.length() > 50
                    || term.from == null || term.to == null || term.from.isAfter(term.to)
                    || term.year < 1900 || term.year > 9998
                    || term.from.getYear() < term.year || term.to.getYear() > term.year + 1) {
                throw ApiException.badRequest("请核对学期名称、学年起始年份及日期范围");
            }
        }
        var sorted = value.terms.stream().sorted(Comparator.comparing(Term::from)).toList();
        Term previous = null;
        LocalDate first = null;
        for (var term : sorted) {
            if (previous != null && (!term.from.isAfter(previous.to) || term.year < previous.year)) {
                throw ApiException.badRequest("学期不能重叠，学年须依次排列");
            }
            if (previous == null || term.year != previous.year) first = term.from;
            if (ChronoUnit.DAYS.between(first,term.to) >= 366) throw ApiException.badRequest("学年范围不能超过 366 天");
            previous = term;
        }
        return new Terms(sorted);
    }

    public Ranges ranges() {
        var terms = read().value().terms;
        LocalDate today = LocalDate.now(clock);
        int index = -1;
        for (int n=0; n<terms.size(); n++) {
            if (!terms.get(n).from.isAfter(today)) index = n;
        }
        if (index < 0) return new Ranges(null,null,null);
        var term = terms.get(index);
        var sameYear = terms.stream().filter(t -> t.year == term.year).toList();
        Range schoolYear = new Range(sameYear.getFirst().from, sameYear.getLast().to);
        return new Ranges(term.range(), index == 0 ? null : terms.get(index-1).range(), schoolYear);
    }

    public Range resolve(String range) {
        var dates = ranges();
        Range result = switch (range) {
            case "CURRENT_TERM" -> dates.currentTerm;
            case "PREVIOUS_TERM" -> dates.previousTerm;
            case "SCHOOL_YEAR" -> dates.schoolYear;
            default -> throw ApiException.badRequest("未知的学期范围");
        };
        if (result == null) throw ApiException.badRequest("尚未配置对应的学期");
        return result;
    }

    public record Terms(List<Term> terms) {}
    public record Term(String name, int year, LocalDate from, LocalDate to) {
        Range range() { return new Range(from,to); }
    }
    public record Ranges(Range currentTerm, Range previousTerm, Range schoolYear) {}
    public record Range(LocalDate from, LocalDate to) {}
}
