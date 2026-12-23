package finanzas;

import finanzas.compute.Report;
import finanzas.compute.Validation;
import finanzas.excel.ExcelReport;
import finanzas.fn.Fn;
import finanzas.ingest.Categorizer;
import finanzas.ingest.Categorizer.Classified;
import finanzas.ingest.Ingestion;
import finanzas.ingest.LedgerMerger.Merged;
import finanzas.io.Num;
import finanzas.model.Movement;
import finanzas.model.Records.Snapshot;
import finanzas.web.WebApplication;

import java.io.IOException;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * CLI del proyecto. Uso: {@code ./fz <comando> [opciones]}
 * <pre>
 *   ingest &lt;ficheros...&gt; [--dry-run]   importa exports de Santander/imagin (.xls) y Trade Republic/MyInvestor (.csv)
 *   snapshot [fecha] [Cuenta=valor ...]   foto de patrimonio (bancos: último saldo; brókers: positions.csv) y previsión de ese día
 *   compute                              recalcula computed/*.csv
 *   excel [--out fichero.xlsx]           genera el Excel (por defecto out/gastos_central.xlsx)
 *   all                                  compute + excel (por defecto si no pones comando)
 *   status                               cortes por cuenta, última foto y avisos
 *   web [--port n] [--no-browser]        abre la interfaz en el navegador
 *   audit [anio]                         mide cuánto acierta el categorizador contra tu histórico
 * </pre>
 * Carpeta de datos: {@code --root <dir>}, o la variable de entorno FINANZAS_HOME, o el directorio actual.
 * <p>
 * Es la capa de efectos: lee, imprime y guarda. Los cálculos están en funciones puras de los demás paquetes.
 */
public final class App {

    private static final int MAX_MISMATCHES = 40, MAX_SKIPPED = 20, DEFAULT_PORT = 8750;
    private static final Set<String> OPTIONS = Set.of("--dry-run", "--out", "--help", "--port", "--no-browser");

    private final Workspace workspace;
    private final PrintStream out;

    App(Workspace workspace, PrintStream out) {
        this.workspace = workspace;
        this.out = out;
    }

    public static void main(String[] args) {
        // Sin autoflush: con él, cada trozo de cada printf es una escritura (segundos en una importación grande).
        PrintStream out = new PrintStream(System.out, false, StandardCharsets.UTF_8);
        int exitCode = run(List.of(args), Optional.ofNullable(System.getenv("FINANZAS_HOME")), out);
        out.flush();
        if (exitCode != 0) System.exit(exitCode);
    }

    /** Ejecuta un comando y devuelve el código de salida. */
    static int run(List<String> args, Optional<String> home, PrintStream out) {
        try {
            Path root = Path.of(option(args, "--root").or(() -> home.filter(h -> !h.isBlank())).orElse("."));
            List<String> rest = withoutOption(args, "--root");
            // Una errata como --dryrun no puede acabar guardando datos.
            rest.stream().filter(a -> a.startsWith("--") && !OPTIONS.contains(a)).findFirst().ifPresent(a -> {
                throw new IllegalArgumentException("Opción desconocida: " + a);
            });
            App app = new App(new Workspace(root), out);
            return app.runCommand(rest.isEmpty() ? "all" : rest.getFirst(), rest.stream().skip(1).toList());
        } catch (IOException | RuntimeException e) {
            out.println("ERROR: " + e.getMessage());
            return 1;
        }
    }

    private int runCommand(String cmd, List<String> args) throws IOException {
        switch (cmd) {
            case "ingest" -> ingest(args);
            case "snapshot" -> snapshot(args);
            case "compute" -> compute(workspace.report());
            case "excel" -> excel(workspace.report(), args);
            case "all" -> {
                Report r = workspace.report();
                compute(r);
                excel(r, args);
            }
            case "status" -> status(workspace.report());
            case "web" -> web(args);
            case "audit" -> audit(args);
            case "help", "-h", "--help" -> help();
            default -> {
                out.println("Comando desconocido: " + cmd);
                help();
                return 2;
            }
        }
        return 0;
    }

    /** Valor de {@code name value} en los argumentos, si está. */
    private static Optional<String> option(List<String> args, String name) {
        int i = args.indexOf(name);
        if (i < 0) return Optional.empty();
        if (i + 1 >= args.size()) throw new IllegalArgumentException("Falta el valor de " + name);
        return Optional.of(args.get(i + 1));
    }

    private static List<String> withoutOption(List<String> args, String name) {
        int i = args.indexOf(name);
        return i < 0 ? args : Fn.concat(args.subList(0, i), args.subList(i + 2, args.size()));
    }

    private void help() {
        out.println("""
                finanzas — ledger en CSV + cálculos + Excel
                  ingest <ficheros...> [--dry-run]  importa exports (Santander/imagin .xls, Trade Republic/MyInvestor .csv)
                  snapshot [AAAA-MM-DD] ["Cuenta=valor" ...]  foto de patrimonio y previsión de ese día
                  compute                           recalcula computed/*.csv
                  excel [--out fichero.xlsx]        genera out/gastos_central.xlsx
                  all                               compute + excel (por defecto)
                  status                            cortes por cuenta, última foto y avisos
                  web [--port n] [--no-browser]     abre la interfaz en el navegador
                  audit [anio]                      acierto del categorizador contra el histórico
                Carpeta de datos: --root <dir>, o FINANZAS_HOME, o el directorio actual""");
    }

