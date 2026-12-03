package jebris.controller;

import java.io.IOException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dao.SchoolCalendarDAO;
import jebris.service.SchoolCalendar;
import jebris.service.NeisTransport;
import jebris.service.OpportunityBrief;
import jebris.util.Web;

@WebServlet("/api/school-calendar")
public class SchoolCalendarServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;
    private final SchoolCalendarDAO schools = new SchoolCalendarDAO();
    private final SchoolCalendar calendar = new SchoolCalendar(System.getenv("NEIS_API_KEY"), NeisTransport::fetch);

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (Web.member(req) == null) { Web.json(resp, 401, Map.of("ok", false)); return; }
        if (!calendar.enabled()) { Web.json(resp, 200, Map.of("ok", true, "state", "disabled")); return; }
        try {
            LocalDate today = LocalDate.now(OpportunityBrief.KST);
            SchoolCalendar.School school = schools.find(Web.member(req).getMemberId());
            SchoolCalendar.Result result = calendar.month(school, YearMonth.from(today));
            Web.json(resp, 200, Map.of("ok", true, "state", result.state(), "optedIn", school != null,
                    "examDates", result.examDates(), "pauseRoutine", result.pauseRoutineOn(today)));
        } catch (Exception e) {
            Web.json(resp, 503, Map.of("ok", false, "state", "unavailable"));
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (Web.member(req) == null) { Web.json(resp, 401, Map.of("ok", false)); return; }
        try {
            boolean enabled = "enable".equals(Web.param(req, "action"));
            if (!enabled && !"disable".equals(Web.param(req, "action"))) {
                Web.json(resp, 400, Map.of("ok", false)); return;
            }
            if (enabled && !calendar.enabled()) { Web.json(resp, 503, Map.of("ok", false)); return; }
            SchoolCalendar.School school = enabled ? new SchoolCalendar.School(Web.param(req, "office"),
                    Web.param(req, "school"), Integer.parseInt(Web.param(req, "grade"))) : null;
            schools.set(Web.member(req).getMemberId(), enabled, school);
            jebris.service.SchoolExamPolicy.invalidate(Web.member(req).getMemberId());
            Web.json(resp, 200, Map.of("ok", true));
        } catch (IllegalArgumentException e) {
            Web.json(resp, 400, Map.of("ok", false));
        } catch (Exception e) {
            Web.json(resp, 503, Map.of("ok", false));
        }
    }
}
