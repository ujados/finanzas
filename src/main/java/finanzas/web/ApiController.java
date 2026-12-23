package finanzas.web;

import finanzas.Workspace;
import finanzas.compute.Ledger;
import finanzas.compute.Report;
import finanzas.excel.ExcelReport;
import finanzas.fn.Fn;
import finanzas.ingest.Ingestion;
import finanzas.io.DataStore;
import finanzas.io.Num;
import finanzas.model.Movement;
import finanzas.model.Records.Category;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;
import finanzas.web.Views.ForecastRow;
import finanzas.web.Views.ImportResult;
import finanzas.web.Views.MovementPage;
import finanzas.web.Views.Overview;
import finanzas.web.Views.SnapshotForm;
import finanzas.web.Views.SnapshotResult;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.FileSystemUtils;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * API de la página. Los métodos son {@code synchronized} porque cada cambio lee un CSV entero y lo vuelve a escribir:
 * dos a la vez se pisarían.
 */
@RestController
@RequestMapping("/api")
class ApiController {

    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    /** «1.234» puede ser mil doscientos o uno con veintitrés: mejor preguntar que guardar mil veces menos. */
    private static final Pattern AMBIGUOUS_AMOUNT = Pattern.compile("-?\\d{1,3}(\\.\\d{3})+");

    private final Workspace workspace;

    ApiController(Workspace workspace) { this.workspace = workspace; }

    record CategoryChange(String key, String category) {}

    record NewPosition(String broker, String instrument, String isin, String type, String value, String cost) {}

    record NewSnapshot(List<NewPosition> positions, Map<String, String> others) {}

    record ErrorMessage(String error) {}

    @GetMapping("/overview")
    synchronized Overview overview() throws IOException {
        DataStore st = workspace.store();
        Ledger ledger = new Ledger(st.movements(), st.categories());
        return new Overview(LocalDate.now(), workspace.root().normalize().toString(), ledger.categories().stream().map(Category::name).toList(),
                ledger.movements().stream().filter(Movement::isUncategorized).count(), Files.exists(workspace.excelFile()),
                Guide.of(LocalDate.now(), ledger, st.snapshots().stream().map(Snapshot::date).max(Comparator.naturalOrder()),
                        workspace.isExcelUpToDate()),
                Views.sources(ledger, st.trTransactions(), st.positions(), st.brokerMovements()),
                ledger.movements().isEmpty() ? null : Views.summary(workspace.report()));
    }

    // ------------------------------------------------------------------ movimientos
    @GetMapping("/movements")
    synchronized MovementPage movements(@RequestParam(defaultValue = "") String text,
                                        @RequestParam(defaultValue = "false") boolean uncategorized) throws IOException {
        return Views.movements(workspace.store().movements(), text, uncategorized);
    }

    @PutMapping("/movements/{index}/category")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    synchronized void recategorize(@PathVariable int index, @RequestBody CategoryChange change) throws IOException {
        workspace.backUp(LocalDate.now());
        workspace.recategorize(index, change.key(), change.category());
    }

    // ------------------------------------------------------------------ importar
    /** Sin {@code save} solo dice qué entraría. */
    @PostMapping("/import")
    synchronized ImportResult importStatements(@RequestParam("files") List<MultipartFile> files,
                                               @RequestParam(defaultValue = "false") boolean save) throws IOException {
        Path dir = Files.createTempDirectory("finanzas-");
        try {
            Ingestion.Result r = workspace.readStatements(IntStream.range(0, files.size()).boxed()
                    .map(Fn.io(i -> store(files.get(i), Files.createDirectory(dir.resolve(String.valueOf(i)))))).toList());
            if (save) {
                workspace.backUp(LocalDate.now());
                workspace.save(r);
            }
            return Views.imported(r, save);
        } catch (IOException | UncheckedIOException e) {
            throw new IllegalArgumentException(withoutFolder(String.valueOf(e.getMessage()), dir), e);
        } finally {
            FileSystemUtils.deleteRecursively(dir);
        }
    }

