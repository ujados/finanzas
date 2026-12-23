package finanzas.web;

import finanzas.Workspace;
import finanzas.io.DataStore;
import finanzas.model.Movement;
import finanzas.model.Records.Position;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.util.FileSystemUtils;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.List;

import static finanzas.TestData.assertMoney;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** La interfaz web sobre una copia de ejemplo/. */
@SpringBootTest
@AutoConfigureMockMvc
class WebTest {

    private static final String TR_EXPORT = """
            transaction_id,date,category,type,asset_class,name,symbol,shares,price,amount,fee,tax,description
            a,2026-04-01T10:00:00Z,TRADING,BUY,FUND,ETF,XX1,1,50,-50,,,Plan
            """;
    private static final String POSITIONS = """
            {"broker":"Trade Republic","instrument":"ETF Mundo","isin":"XX1","type":"INVERSION","value":"%s","cost":"4.400,00"},
            {"broker":"Trade Republic","instrument":"Vendida","isin":"XX2","type":"INVERSION","value":"0","cost":"10"},
            {"broker":"Trade Republic","instrument":"Efectivo","isin":"","type":"EFECTIVO","value":"100","cost":""}""";

    @TempDir
    static Path root;

    @Autowired
    MockMvc web;

    @DynamicPropertySource
    static void dataFolder(DynamicPropertyRegistry registry) { registry.add("finanzas.root", root::toString); }

    @BeforeEach
    void copyExample() throws Exception {
        for (String dir : List.of("data", "computed", "out", "copias")) FileSystemUtils.deleteRecursively(root.resolve(dir));
        FileSystemUtils.copyRecursively(Path.of("ejemplo/data"), root.resolve("data"));
    }

    private static DataStore store() { return new Workspace(root).store(); }

    private static String movementsFile() throws Exception { return Files.readString(root.resolve("data/movements.csv")); }

    private static Path backup() { return root.resolve("copias").resolve(LocalDate.now().toString()); }

    private ResultActions send(HttpMethod method, String url, String json) throws Exception {
        return web.perform(request(method, url).header(LocalOnlyFilter.HEADER, "1").contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions upload(String name, String content, boolean save) throws Exception {
        return web.perform(multipart("/api/import").file(new MockMultipartFile("files", name, null, content.getBytes(StandardCharsets.UTF_8)))
                .param("save", String.valueOf(save)).header(LocalOnlyFilter.HEADER, "1"));
    }

    private ResultActions snapshot(String value) throws Exception {
        return send(HttpMethod.POST, "/api/snapshot", "{\"positions\":[" + POSITIONS.formatted(value) + "],\"others\":{}}");
    }

    @Test
    void overviewShowsTheSameFiguresAsTheReport() throws Exception {
        web.perform(get("/api/overview")).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.year", is(2026)))
                .andExpect(jsonPath("$.summary.yearEndSavings", is(28616.62)))
                .andExpect(jsonPath("$.sources[2].name", is("Trade Republic")))
                .andExpect(jsonPath("$.summary.forecasts.length()", is(3)));
    }

    @Test
    void overviewWorksBeforeTheFirstImport() throws Exception {
        Files.delete(root.resolve("data/movements.csv"));
        web.perform(get("/api/overview")).andExpect(status().isOk()).andExpect(jsonPath("$.summary").isEmpty());
    }

    @Test
    void importPreviewsFirstAndSavesOnlyWhenAsked() throws Exception {
        int before = store().trTransactions().size();
        upload("tr.csv", TR_EXPORT, false).andExpect(status().isOk()).andExpect(jsonPath("$.operations.length()", is(1)));
        assertEquals(before, store().trTransactions().size());
        assertFalse(Files.exists(backup()));

        upload("tr.csv", TR_EXPORT, true).andExpect(status().isOk());
        assertEquals(before + 1, store().trTransactions().size());
        upload("tr.csv", TR_EXPORT, true).andExpect(jsonPath("$.operations.length()", is(0)));
        assertEquals(before + 1, store().trTransactions().size());
        assertEquals(before, new DataStore(backup()).trTransactions().size()); // la copia es de antes del primer cambio
    }

    @Test
    void importExplainsWhatItCannotRead() throws Exception {
        upload("notas.txt", "hola", false).andExpect(status().isOk()).andExpect(jsonPath("$.files[0].supported", is(false)));
        upload("../../raro.xls", "hola", true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is(".._.._raro.xls: no es un .xls de banco reconocible")));
    }

    @Test
    void categoryChangesOnlyThatMovement() throws Exception {
        List<Movement> before = store().movements();
        Movement m = before.get(5);
        String change = "{\"key\":\"" + m.dedupKey() + "\",\"category\":\"%s\"}";
        send(HttpMethod.PUT, "/api/movements/5/category", change.formatted("Bizum enviado")).andExpect(status().isNoContent());
        List<Movement> after = store().movements();
        assertEquals(m.withCategory("Bizum enviado"), after.get(5));
        assertEquals(before.size(), after.size());
        assertEquals(before.subList(6, before.size()), after.subList(6, after.size()));

        String saved = movementsFile();
        send(HttpMethod.PUT, "/api/movements/5/category", change.formatted("Inventada")).andExpect(status().isBadRequest());
        send(HttpMethod.PUT, "/api/movements/6/category", change.formatted("Bizum enviado")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("recarga la página")));
        assertEquals(saved, movementsFile());
    }

