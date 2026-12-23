package finanzas;

import finanzas.compute.ComputedWriter;
import finanzas.compute.Forecasts;
import finanzas.compute.Ledger;
import finanzas.compute.Report;
import finanzas.compute.Simulation;
import finanzas.compute.Snapshots;
import finanzas.fn.Fn;
import finanzas.ingest.Categorizer;
import finanzas.ingest.Ingestion;
import finanzas.io.DataStore;
import finanzas.model.Movement;
import finanzas.model.Records.Category;
import finanzas.model.Records.Forecast;
import finanzas.model.Records.Position;
import finanzas.model.Records.Snapshot;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;

/** Una carpeta de datos y las operaciones completas sobre ella (leer, calcular y guardar), comunes a la CLI y a la web. */
public record Workspace(Path root) {

    /** Una foto recién hecha y la previsión de ese día, si la tiene. */
    public record Taken(Snapshot snapshot, Optional<Forecast> forecast) {}

    public DataStore store() { return new DataStore(root.resolve("data")); }

    public Path rulesFile() { return root.resolve("reglas.csv"); }

    public Path excelFile() { return root.resolve("out/gastos_central.xlsx"); }

    /** Si el Excel es posterior al último cambio de los datos. */
    public boolean isExcelUpToDate() throws IOException {
        if (!Files.exists(excelFile()) || !Files.isDirectory(store().dir())) return false;
        FileTime generated = Files.getLastModifiedTime(excelFile());
        try (var files = Files.list(store().dir())) {
            return files.map(Fn.io(Files::getLastModifiedTime)).noneMatch(changed -> changed.compareTo(generated) > 0);
        }
    }

    /**
     * Prepara una carpeta de datos nueva: {@code data/} con el catálogo de categorías de partida y {@code raw/} para los
     * extractos. Si ya hay {@code data/} no toca nada. Devuelve si la ha creado.
     */
    public boolean createIfMissing() throws IOException {
        if (Files.isDirectory(store().dir())) return false;
        Files.createDirectories(store().dir());
        Files.createDirectories(root.resolve("raw"));
        try (var in = Workspace.class.getResourceAsStream("/plantilla/categories.csv")) {
            if (in == null) throw new IOException("Falta plantilla/categories.csv en el classpath");
            Files.copy(in, store().dir().resolve("categories.csv"));
        }
        return true;
    }

    public Report report() throws IOException { return Report.build(store()); }

    public int writeComputed(Report r) throws IOException { return ComputedWriter.write(r, root.resolve("computed")); }

    /** Qué entraría al importar esos extractos. No guarda nada: para eso está {@link #save}. */
    public Ingestion.Result readStatements(List<Path> files) throws IOException {
        List<Movement> ledger = store().movements();
        return Ingestion.integrate(new Ingestion.Existing(ledger, store().trTransactions(), store().brokerMovements()), Categorizer.load(rulesFile(), ledger),
                files.stream().map(Fn.io(Ingestion::read)).toList());
    }

    public void save(Ingestion.Result r) throws IOException {
        store().saveMovements(r.updated().ledger());
        if (r.newTrCount() > 0) store().saveTrTransactions(r.updated().transactions());
        if (r.newBrokerMovementCount() > 0) store().saveBrokerMovements(r.updated().brokerMovements());
    }

    /**
     * Guarda una foto de patrimonio ({@link Snapshots#build}) y la previsión de cierre de ese día, que si no se perdería al
     * recalcular. {@code positions} son todas las posiciones, no solo las de esa fecha; si han cambiado, también se guardan.
     */
    public Taken takeSnapshot(LocalDate date, Map<String, BigDecimal> forced, List<Position> positions) throws IOException {
        DataStore st = store();
        List<Snapshot> previous = st.snapshots();
        Ledger ledger = new Ledger(st.movements(), st.categories());
        Snapshot s = Snapshots.build(date, forced, previous, ledger.lastBalanceByAccount(), positions);
        List<Snapshot> snapshots = Snapshots.with(previous, s);
        // Una foto con fecha pasada no tiene previsión: la simulación parte de los datos y la foto de hoy, no de los de entonces.
        Optional<Forecast> forecast = ledger.movements().isEmpty() || !snapshots.getLast().equals(s) ? Optional.empty()
                : Optional.of(forecast(st, ledger, snapshots, date));

        if (!positions.equals(st.positions())) st.savePositions(positions);
        st.saveSnapshots(snapshots);
        if (forecast.isPresent()) st.saveForecasts(Forecasts.with(st.forecasts(), forecast.get()));
        return new Taken(s, forecast);
    }

    private static Forecast forecast(DataStore st, Ledger ledger, List<Snapshot> snapshots, LocalDate date) throws IOException {
        Map<String, String> assumptions = st.assumptions();
        return Forecasts.of(Simulation.run(ledger, Simulation.detectPeriod(ledger, assumptions), assumptions, st.plan(), snapshots), date);
    }

    /**
     * Cambia la categoría del movimiento que ocupa la posición {@code index} del ledger. {@code key} es su
     * {@link Movement#dedupKey}: si ya no coincide, el fichero ha cambiado desde que se leyó y no se toca nada.
     */
    public void recategorize(int index, String key, String category) throws IOException {
        List<Movement> ledger = store().movements();
        if (index < 0 || index >= ledger.size() || !ledger.get(index).dedupKey().equals(key)) {
            throw new IllegalArgumentException("Los movimientos han cambiado mientras tanto: recarga la página e inténtalo otra vez");
        }
        if (store().categories().stream().map(Category::name).noneMatch(name -> name.equals(category))) {
            throw new IllegalArgumentException("Categoría desconocida: " + category);
        }
        store().saveMovements(IntStream.range(0, ledger.size())
                .mapToObj(i -> i == index ? ledger.get(i).withCategory(category) : ledger.get(i)).toList());
    }

    /** Copia data/ en copias/&lt;fecha&gt;, una vez al día: así queda cómo estaba todo antes del primer cambio. */
    public void backUp(LocalDate today) throws IOException {
        Path target = root.resolve("copias").resolve(today.toString());
        if (Files.exists(target)) return;
        // Se copia aparte y se renombra al final: una copia interrumpida no puede pasar por buena.
        Path partial = Files.createTempDirectory(Files.createDirectories(target.getParent()), "copiando-");
        try (var files = Files.list(store().dir())) {
            for (Path f : files.filter(Files::isRegularFile).toList()) Files.copy(f, partial.resolve(f.getFileName()));
        }
        Files.move(partial, target);
    }
}