    // ------------------------------------------------------------------ ingest
    private void ingest(List<String> args) throws IOException {
        List<Path> files = args.stream().filter(a -> !a.equals("--dry-run")).map(Path::of).toList();
        if (files.isEmpty()) throw new IllegalArgumentException("Indica los ficheros a importar (p. ej. raw/*)");
        Ingestion.Result r = workspace.readStatements(files.stream().filter(Predicate.not(Files::isDirectory)).toList());

        print(r);
        if (args.contains("--dry-run")) {
            out.println("(--dry-run: no se ha guardado nada)");
            return;
        }
        workspace.save(r);
        out.println("Guardado en data/. Siguiente: revisa categorías, ./fz snapshot <fecha> y ./fz");
    }

    private void print(Ingestion.Result r) {
        r.unsupported().forEach(f -> out.printf("  %-45s (ignorado: formato no soportado)%n", f.source().getFileName()));
        r.newTr().forEach(t -> out.printf("  %-45s Trade Republic: %d operaciones nuevas%n",
                t.source().getFileName(), t.transactions().size()));
        r.newMyInvestor().forEach(m -> out.printf("  %-45s MyInvestor: %d movimientos nuevos de la cuenta%n",
                m.source().getFileName(), m.movements().size()));
        r.banks().forEach(b -> out.printf("  %-45s %s: %d nuevos, %d ya estaban%n", b.statement().source().getFileName(),
                b.statement().account(), b.added().size(), b.alreadyPresent()));
        r.banks().stream().filter(b -> !b.skipped().isEmpty()).forEach(this::warnSkipped);

        if (!r.classified().isEmpty()) {
            out.println();
            out.println("Movimientos nuevos:");
            r.classified().forEach(c -> out.printf("  %s %-10s %10s  %-30s [%s] %s%n", c.movement().date(),
                    c.movement().account(), Num.money(c.movement().amount()), c.result().category(),
                    c.result().source().label(), truncate(c.movement().description(), 50)));
        }
        out.println();
        out.printf("Total: %d movimientos nuevos (%d sin categoría), %d operaciones TR nuevas.%n",
                r.classified().size(), r.uncategorizedCount(), r.newTrCount());
        r.declaredBalances().forEach((account, balance) ->
                out.printf("Saldo declarado por %s en el export: %s €%n", account, Num.money(balance)));
    }

    private void warnSkipped(Merged b) {
        out.println();
        out.printf("⚠ %s: %d movimientos NO importados: son anteriores a lo último registrado de %s y no están en el ledger.%n",
                b.statement().source().getFileName(), b.skipped().size(), b.statement().account());
        out.println("  Si faltan de verdad, añádelos a mano en data/movements.csv:");
        b.skipped().stream().limit(MAX_SKIPPED).forEach(m -> out.printf("  %s %10s  %s%n", m.date(), Num.money(m.amount()),
                truncate(m.description(), 50)));
        if (b.skipped().size() > MAX_SKIPPED) out.printf("  … y %d más%n", b.skipped().size() - MAX_SKIPPED);
    }

    private static String truncate(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }

    // ------------------------------------------------------------------ snapshot
    /**
     * Añade/reemplaza una foto de patrimonio y la previsión de ese día ({@link Workspace#takeSnapshot}).
     * Se puede forzar cualquier cuenta con {@code Cuenta=valor} (p. ej. {@code "Santander=1.234,56"}).
     */
    private void snapshot(List<String> args) throws IOException {
        Map<Boolean, List<String>> byKind = args.stream().collect(Collectors.partitioningBy(a -> a.indexOf('=') > 0));
        Map<String, BigDecimal> forced = byKind.get(true).stream().map(a -> a.split("=", 2))
                .collect(Fn.toOrderedMap(p -> p[0].trim(), p -> forcedValue(p[0], p[1])));
        LocalDate date = byKind.get(false).stream().reduce((a, b) -> b).map(LocalDate::parse).orElseGet(LocalDate::now);

        Workspace.Taken taken = workspace.takeSnapshot(date, forced, workspace.store().positions());
        Snapshot s = taken.snapshot();
        out.println("Foto " + date + ":" + s.balances().entrySet().stream()
                .map(e -> " " + e.getKey() + " " + Num.money(e.getValue()) + " ·").collect(Collectors.joining())
                + " TOTAL " + Num.money(s.total()) + " €");
        out.println("(bancos = saldo del último movimiento importado; brókers = suma de positions.csv; fuerza valores con Cuenta=valor)");
        out.println(taken.forecast().map(f -> "Previsión guardada en data/forecasts.csv: cierre " + f.year() + " con ahorro " + Num.money(f.savings())
                        + " € y patrimonio " + Num.money(f.yearEndNetWorth()) + " €")
                .orElse("(sin previsión: solo se guarda con la foto más reciente y con movimientos en el ledger)"));
    }

