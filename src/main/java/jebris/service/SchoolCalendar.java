package jebris.service;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import jebris.util.Json;

/** 나이스 응답에서 시험 날짜만 로컬 규칙으로 추린다. */
public final class SchoolCalendar {
    public record School(String office, String school, int grade) {
        public School {
            if (office == null || !office.matches("[A-Z][0-9]{2}") || school == null
                    || !school.matches("[0-9]{7}") || grade < 1 || grade > 6) {
                throw new IllegalArgumentException("Invalid school reference");
            }
        }
    }
    public record Result(String state, List<String> examDates) {
        public boolean pauseRoutineOn(LocalDate day) { return examDates.contains(day.toString()); }
    }

    private final String key;
    private final Function<Map<String, String>, String> fetch;
    public SchoolCalendar(String key, Function<Map<String, String>, String> fetch) {
        this.key = key;
        this.fetch = fetch;
    }
    public boolean enabled() { return key != null && !key.isBlank(); }

    public Result month(School school, YearMonth month) {
        if (!enabled()) return new Result("disabled", List.of());
        if (school == null) return new Result("opted_out", List.of());
        try {
            String body = fetch.apply(Map.of("KEY", key, "Type", "json", "pIndex", "1", "pSize", "100",
                    "ATPT_OFCDC_SC_CODE", school.office(), "SD_SCHUL_CODE", school.school(),
                    "AA_FROM_YMD", month.atDay(1).format(DateTimeFormatter.BASIC_ISO_DATE),
                    "AA_TO_YMD", month.atEndOfMonth().format(DateTimeFormatter.BASIC_ISO_DATE)));
            if (body.length() > 1_048_576) throw new IllegalArgumentException();
            Map<String, Object> root = Json.asMap(Json.parse(body));
            if (root.get("RESULT") instanceof Map<?, ?> result && "INFO-200".equals(result.get("CODE"))) {
                return new Result("complete", List.of());
            }
            if (!(root.get("SchoolSchedule") instanceof List<?> parts) || parts.size() != 2) {
                throw new IllegalArgumentException();
            }
            Map<String, Object> header = Json.asMap(parts.get(0));
            if (!(header.get("head") instanceof List<?> head)) throw new IllegalArgumentException();
            boolean success = false;
            long total = -1;
            for (Object item : head) {
                Map<String, Object> h = Json.asMap(item);
                if (h.get("list_total_count") instanceof Long count) total = count;
                if (h.get("RESULT") instanceof Map<?, ?> result) success = "INFO-000".equals(result.get("CODE"));
            }
            Object rawRows = Json.asMap(parts.get(1)).get("row");
            if (!success || total < 0 || total > 100 || !(rawRows instanceof List<?> rows) || rows.size() != total) {
                throw new IllegalArgumentException();
            }
            List<String> exams = new ArrayList<>();
            for (Object row : rows) {
                Map<String, Object> event = Json.asMap(row);
                if (!school.office().equals(event.get("ATPT_OFCDC_SC_CODE"))
                        || !school.school().equals(event.get("SD_SCHUL_CODE"))) throw new IllegalArgumentException();
                LocalDate day = LocalDate.parse((String) event.get("AA_YMD"), DateTimeFormatter.BASIC_ISO_DATE);
                if (!YearMonth.from(day).equals(month)) throw new IllegalArgumentException();
                String title = String.valueOf(event.get("EVENT_NM"));
                if ("Y".equals(event.get("GRADE_" + school.grade() + "_EVENT_YN"))
                        && (title.contains("시험") || title.contains("고사"))) exams.add(day.toString());
            }
            return new Result("complete", exams.stream().distinct().sorted().toList());
        } catch (Exception e) {
            return new Result("unavailable", List.of());
        }
    }
}
