package jebris.controller;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jebris.extension.PosterCandidateClient;
import jebris.util.Web;

@WebServlet("/api/inbox/poster")
public class PosterCandidateServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (Web.member(req) == null) {
            Web.json(resp, 401, Map.of("ok", false));
            return;
        }
        if (!"true".equals(System.getenv("JEBRIS_POSTER_ENABLED"))) {
            Web.json(resp, 503, Map.of("ok", false));
            return;
        }
        try {
            boolean accepted = PosterCandidateClient.production().submit(Web.param(req, "url"),
                    Web.param(req, "observedAt")).get(11, TimeUnit.SECONDS);
            Web.json(resp, accepted ? 202 : 503, Map.of("ok", accepted));
        } catch (Exception e) {
            Web.json(resp, 503, Map.of("ok", false));
        }
    }
}
