package io.github.drsmin.sysmri.web;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/** {@link RawEndpoint} 를 서블릿 하나로(D-089). 경로 하나에 정확히 묶는다. */
final class RawEndpointServlet extends HttpServlet {

  private static final long serialVersionUID = 1L;

  private final transient RawEndpoint endpoint;

  RawEndpointServlet(RawEndpoint endpoint) {
    this.endpoint = endpoint;
  }

  @Override
  protected void service(HttpServletRequest req, HttpServletResponse resp) throws IOException {
    RawEndpoint.Reply r = endpoint.handle(req.getMethod(), req::getHeader, req.getInputStream());
    resp.setStatus(r.status());
    r.headers().forEach(resp::setHeader);
    if (r.body() == null) {
      resp.setContentLength(0);
      return;
    }
    byte[] b = r.body().getBytes(StandardCharsets.UTF_8);
    resp.setContentLength(b.length);
    try (OutputStream os = resp.getOutputStream()) {
      os.write(b);
    }
  }
}
