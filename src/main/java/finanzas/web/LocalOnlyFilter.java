package finanzas.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Set;

/**
 * Escuchar solo en 127.0.0.1 no basta: cualquier web abierta en el mismo navegador puede mandar peticiones a localhost.
 * Se exige que la dirección sea la local (contra DNS rebinding) y, para cambiar algo, una cabecera propia, que otra web
 * no puede poner sin un permiso CORS que aquí no se da.
 */
@Component
class LocalOnlyFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Finanzas";
    private static final Set<String> HOSTS = Set.of("localhost", "127.0.0.1"), READ_METHODS = Set.of("GET", "HEAD");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean allowed = HOSTS.contains(request.getServerName())
                && (READ_METHODS.contains(request.getMethod()) || request.getHeader(HEADER) != null);
        if (!allowed) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        response.setHeader("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'");
        response.setHeader("X-Content-Type-Options", "nosniff");
        if (request.getRequestURI().startsWith("/api/")) response.setHeader("Cache-Control", "no-store");
        chain.doFilter(request, response);
    }
}
