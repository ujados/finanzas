package finanzas.web;

import finanzas.Workspace;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.PortInUseException;
import org.springframework.context.ApplicationContextException;
import org.springframework.context.annotation.Bean;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;

/** Interfaz web local. Es otra entrada, como la CLI: las operaciones son las de {@link Workspace}. */
@SpringBootApplication
public class WebApplication {

    /** Arranca el servidor y devuelve su dirección. */
    public static String start(Path root, int port, boolean openBrowser) {
        String url = "http://localhost:" + port;
        try {
            new SpringApplicationBuilder(WebApplication.class).headless(false)
                    .run("--server.port=" + port, "--finanzas.root=" + root.toAbsolutePath());
        } catch (ApplicationContextException e) {
            if (!(e.getCause() instanceof PortInUseException)) throw e;
            throw new IllegalStateException("El puerto " + port + " está ocupado. Si ya tenías la interfaz abierta, entra en " + url
                    + "; si no, elige otro con --port", e);
        }
        if (openBrowser) browse(url);
        return url;
    }

    /** Si no se puede abrir el navegador no pasa nada: la dirección sale por pantalla. */
    private static void browse(String url) {
        try {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI.create(url));
        } catch (IOException | UnsupportedOperationException ignored) {
            // se abre a mano
        }
    }

    @Bean
    Workspace workspace(@Value("${finanzas.root}") String root) { return new Workspace(Path.of(root)); }
}