    @Test
    void movementsCanBeSearched() throws Exception {
        web.perform(get("/api/movements").param("text", "HIPOTECA")).andExpect(status().isOk())
                .andExpect(jsonPath("$.total", greaterThan(0)))
                .andExpect(jsonPath("$.rows[0].category", is("Vivienda - Hipoteca")));
        web.perform(get("/api/movements").param("text", "no existe esto")).andExpect(jsonPath("$.total", is(0)));
    }

    @Test
    void snapshotSavesPositionsTotalAndForecast() throws Exception {
        List<Position> before = store().positions();
        int forecasts = store().forecasts().size();
        snapshot("5.000,50").andExpect(status().isOk()).andExpect(jsonPath("$.balances['Trade Republic']", is(5100.5)));

        List<Position> today = Position.of(store().positions(), "Trade Republic", LocalDate.now());
        assertEquals(2, today.size()); // la vendida (0) no se guarda
        assertMoney("4400", today.getFirst().cost());
        assertEquals(before, store().positions().subList(0, before.size()));
        assertMoney("5100.50", store().snapshots().getLast().get("Trade Republic"));
        assertEquals(forecasts + 1, store().forecasts().size());

        snapshot("6000").andExpect(status().isOk()); // el mismo día: sustituye
        assertEquals(before.size() + 2, store().positions().size());
        assertEquals(forecasts + 1, store().forecasts().size());
    }

    @Test
    void snapshotFormProposesCashAndCostsButNotValues() throws Exception {
        web.perform(get("/api/snapshot")).andExpect(jsonPath("$.brokers[0].positions[1].newValue").isEmpty());

        Files.writeString(root.resolve("data/positions.csv"), """
                2026-04-06,MyInvestor,Fondo Mundo Index,,INVERSION,1050,1000
                2026-04-06,MyInvestor,Efectivo,,EFECTIVO,500,
                """, StandardOpenOption.APPEND);
        upload("mi.csv", """
                Fecha de operación;Fecha de valor;Concepto;Importe;Divisa
                15/04/2026;16/04/2026;FONDO MUNDO;-149,99;EUR
                09/04/2026;09/04/2026;;250;EUR
                """, true).andExpect(status().isOk()).andExpect(jsonPath("$.operations.length()", is(2)));
        web.perform(get("/api/snapshot")).andExpect(status().isOk())
                .andExpect(jsonPath("$.brokers[1].updatedUntil", is("2026-04-15")))
                .andExpect(jsonPath("$.brokers[1].positions[0].newValue").isEmpty())
                .andExpect(jsonPath("$.brokers[1].positions[0].cost", is(1149.99)))
                .andExpect(jsonPath("$.brokers[1].positions[1].newValue", is(600.01)))
                .andExpect(jsonPath("$.brokers[0].updatedUntil").isEmpty());
    }

    @Test
    void snapshotRejectsDoubtfulAmountsWithoutSavingAnything() throws Exception {
        List<Position> before = store().positions();
        snapshot("1.234").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error", containsString("ambiguo")));
        snapshot("").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error", is("Falta el valor de ETF Mundo (Trade Republic)")));
        snapshot("mucho").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error", containsString("no es un importe")));
        assertEquals(before, store().positions());
    }

    @Test
    void excelIsGeneratedAndDownloaded() throws Exception {
        web.perform(get("/api/excel")).andExpect(status().isNotFound());
        web.perform(get("/api/overview")).andExpect(jsonPath("$.guide.steps[3].done", is(false)));
        web.perform(post("/api/excel").header(LocalOnlyFilter.HEADER, "1")).andExpect(status().isNoContent());
        web.perform(get("/api/overview")).andExpect(jsonPath("$.guide.steps[3].done", is(true)));
        assertTrue(Files.exists(root.resolve("computed/resumen.csv")));
        web.perform(get("/api/excel")).andExpect(status().isOk())
                .andExpect(content().bytes(Files.readAllBytes(root.resolve("out/gastos_central.xlsx"))));
    }

    @Test
    void busyPortIsExplained() throws Exception {
        try (var other = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            var e = assertThrows(IllegalStateException.class, () -> WebApplication.start(root, other.getLocalPort(), false));
            assertTrue(e.getMessage().startsWith("El puerto " + other.getLocalPort() + " está ocupado"), e.getMessage());
        }
    }

    @Test
    void otherWebsitesCannotReadOrChangeAnything() throws Exception {
        String before = movementsFile();
        web.perform(get("http://malvada.example/api/overview")).andExpect(status().isForbidden()).andExpect(content().string(""));
        web.perform(multipart("/api/import").file(new MockMultipartFile("files", "tr.csv", null, TR_EXPORT.getBytes(StandardCharsets.UTF_8)))
                .param("save", "true")).andExpect(status().isForbidden());
        web.perform(post("/api/excel")).andExpect(status().isForbidden());
        assertEquals(before, movementsFile());
        assertFalse(Files.exists(root.resolve("out")));
    }
}