    private static BigDecimal forcedValue(String account, String value) {
        return Optional.ofNullable(Num.parseLoose(value))
                .orElseThrow(() -> new IllegalArgumentException("Falta el valor de " + account.trim()));
    }

    // ------------------------------------------------------------------ compute / excel
    private void compute(Report r) throws IOException {
        int files = workspace.writeComputed(r);
        out.printf("computed/: %d ficheros. Periodo %d, %d meses reales. Ahorro real %s € · cierre %s € · patrimonio fin %d %s €%n",
                files, r.sim().year(), r.sim().actualMonths(), Num.money(r.sim().actual().totalSavings()),
                Num.money(r.sim().yearEnd().totalSavings()), r.sim().year(), Num.money(r.sim().yearEndNetWorth()));
        if (r.validation().warningCount() > 0) out.printf("Validación: %d aviso(s) → ./fz status%n", r.validation().warningCount());
    }

    private void excel(Report r, List<String> args) throws IOException {
        Path target = option(args, "--out").map(Path::of).orElseGet(workspace::excelFile);
        ExcelReport.write(r, target);
        out.println("Excel generado: " + target.normalize());
    }

    // ------------------------------------------------------------------ status
    private void status(Report r) {
        out.println("Datos por cuenta:");
        r.ledger().lastDateByAccount().forEach((k, v) -> out.printf("  %-12s hasta %s → próxima descarga desde %s%n", k, v, v.plusDays(1)));
        r.lastSnapshot().ifPresent(s -> out.printf("Última foto de patrimonio: %s → %s €%n", s.date(), Num.money(s.total())));
        out.printf("Simulación: %d, %d meses reales (corte %s)%n", r.sim().year(), r.sim().actualMonths(), r.sim().dataCutoff());
        out.println("Validación:");
        r.validation().checks().forEach(c -> {
            boolean ok = c.status() == Validation.Status.OK;
            out.printf("  [%s] %s: %s%s%n", ok ? " ok " : "AVISO", c.name(), c.value(),
                    ok || c.detail().isBlank() ? "" : " — " + c.detail());
        });
    }

    // ------------------------------------------------------------------ web
    /** Arranca la interfaz web. Vuelve enseguida: el proceso sigue vivo mientras lo esté el servidor. */
    private void web(List<String> args) throws IOException {
        if (workspace.createIfMissing()) {
            out.println("Carpeta de datos nueva en " + workspace.root().toAbsolutePath().normalize()
                    + ". Si ya tenías una, indícala con --root o FINANZAS_HOME.");
        }
        int port = option(args, "--port").map(Integer::parseInt).orElse(DEFAULT_PORT);
        String url = WebApplication.start(workspace.root(), port, !args.contains("--no-browser"));
        out.println("Interfaz abierta en " + url + " (solo se puede usar desde este ordenador).");
        out.println("Para cerrarla, cierra esta ventana o pulsa Ctrl+C.");
    }

    // ------------------------------------------------------------------ audit
    /** Recategoriza un año con lo aprendido SOLO de lo anterior a cada movimiento y lo compara con tu categoría real. */
    private void audit(List<String> args) throws IOException {
        List<Movement> all = workspace.store().movements();
        if (all.isEmpty()) throw new IllegalStateException("Ledger vacío");
        int year = args.isEmpty() ? all.getLast().date().getYear() : Integer.parseInt(args.getFirst());
        List<Movement> previous = all.stream().filter(m -> m.date().getYear() < year).toList();
        List<Movement> ofYear = all.stream().filter(m -> m.date().getYear() == year).toList();

        // Después de juzgar cada uno, aprende la categoría real (como pasaría mes a mes).
        List<Classified> judged = Categorizer.load(workspace.rulesFile(), previous).classify(ofYear, (m, proposed) -> m);
        long hits = judged.stream().filter(App::isHit).count();
        out.printf("Auditoría %d: %d/%d aciertos (%.1f%%)%n", year, hits, judged.size(),
                judged.isEmpty() ? 0.0 : 100.0 * hits / judged.size());
        judged.stream().collect(Collectors.groupingBy(c -> c.result().source(), LinkedHashMap::new, Collectors.toList()))
                .forEach((source, cs) -> out.printf("  %-15s %4d movimientos, %4d aciertos%n", source.code(), cs.size(),
                        cs.stream().filter(App::isHit).count()));
        out.println("Discrepancias (máx. " + MAX_MISMATCHES + "):");
        judged.stream().filter(Predicate.not(App::isHit)).limit(MAX_MISMATCHES).forEach(c -> out.printf(
                "  %s %10s  real=%-28s propuesta=%-28s [%s] %s%n", c.movement().date(), Num.money(c.movement().amount()),
                c.movement().category(), c.result().category(), c.result().source().code(), truncate(c.movement().description(), 45)));
    }

    private static boolean isHit(Classified c) {
        return c.result().category().equals(c.movement().category());
    }
}
