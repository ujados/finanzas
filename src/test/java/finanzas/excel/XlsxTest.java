package finanzas.excel;

import finanzas.excel.Xlsx.Cell;
import finanzas.excel.Xlsx.Style;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class XlsxTest {

    private static Cell cell(Object value) { return cell(value, Style.BASE); }

    private static Cell cell(Object value, Style style) { return new Cell(value, style); }

    @Test
    void producesAWellFormedOoxmlPackage(@TempDir Path dir) throws Exception {
        Block content = Block.stack(
                Block.row(cell("Fecha", Style.BASE.bold()), cell("Valor", Style.BASE.bold())),
                Block.row(cell("31/12/2025"), cell(new BigDecimal("10.5"), Style.BASE.fmt("#,##0.00 \"€\""))),
                Block.row(cell("01/08/2026"), cell(new BigDecimal("-3"))),
                Block.row(cell(LocalDate.of(2026, 9, 6))));
        Xlsx.Sheet input = Xlsx.Sheet.of("Los 'datos' & cosas", List.of(20.0), content).freeze(1, 0).autoFilter(0, 0, 1, 2)
                .charts(List.of(new Xlsx.Chart(Xlsx.ChartType.LINE, "Evolución <test>", new Xlsx.Range(0, 1, 2),
                        List.of(new Xlsx.Series("Valor", new Xlsx.Range(1, 1, 2), "C00000")), 3, 1, 10, 15, "#,##0")));
        Path f = dir.resolve("t.xlsx");
        Xlsx.save(f, List.of(input));

        Map<String, String> parts = new HashMap<>();
        try (ZipFile z = new ZipFile(f.toFile())) {
            z.stream().forEach(e -> {
                try { parts.put(e.getName(), new String(z.getInputStream(e).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)); }
                catch (Exception ex) { throw new RuntimeException(ex); }
            });
        }
        for (String p : List.of("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/styles.xml", "xl/sharedStrings.xml",
                "xl/worksheets/sheet1.xml", "xl/drawings/drawing1.xml", "xl/charts/chart1.xml")) {
            assertTrue(parts.containsKey(p), "falta " + p);
        }
        var dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        for (var e : parts.entrySet()) {
            dbf.newDocumentBuilder().parse(new ByteArrayInputStream(e.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        String sheet = parts.get("xl/worksheets/sheet1.xml");
        assertTrue(sheet.contains("<v>10.5</v>"));
        assertTrue(sheet.contains("<v>46271</v>"), "la fecha se escribe como número serie");
        assertTrue(sheet.contains("state=\"frozen\""));
        assertTrue(parts.get("xl/charts/chart1.xml").contains("<c:v>Evolución &lt;test&gt;</c:v>") || parts.get("xl/charts/chart1.xml").contains("Evolución &lt;test&gt;"));
        assertTrue(parts.get("xl/charts/chart1.xml").contains("srgbClr val=\"C00000\""), "color explícito de la serie");
        assertTrue(parts.get("xl/workbook.xml").contains("Los 'datos' &amp; cosas"));
    }

    @Test
    void columnNames() {
        assertEquals("A", Xlsx.colName(0));
        assertEquals("Z", Xlsx.colName(25));
        assertEquals("AA", Xlsx.colName(26));
        assertEquals("C7", Xlsx.ref(6, 2));
    }

    @Test
    void sheetNamesExcelAccepts() {
        assertEquals(List.of("Detalle A-B", "detalle a-b (2)", "Detalle Un bróker con un nombre", "Detalle Un bróker con un no (2)"),
                Xlsx.validNames(List.of("Detalle A/B", "detalle a:b", "Detalle Un bróker con un nombre larguísimo",
                        "Detalle Un bróker con un nombre larguísimo 2")));
    }

    @Test
    void blocksComposeVerticallyAndHorizontally() {
        Block left = Block.stack(Block.row(cell("a")), Block.gap(1), Block.row(cell("b")));
        Block beside = left.beside(Block.row(cell("c")), 2);
        assertEquals(3, beside.height());
        assertEquals("a", beside.cell(0, 0).value());
        assertEquals("c", beside.cell(0, 2).value());
        assertEquals("b", beside.cell(2, 0).value());
        assertNull(beside.cell(0, 1));
        assertNull(beside.cell(1, 0));
    }
}
