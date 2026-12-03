package jebris.service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import jebris.util.Json;

public final class SchoolCalendarTest {
    public static void main(String[] args) {
        var school = new SchoolCalendar.School("B10", "1234567", 2);
        var month = YearMonth.of(2026, 12);
        var disabled = new SchoolCalendar(null, request -> { throw new AssertionError("keyless fetch"); });
        check("disabled".equals(disabled.month(school, month).state()), "missing key disables feature");
        var optedOut = new SchoolCalendar("synthetic-only", request -> { throw new AssertionError("opted-out fetch"); });
        check("opted_out".equals(optedOut.month(null, month).state()), "opted-out member never fetched");
        String body = Json.stringify(Map.of("SchoolSchedule", List.of(
                Map.of("head", List.of(Map.of("list_total_count", 1), Map.of("RESULT", Map.of("CODE", "INFO-000")))),
                Map.of("row", List.of(Map.of("ATPT_OFCDC_SC_CODE", "B10", "SD_SCHUL_CODE", "1234567",
                        "AA_YMD", "20261204", "EVENT_NM", "합성 기말고사", "GRADE_2_EVENT_YN", "Y"))))));
        var client = new SchoolCalendar("synthetic-only", request -> {
            check("1234567".equals(request.get("SD_SCHUL_CODE")), "selected school only");
            check("20261201".equals(request.get("AA_FROM_YMD")), "bounded month");
            return body;
        });
        var result = client.month(school, month);
        check(result.pauseRoutineOn(LocalDate.of(2026, 12, 4)), "exam day suppresses routine recommendations");
        check(!result.pauseRoutineOn(LocalDate.of(2026, 12, 5)), "other days unaffected");
        check(new SchoolCalendar("synthetic-only", request -> body)
                .month(new SchoolCalendar.School("B10", "7654321", 2), month).state().equals("unavailable"),
                "different school response is unavailable");
        check(new SchoolCalendar("synthetic-only", request -> body.replace("INFO-000", "ERROR-300"))
                .month(school, month).state().equals("unavailable"), "provider error is not an empty calendar");
        check(new SchoolCalendar("synthetic-only", request -> body.replace("20261204", "20261130"))
                .month(school, month).state().equals("unavailable"), "out of window response rejected");
        System.out.println("SchoolCalendarTest passed");
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
