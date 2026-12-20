package dev.solomaster.learning;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
class LearningRequestFilter extends OncePerRequestFilter {
  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getServletPath();
    if (path.startsWith("/learning/") || path.equals("/")) {
      response.setHeader("Cache-Control", "no-store");
      response.setHeader(
          "Content-Security-Policy",
          "default-src 'self'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'");
      response.setHeader("Referrer-Policy", "no-referrer");
      if ("POST".equals(request.getMethod())) {
        if (request.getContentLengthLong() < 0 || request.getContentLengthLong() > 65536) {
          response.setStatus(413);
          return;
        }
        if (!"1".equals(request.getHeader("X-Solo-Master"))) {
          response.setStatus(403);
          return;
        }
      }
    }
    chain.doFilter(request, response);
  }
}
