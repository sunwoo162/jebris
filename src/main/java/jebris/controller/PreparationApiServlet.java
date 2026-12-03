package jebris.controller;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletionException;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dto.Member;
import jebris.extension.PreparationClient;
import jebris.util.Web;

/** Preparation entry for authenticated Jebris sessions. POST is protected by CsrfFilter. */
@WebServlet("/api/preparation")
public final class PreparationApiServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;
    private final transient PreparationClient preparation = PreparationClient.production();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        handle(req, resp, true);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        handle(req, resp, false);
    }

    private void handle(HttpServletRequest req, HttpServletResponse resp, boolean submit) throws IOException {
        Member member = Web.member(req);
        if (member == null) {
            error(resp, 401, "로그인이 필요해요.");
            return;
        }
        try {
            long memberId = member.getMemberId();
            PreparationClient.Result result;
            if (submit && "decision".equals(Web.param(req, "view"))) {
                result = preparation.decide(memberId, Web.param(req, "proposalId"), Web.paramLong(req, "version", 0),
                        Web.param(req, "digest"), Web.param(req, "decision")).join();
            } else if (submit) {
                String opportunityId = Web.param(req, "opportunityId");
                long revision = Web.paramLong(req, "revision", 0);
                result = preparation.submit(memberId, opportunityId, revision).join();
            } else {
                String requestId = Web.param(req, "requestId");
                result = switch (Web.param(req, "view")) {
                    case "lookup" -> preparation.lookup(memberId, Web.param(req, "opportunityId"),
                            Web.paramLong(req, "revision", 0)).join();
                    case "compare" -> preparation.compare(memberId, requestId).join();
                    case "deadlines" -> preparation.deadlines(memberId, Web.param(req, "opportunityId"),
                            Web.paramLong(req, "revision", 0)).join();
                    case "checklist" -> preparation.checklist(memberId, Web.param(req, "opportunityId"),
                            Web.paramLong(req, "revision", 0)).join();
                    case "plan" -> preparation.plan(memberId, Web.param(req, "opportunityId"),
                            Web.paramLong(req, "revision", 0), Web.param(req, "deadlineId"),
                            Web.paramLong(req, "requirementsMinutes", 0), Web.paramLong(req, "documentsMinutes", 0),
                            Web.paramLong(req, "reviewMinutes", 0)).join();
                    default -> preparation.read(memberId, requestId).join();
                };
            }
            switch (result.status()) {
                case 200, 201 -> {
                    var body = new LinkedHashMap<>(result.body());
                    body.put("ok", true);
                    Web.json(resp, result.status(), body);
                }
                case 404 -> error(resp, 404, "준비 요청이나 공고를 찾지 못했어요.");
                case 409 -> error(resp, 409, "공고나 요청이 바뀌었어요. 새로고침한 뒤 다시 확인해 주세요.");
                case 422 -> error(resp, 422, "현재 이 공고는 준비 요청을 받을 수 없어요.");
                default -> error(resp, 400, "준비 요청 정보를 확인해 주세요.");
            }
        } catch (PreparationClient.Unavailable | CompletionException e) {
            error(resp, 503, "준비 요청을 연결하지 못했어요.");
        } catch (IllegalArgumentException e) {
            error(resp, 400, "준비 요청 정보를 확인해 주세요.");
        }
    }

    private void error(HttpServletResponse resp, int status, String message) throws IOException {
        Web.json(resp, status, Map.of("ok", false, "error", message));
    }
}