    /** El nombre lo pone quien sube el fichero: no puede salirse de la carpeta ni llevar caracteres que Windows rechace. */
    private static Path store(MultipartFile file, Path dir) throws IOException {
        String name = Objects.requireNonNullElse(file.getOriginalFilename(), "").replaceAll("[^\\p{L}\\p{N} ()_.-]", "_").strip();
        Path target = dir.resolve(name.matches("\\.*") ? "extracto" : name);
        file.transferTo(target);
        return target;
    }

    /** En los errores interesa el nombre del fichero, no la carpeta temporal donde se ha leído. */
    private static String withoutFolder(String message, Path dir) {
        String separator = Pattern.quote(File.separator);
        return message.replaceAll(Pattern.quote(dir.toString()) + separator + "\\d+" + separator, "");
    }

    // ------------------------------------------------------------------ foto de patrimonio
    @GetMapping("/snapshot")
    synchronized SnapshotForm snapshotForm() throws IOException {
        DataStore st = workspace.store();
        return Views.snapshotForm(LocalDate.now(), new Ledger(st.movements(), st.categories()), st.snapshots(), st.positions(),
                st.brokerMovements());
    }

    /** La foto es siempre la de hoy. Una inversión a 0 es que ya no está, y no se guarda. */
    @PostMapping("/snapshot")
    synchronized SnapshotResult takeSnapshot(@RequestBody NewSnapshot s) throws IOException {
        LocalDate today = LocalDate.now();
        List<Position> positions = s.positions().stream().map(p -> position(today, p))
                .filter(p -> p.isCash() || p.value().signum() != 0).toList();
        Map<String, BigDecimal> others = s.others().entrySet().stream()
                .collect(Fn.toOrderedMap(Map.Entry::getKey, e -> required(e.getKey(), e.getValue())));

        workspace.backUp(today);
        Workspace.Taken taken = workspace.takeSnapshot(today, others,
                Position.replacing(workspace.store().positions(), today, positions));
        return new SnapshotResult(today, taken.snapshot().balances(), taken.snapshot().total(),
                taken.forecast().map(f -> ForecastRow.of(f, false)).orElse(null));
    }

    private static Position position(LocalDate date, NewPosition p) {
        if (p.instrument().isBlank()) throw new IllegalArgumentException("Falta el nombre de una inversión de " + p.broker());
        String what = p.instrument().strip() + " (" + p.broker() + ")";
        return new Position(date, p.broker(), p.instrument().strip(), p.isin().strip(), p.type(), required(what, p.value()),
                amount(what, p.cost()).orElse(null));
    }

    private static BigDecimal required(String what, String text) {
        return amount(what, text).orElseThrow(() -> new IllegalArgumentException("Falta el valor de " + what));
    }

    private static Optional<BigDecimal> amount(String what, String text) {
        if (AMBIGUOUS_AMOUNT.matcher(text.strip()).matches()) {
            throw new IllegalArgumentException("«" + text.strip() + "» en " + what
                    + " es ambiguo: escribe los céntimos (1.234,00) o quita el punto (1234)");
        }
        try {
            return Optional.ofNullable(Num.parseLoose(text));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("«" + text.strip() + "» en " + what + " no es un importe", e);
        }
    }

    // ------------------------------------------------------------------ Excel
    /** Recalcula computed/ y genera el Excel, como {@code fz all}. */
    @PostMapping("/excel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    synchronized void generateExcel() throws IOException {
        Report r = workspace.report();
        workspace.writeComputed(r);
        ExcelReport.write(r, workspace.excelFile());
    }

    @GetMapping("/excel")
    ResponseEntity<Resource> downloadExcel() {
        Path file = workspace.excelFile();
        if (!Files.exists(file)) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("gastos_central_" + LocalDate.now() + ".xlsx").build().toString())
                .body(new FileSystemResource(file));
    }

    // ------------------------------------------------------------------ errores
    /** Los que el usuario puede entender y arreglar; los demás siguen siendo un 500. */
    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class, IOException.class, UncheckedIOException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ErrorMessage onError(Exception e) { return new ErrorMessage(String.valueOf(e.getMessage())); }
}
