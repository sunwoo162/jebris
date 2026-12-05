package jebris.controller;

import java.io.IOException;
import java.time.Clock;
import java.util.Map;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.dto.Member;
import jebris.service.AssistantReply;
import jebris.service.AssistantService;
import jebris.util.Web;
import jebris.web.IdempotencyCache;

/**
 * 음성 인식 결과(텍스트)를 받아 제브리스 답변을 JSON으로 돌려준다.
 * 요청: text=질문, voice=true|false
 * 헤더: X-CSRF-Token(필수, CsrfFilter), X-Request-Id(재시도에 같은 값, 없어도 동작)
 * 응답: {ok, answer, intent, audio(base64 mp3), ttsError, scheduleChanged, error}
 */
@WebServlet("/api/chat")
public class ChatApiServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;
    private final AssistantService assistant = new AssistantService();
    /** X-Request-Id → 답변. 회원별 16개, 전체 256개, 10분 보관 (P2-G) */
    private final IdempotencyCache<AssistantReply> replies = new IdempotencyCache<>(Clock.systemUTC());

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member member = Web.member(req);
        String text = Web.param(req, "text");
        boolean wantVoice = "true".equals(req.getParameter("voice"));

        if (text.isEmpty()) {
            Web.json(resp, 400, Map.of("ok", false, "error", "질문이 비어 있어요."));
            return;
        }
        if (!jebris.extension.portfolio.PortfolioCommands.acceptsChatLength(text)) {
            Web.json(resp, 400, Map.of("ok", false, "error", "질문은 500자, Studio 구조화 초안 명령은 2048자 이하로 말씀해 주세요."));
            return;
        }
        String sessionKey=req.getSession(false)==null?null:req.getSession(false).getId();
        String requestId = req.getHeader("X-Request-Id");
        AssistantReply reply;
        if (requestId == null || requestId.isEmpty()) {
            // 요청 번호 없는 예전 클라이언트도 계속 동작한다. 이 경우 재시도 중복은 막지 못한다.
            reply = assistant.handle(member, text, wantVoice, sessionKey);
        } else if (!IdempotencyCache.isValidKey(requestId)) {
            Web.json(resp, 400, Map.of("ok", false, "error", "요청 번호 형식이 올바르지 않아요."));
            return;
        } else {
            try {
                // 같은 요청 번호의 재시도는 저장된 답을 돌려주고 일정·대화 기록을 다시 만들지 않는다.
                reply = replies.execute(String.valueOf(member.getMemberId()), requestId, wantVoice + ":" + text + ":" + sessionKey,
                        () -> assistant.handle(member, text, wantVoice, sessionKey), AssistantReply::isOk);
            } catch (IdempotencyCache.KeyReusedException e) {
                Web.json(resp, 422, Map.of("ok", false, "error", "같은 요청 번호로 다른 질문을 보낼 수 없어요."));
                return;
            } catch (IdempotencyCache.StillRunningException e) {
                Web.json(resp, 409, Map.of("ok", false, "error", "이전 요청을 아직 처리하고 있어요. 잠시 후 다시 시도해 주세요."));
                return;
            }
        }
        Web.json(resp, reply.isOk() ? 200 : 502, reply.toMap());
    }
}
