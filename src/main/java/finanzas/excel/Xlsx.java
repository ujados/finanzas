package finanzas.excel;

import finanzas.fn.Fn;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Escritor .xlsx mínimo y sin dependencias (Office Open XML / SpreadsheetML).
 * Soporta: texto, números, fechas, estilos (fuente, relleno, borde, formato numérico, alineación),
 * anchos de columna, paneles fijos, autofiltro y gráficos de línea y barras.
 * <p>
 * Un libro es una lista de {@link Sheet}; {@link #parts} lo convierte en el XML de cada parte del paquete (función pura)
 * y {@link #save} lo comprime a disco.
 */
public final class Xlsx {

    private Xlsx() {}

    // =================================================================== estilos
    /** Estilo de celda. Construye con los métodos fluidos: {@code Style.BASE.bold().fill("E2EFDA")}. */
    public record Style(boolean b, boolean it, double size, String color, String fill, boolean bd,
                        String numFmt, String align, boolean wr) {
        public static final Style BASE = new Style(false, false, 10, "000000", null, false, null, null, false);

        public Style bold() { return new Style(true, it, size, color, fill, bd, numFmt, align, wr); }
        public Style italic() { return new Style(b, true, size, color, fill, bd, numFmt, align, wr); }
        public Style size(double s) { return new Style(b, it, s, color, fill, bd, numFmt, align, wr); }
        public Style color(String c) { return new Style(b, it, size, c, fill, bd, numFmt, align, wr); }
        public Style fill(String f) { return new Style(b, it, size, color, f, bd, numFmt, align, wr); }
        public Style border() { return new Style(b, it, size, color, fill, true, numFmt, align, wr); }
        public Style fmt(String f) { return new Style(b, it, size, color, fill, bd, f, align, wr); }
        public Style align(String a) { return new Style(b, it, size, color, fill, bd, numFmt, a, wr); }
        public Style wrap() { return new Style(b, it, size, color, fill, bd, numFmt, align, true); }

        private Font font() { return new Font(b, it, size, color); }
    }

    private record Font(boolean b, boolean it, double size, String color) {}

    /** Valor (texto, número o fecha; null = celda vacía con estilo) y estilo. Las fechas sin formato salen como dd/mm/yyyy. */
    public record Cell(Object value, Style style) {
        public Cell {
            style = value instanceof LocalDate && style.numFmt() == null ? style.fmt("dd/mm/yyyy") : style;
        }
    }

    // =================================================================== gráficos
    public enum ChartType { LINE, BAR }

    /** Rango de una columna de la propia hoja (fila/col en base 0, ambos inclusive). */
    public record Range(int col, int firstRow, int lastRow) {}

    public record Series(String name, Range values, String color) {}

    public record Chart(ChartType type, String title, Range categories, List<Series> series,
                        int fromCol, int fromRow, int toCol, int toRow, String valueFormat) {}

    // =================================================================== hoja
    /** Hoja inmutable: contenido + anchos de columna (desde la A) + adornos opcionales. */
    public record Sheet(String name, List<Double> widths, Block content, int freezeRows, int freezeCols,
                        String autoFilter, List<Chart> charts) {
        public static Sheet of(String name, List<Double> widths, Block content) {
            return new Sheet(name, widths, content, 0, 0, null, List.of());
        }

        public Sheet freeze(int rows, int cols) { return new Sheet(name, widths, content, rows, cols, autoFilter, charts); }

        public Sheet autoFilter(int row, int col1, int col2, int lastRow) {
            return new Sheet(name, widths, content, freezeRows, freezeCols, ref(row, col1) + ":" + ref(lastRow, col2), charts);
        }

        public Sheet charts(List<Chart> cs) { return new Sheet(name, widths, content, freezeRows, freezeCols, autoFilter, cs); }

        Sheet withName(String n) { return new Sheet(n, widths, content, freezeRows, freezeCols, autoFilter, charts); }

        Object value(int row, int col) {
            Cell c = content.cell(row, col);
            return c == null ? null : c.value();
        }

        Stream<Cell> cells() { return content.rows().stream().flatMap(List::stream).filter(Objects::nonNull); }
    }

    private static final int MAX_SHEET_NAME = 31;

    /** Nombres que Excel acepta: sin caracteres prohibidos, de 31 caracteres como mucho y sin repetir (ignora mayúsculas). */
    static List<String> validNames(List<String> names) {
        List<String> clean = names.stream()
                .map(n -> n.replaceAll("[\\[\\]:*?/\\\\]", "-").replaceAll("^'+|'+$", ""))
                .map(n -> truncate(n, MAX_SHEET_NAME)).toList();
        return IntStream.range(0, clean.size()).mapToObj(i -> {
            long repeats = clean.stream().limit(i).filter(n -> n.equalsIgnoreCase(clean.get(i))).count();
            String suffix = repeats == 0 ? "" : " (" + (repeats + 1) + ")";
            return truncate(clean.get(i), MAX_SHEET_NAME - suffix.length()) + suffix;
        }).toList();
    }

    private static String truncate(String s, int max) { return s.length() > max ? s.substring(0, max) : s; }

    // =================================================================== escritura
    public static void save(Path file, List<Sheet> sheets) throws IOException {
        Map<String, String> parts = parts(sheets);
        Files.createDirectories(file.toAbsolutePath().getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var part : parts.entrySet()) {
                zip.putNextEntry(new ZipEntry(part.getKey()));
                zip.write(part.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    private static final String XML = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n";
    private static final String NS_MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main";
    private static final String NS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String NS_PKG = "http://schemas.openxmlformats.org/package/2006";
    private static final String NS_DRAWING = "http://schemas.openxmlformats.org/drawingml/2006";
    private static final String CT_SHEET = "application/vnd.openxmlformats-officedocument.spreadsheetml.";
    private static final String CT_DRAWING = "application/vnd.openxmlformats-officedocument.";

    /** Parte del paquete: ruta, contenido y tipo (null si no se declara en [Content_Types].xml). */
    private record Part(String path, String xml, String type) {}

    private record Rel(String type, String target) {}

    /** Ruta → XML de todas las partes del .xlsx. */
    static Map<String, String> parts(List<Sheet> workbook) {
        List<String> names = validNames(workbook.stream().map(Sheet::name).toList());
        List<Sheet> sheets = indices(workbook.size()).map(i -> workbook.get(i).withName(names.get(i))).toList();
        Styles styles = Styles.of(sheets);
        List<String> texts = sheets.stream().flatMap(Sheet::cells).map(Cell::value).filter(Xlsx::isText).map(Object::toString).toList();
        Map<String, Integer> sst = indexDistinct(texts.stream(), 0);

        List<Part> sheetParts = indices(sheets.size()).flatMap(i -> sheetParts(sheets, i, styles, sst)).toList();
        List<Part> common = List.of(
                new Part("xl/workbook.xml", workbookXml(sheets), CT_SHEET + "sheet.main+xml"),
                new Part("xl/styles.xml", styles.xml(), CT_SHEET + "styles+xml"),
                new Part("xl/sharedStrings.xml", sharedStringsXml(texts.size(), sst), CT_SHEET + "sharedStrings+xml"),
                new Part("docProps/core.xml", CORE_XML, "application/vnd.openxmlformats-package.core-properties+xml"),
                new Part("_rels/.rels", rels(List.of(
                        new Rel(NS_REL + "/officeDocument", "xl/workbook.xml"),
                        new Rel(NS_PKG + "/relationships/metadata/core-properties", "docProps/core.xml"))), null),
                new Part("xl/_rels/workbook.xml.rels", rels(Fn.concat(
                        indices(sheets.size()).map(i -> new Rel(NS_REL + "/worksheet", "worksheets/sheet" + (i + 1) + ".xml")).toList(),
                        List.of(new Rel(NS_REL + "/styles", "styles.xml"), new Rel(NS_REL + "/sharedStrings", "sharedStrings.xml")))), null));

        Part types = new Part("[Content_Types].xml", contentTypes(Fn.concat(common, sheetParts)), null);
        return Fn.concat(List.of(types), common, sheetParts).stream().collect(Fn.toOrderedMap(Part::path, Part::xml));
    }

    /** La hoja y, si tiene gráficos, su dibujo. Los gráficos y dibujos se numeran de corrido en todo el libro. */
    private static Stream<Part> sheetParts(List<Sheet> sheets, int i, Styles styles, Map<String, Integer> sst) {
        Sheet s = sheets.get(i);
        Part sheet = new Part("xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(s, styles, sst), CT_SHEET + "worksheet+xml");
        if (s.charts().isEmpty()) return Stream.of(sheet);

        List<Sheet> previous = sheets.subList(0, i);
        int firstChart = 1 + previous.stream().mapToInt(a -> a.charts().size()).sum();
        long drawing = 1 + previous.stream().filter(a -> !a.charts().isEmpty()).count();
        List<Part> charts = indices(s.charts().size()).map(k -> new Part("xl/charts/chart" + (firstChart + k) + ".xml",
                chartXml(s.charts().get(k), s), CT_DRAWING + "drawingml.chart+xml")).toList();
        return Fn.concat(
                List.of(sheet, new Part("xl/worksheets/_rels/sheet" + (i + 1) + ".xml.rels",
                        rels(List.of(new Rel(NS_REL + "/drawing", "../drawings/drawing" + drawing + ".xml"))), null)),
                charts,
                List.of(new Part("xl/drawings/drawing" + drawing + ".xml",
                                XML + "<xdr:wsDr xmlns:xdr=\"" + NS_DRAWING + "/spreadsheetDrawing\" xmlns:a=\"" + NS_DRAWING + "/main\">"
                                        + join(s.charts().size(), k -> anchor(s.charts().get(k), k + 1)) + "</xdr:wsDr>",
                                CT_DRAWING + "drawing+xml"),
                        new Part("xl/drawings/_rels/drawing" + drawing + ".xml.rels", rels(indices(charts.size())
                                .map(k -> new Rel(NS_REL + "/chart", "../charts/chart" + (firstChart + k) + ".xml")).toList()), null)))
                .stream();
    }

    private static final String CORE_XML = XML
            + "<cp:coreProperties xmlns:cp=\"" + NS_PKG + "/metadata/core-properties\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
            + "<dc:title>gastos_central</dc:title><dc:creator>finanzas</dc:creator></cp:coreProperties>";

    private static String contentTypes(List<Part> parts) {
        return XML + "<Types xmlns=\"" + NS_PKG + "/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + join(parts.stream().filter(p -> p.type() != null)
                        .map(p -> "<Override PartName=\"/" + p.path() + "\" ContentType=\"" + p.type() + "\"/>"))
                + "</Types>";
    }

    private static String workbookXml(List<Sheet> sheets) {
        String filters = join(indices(sheets.size()).filter(i -> sheets.get(i).autoFilter() != null).map(i ->
                "<definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"" + i + "\" hidden=\"1\">"
                        + esc(absRef(sheets.get(i).name(), sheets.get(i).autoFilter())) + "</definedName>"));
        return XML + "<workbook xmlns=\"" + NS_MAIN + "\" xmlns:r=\"" + NS_REL + "\"><bookViews><workbookView/></bookViews><sheets>"
                + join(sheets.size(), i -> "<sheet name=\"" + esc(sheets.get(i).name()) + "\" sheetId=\"" + (i + 1) + "\" r:id=\"rId" + (i + 1) + "\"/>")
                + "</sheets>" + (filters.isEmpty() ? "" : "<definedNames>" + filters + "</definedNames>") + "</workbook>";
    }

    private static String sharedStringsXml(int totalCount, Map<String, Integer> sst) {
        return XML + "<sst xmlns=\"" + NS_MAIN + "\" count=\"" + totalCount + "\" uniqueCount=\"" + sst.size() + "\">"
                + join(sst.keySet().stream().map(t -> "<si><t xml:space=\"preserve\">" + esc(t) + "</t></si>")) + "</sst>";
    }

    // =================================================================== XML de una hoja
    private static String sheetXml(Sheet s, Styles styles, Map<String, Integer> sst) {
        return XML + "<worksheet xmlns=\"" + NS_MAIN + "\" xmlns:r=\"" + NS_REL + "\">"
                + "<sheetPr><pageSetUpPr fitToPage=\"1\"/></sheetPr>"
                + "<sheetViews><sheetView workbookViewId=\"0\" showGridLines=\"0\">" + paneXml(s) + "</sheetView></sheetViews>"
                + "<sheetFormatPr defaultRowHeight=\"15\"/>"
                + (s.widths().isEmpty() ? "" : "<cols>" + join(s.widths().size(), c -> "<col min=\"" + (c + 1) + "\" max=\"" + (c + 1)
                        + "\" width=\"" + s.widths().get(c) + "\" customWidth=\"1\"/>") + "</cols>")
                + "<sheetData>" + join(s.content().height(), f -> rowXml(s.content().rows().get(f), f, styles, sst)) + "</sheetData>"
                + (s.autoFilter() == null ? "" : "<autoFilter ref=\"" + s.autoFilter() + "\"/>")
                + "<pageMargins left=\"0.5\" right=\"0.5\" top=\"0.6\" bottom=\"0.6\" header=\"0.3\" footer=\"0.3\"/>"
                + "<pageSetup paperSize=\"9\" orientation=\"landscape\" fitToWidth=\"1\" fitToHeight=\"0\"/>"
                + (s.charts().isEmpty() ? "" : "<drawing r:id=\"rId1\"/>") + "</worksheet>";
    }

    private static String paneXml(Sheet s) {
        int rows = s.freezeRows(), cols = s.freezeCols();
        if (rows == 0 && cols == 0) return "";
        return "<pane" + (cols > 0 ? " xSplit=\"" + cols + "\"" : "") + (rows > 0 ? " ySplit=\"" + rows + "\"" : "")
                + " topLeftCell=\"" + ref(rows, cols) + "\" activePane=\""
                + (rows > 0 && cols > 0 ? "bottomRight" : rows > 0 ? "bottomLeft" : "topRight") + "\" state=\"frozen\"/>";
    }

    private static String rowXml(List<Cell> row, int f, Styles styles, Map<String, Integer> sst) {
        String cells = join(indices(row.size()).filter(c -> row.get(c) != null).map(c -> cellXml(row.get(c), ref(f, c), styles, sst)));
        return cells.isEmpty() ? "" : "<row r=\"" + (f + 1) + "\">" + cells + "</row>";
    }

    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    private static String cellXml(Cell c, String ref, Styles styles, Map<String, Integer> sst) {
        String start = "<c r=\"" + ref + "\" s=\"" + styles.id(c.style()) + "\"";
        return start + switch (c.value()) {
            case null -> "/>";
            case Number n -> "><v>" + number(n) + "</v></c>";
            case LocalDate d -> "><v>" + ChronoUnit.DAYS.between(EXCEL_EPOCH, d) + "</v></c>";
            default -> " t=\"s\"><v>" + sst.get(c.value().toString()) + "</v></c>";
        };
    }

    private static boolean isText(Object v) { return v != null && !(v instanceof Number) && !(v instanceof LocalDate); }

    private static String number(Number n) { return n instanceof BigDecimal bd ? bd.toPlainString() : n.toString(); }

    // =================================================================== tabla de estilos
    /** Estilos, fuentes, rellenos y formatos distintos del libro, con el id que les toca en styles.xml. */
    private record Styles(Map<Style, Integer> xfs, Map<Font, Integer> fonts, Map<String, Integer> fills, Map<String, Integer> numFmts) {

        private static final Map<String, Integer> BUILT_IN_FORMATS =
                Map.of("0", 1, "0.00", 2, "#,##0", 3, "#,##0.00", 4, "0%", 9, "0.00%", 10);

        /** BASE va siempre el primero: el id 0 es el estilo por defecto. Los rellenos 0 y 1 y los formatos < 164 son de Excel. */
        static Styles of(List<Sheet> sheets) {
            List<Style> distinct = Stream.concat(Stream.of(Style.BASE), sheets.stream().flatMap(Sheet::cells).map(Cell::style))
                    .distinct().toList();
            return new Styles(indexDistinct(distinct.stream(), 0),
                    indexDistinct(distinct.stream().map(Style::font), 0),
                    indexDistinct(distinct.stream().map(Style::fill).filter(Objects::nonNull), 2),
                    indexDistinct(distinct.stream().map(Style::numFmt).filter(f -> f != null && !BUILT_IN_FORMATS.containsKey(f)), 164));
        }

        int id(Style s) { return xfs.get(s); }

        String xml() {
            return XML + "<styleSheet xmlns=\"" + NS_MAIN + "\">"
                    + (numFmts.isEmpty() ? "" : "<numFmts count=\"" + numFmts.size() + "\">" + join(numFmts.entrySet().stream()
                            .map(e -> "<numFmt numFmtId=\"" + e.getValue() + "\" formatCode=\"" + esc(e.getKey()) + "\"/>")) + "</numFmts>")
                    + "<fonts count=\"" + fonts.size() + "\">" + join(fonts.keySet().stream().map(Styles::fontXml)) + "</fonts>"
                    + "<fills count=\"" + (fills.size() + 2) + "\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
                    + join(fills.keySet().stream().map(f -> "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF" + f
                            + "\"/><bgColor indexed=\"64\"/></patternFill></fill>")) + "</fills>"
                    + "<borders count=\"2\"><border><left/><right/><top/><bottom/><diagonal/></border>"
                    + "<border>" + join(Stream.of("left", "right", "top", "bottom").map(l ->
                            "<" + l + " style=\"thin\"><color rgb=\"FFBFBFBF\"/></" + l + ">")) + "<diagonal/></border></borders>"
                    + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                    + "<cellXfs count=\"" + xfs.size() + "\">" + join(xfs.keySet().stream().map(this::xfXml)) + "</cellXfs>"
                    + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>";
        }

        private static String fontXml(Font f) {
            return "<font>" + (f.b() ? "<b/>" : "") + (f.it() ? "<i/>" : "") + "<sz val=\"" + f.size() + "\"/><color rgb=\"FF" + f.color()
                    + "\"/><name val=\"Arial\"/><family val=\"2\"/></font>";
        }

        private String xfXml(Style s) {
            int numFmtId = s.numFmt() == null ? 0 : BUILT_IN_FORMATS.getOrDefault(s.numFmt(), numFmts.getOrDefault(s.numFmt(), 0));
            int fontId = fonts.get(s.font());
            int fillId = s.fill() == null ? 0 : fills.get(s.fill());
            return "<xf numFmtId=\"" + numFmtId + "\" fontId=\"" + fontId + "\" fillId=\"" + fillId + "\" borderId=\"" + (s.bd() ? 1 : 0) + "\" xfId=\"0\""
                    + (numFmtId != 0 ? " applyNumberFormat=\"1\"" : "") + (fontId != 0 ? " applyFont=\"1\"" : "")
                    + (fillId != 0 ? " applyFill=\"1\"" : "") + (s.bd() ? " applyBorder=\"1\"" : "") + alignmentXml(s);
        }

        private static String alignmentXml(Style s) {
            return s.align() == null && !s.wr() ? "/>" : " applyAlignment=\"1\"><alignment"
                    + (s.align() != null ? " horizontal=\"" + s.align() + "\"" : "")
                    + (s.wr() ? " wrapText=\"1\" vertical=\"top\"" : "") + "/></xf>";
        }
    }

    // =================================================================== XML de gráficos
    private static String anchor(Chart c, int id) {
        return "<xdr:twoCellAnchor><xdr:from><xdr:col>" + c.fromCol() + "</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>" + c.fromRow()
                + "</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:from><xdr:to><xdr:col>" + c.toCol() + "</xdr:col><xdr:colOff>0</xdr:colOff><xdr:row>"
                + c.toRow() + "</xdr:row><xdr:rowOff>0</xdr:rowOff></xdr:to><xdr:graphicFrame macro=\"\"><xdr:nvGraphicFramePr><xdr:cNvPr id=\""
                + (id + 1) + "\" name=\"Gráfico " + id + "\"/><xdr:cNvGraphicFramePr/></xdr:nvGraphicFramePr><xdr:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/></xdr:xfrm>"
                + "<a:graphic><a:graphicData uri=\"" + NS_DRAWING + "/chart\"><c:chart xmlns:c=\"" + NS_DRAWING + "/chart\" xmlns:r=\"" + NS_REL + "\" r:id=\"rId"
                + id + "\"/></a:graphicData></a:graphic></xdr:graphicFrame><xdr:clientData/></xdr:twoCellAnchor>";
    }

    private static String chartXml(Chart c, Sheet s) {
        boolean line = c.type() == ChartType.LINE;
        return XML + "<c:chartSpace xmlns:c=\"" + NS_DRAWING + "/chart\" xmlns:a=\"" + NS_DRAWING + "/main\" xmlns:r=\"" + NS_REL + "\">"
                + "<c:roundedCorners val=\"0\"/><c:chart><c:title><c:tx><c:rich><a:bodyPr/><a:p><a:pPr><a:defRPr sz=\"1400\" b=\"1\"/></a:pPr><a:r><a:rPr lang=\"es-ES\" sz=\"1400\" b=\"1\"/><a:t>"
                + esc(c.title()) + "</a:t></a:r></a:p></c:rich></c:tx><c:overlay val=\"0\"/></c:title><c:autoTitleDeleted val=\"0\"/><c:plotArea><c:layout/>"
                + (line ? "<c:lineChart><c:grouping val=\"standard\"/>" : "<c:barChart><c:barDir val=\"bar\"/><c:grouping val=\"clustered\"/>")
                + "<c:varyColors val=\"0\"/>"
                + join(c.series().size(), i -> seriesXml(c, i, s, line))
                + (line ? "<c:marker val=\"1\"/>" : "<c:gapWidth val=\"60\"/>")
                + "<c:axId val=\"5001\"/><c:axId val=\"5002\"/>" + (line ? "</c:lineChart>" : "</c:barChart>")
                + categoryAxis(line) + valueAxis(line, c.valueFormat() == null ? "General" : c.valueFormat())
                + "</c:plotArea>" + (c.series().size() > 1 ? "<c:legend><c:legendPos val=\"r\"/><c:overlay val=\"0\"/></c:legend>" : "")
                + "<c:plotVisOnly val=\"1\"/><c:dispBlanksAs val=\"gap\"/></c:chart></c:chartSpace>";
    }

    private static String seriesXml(Chart c, int i, Sheet s, boolean line) {
        Series se = c.series().get(i);
        String fill = "<a:solidFill><a:srgbClr val=\"" + se.color() + "\"/></a:solidFill>";
        return "<c:ser><c:idx val=\"" + i + "\"/><c:order val=\"" + i + "\"/><c:tx><c:v>" + esc(se.name()) + "</c:v></c:tx>"
                + (line ? "<c:spPr><a:ln w=\"28575\" cap=\"rnd\">" + fill + "<a:round/></a:ln></c:spPr>"
                        + "<c:marker><c:symbol val=\"circle\"/><c:size val=\"6\"/><c:spPr>" + fill + "<a:ln>" + fill + "</a:ln></c:spPr></c:marker>"
                        : "<c:spPr>" + fill + "</c:spPr><c:invertIfNegative val=\"0\"/>")
                + "<c:cat>" + strRef(s, c.categories()) + "</c:cat><c:val>" + numRef(s, se.values()) + "</c:val>"
                + (line ? "<c:smooth val=\"0\"/>" : "") + "</c:ser>";
    }

    private static final String AXIS_LABELS = "<c:majorTickMark val=\"none\"/><c:minorTickMark val=\"none\"/><c:tickLblPos val=\"nextTo\"/>"
            + "<c:txPr><a:bodyPr/><a:lstStyle/><a:p><a:pPr><a:defRPr sz=\"900\"/></a:pPr><a:endParaRPr lang=\"es-ES\"/></a:p></c:txPr>";

    private static String categoryAxis(boolean line) {
        return "<c:catAx><c:axId val=\"5001\"/><c:scaling><c:orientation val=\"" + (line ? "minMax" : "maxMin")
                + "\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\"" + (line ? "b" : "l")
                + "\"/><c:numFmt formatCode=\"General\" sourceLinked=\"0\"/>" + AXIS_LABELS
                + "<c:crossAx val=\"5002\"/><c:crosses val=\"autoZero\"/><c:auto val=\"1\"/><c:lblAlgn val=\"ctr\"/><c:lblOffset val=\"100\"/><c:noMultiLvlLbl val=\"0\"/></c:catAx>";
    }

    private static String valueAxis(boolean line, String format) {
        return "<c:valAx><c:axId val=\"5002\"/><c:scaling><c:orientation val=\"minMax\"/><c:min val=\"0\"/></c:scaling><c:delete val=\"0\"/><c:axPos val=\""
                + (line ? "l" : "b") + "\"/><c:majorGridlines><c:spPr><a:ln w=\"6350\"><a:solidFill><a:srgbClr val=\"D9D9D9\"/></a:solidFill></a:ln></c:spPr></c:majorGridlines>"
                + "<c:numFmt formatCode=\"" + esc(format) + "\" sourceLinked=\"0\"/>" + AXIS_LABELS
                + "<c:crossAx val=\"5001\"/><c:crosses val=\"" + (line ? "autoZero" : "max") + "\"/><c:crossBetween val=\"between\"/></c:valAx>";
    }

    private static String strRef(Sheet s, Range r) {
        return "<c:strRef>" + formula(s, r) + "<c:strCache>" + points(r, f -> esc(Objects.toString(s.value(f, r.col()), ""))) + "</c:strCache></c:strRef>";
    }

    private static String numRef(Sheet s, Range r) {
        return "<c:numRef>" + formula(s, r) + "<c:numCache><c:formatCode>General</c:formatCode>"
                + points(r, f -> s.value(f, r.col()) instanceof Number n ? number(n) : null) + "</c:numCache></c:numRef>";
    }

    private static String formula(Sheet s, Range r) {
        return "<c:f>" + esc(absRef(s.name(), ref(r.firstRow(), r.col()) + ":" + ref(r.lastRow(), r.col()))) + "</c:f>";
    }

    /** Caché de valores de un rango; las filas cuyo valor es null se dejan fuera. */
    private static String points(Range r, IntFunction<String> value) {
        int n = r.lastRow() - r.firstRow() + 1;
        return "<c:ptCount val=\"" + n + "\"/>" + join(n, i -> {
            String v = value.apply(r.firstRow() + i);
            return v == null ? "" : "<c:pt idx=\"" + i + "\"><c:v>" + v + "</c:v></c:pt>";
        });
    }

    // =================================================================== utilidades
    public static String ref(int row, int col) {
        return colName(col) + (row + 1);
    }

    public static String colName(int col) {
        return (col < 26 ? "" : colName(col / 26 - 1)) + (char) ('A' + col % 26);
    }

    /** {@code A1:B2} → {@code 'Hoja'!$A$1:$B$2}. */
    private static String absRef(String sheet, String range) {
        return "'" + sheet.replace("'", "''") + "'!" + range.replaceAll("([A-Z]+)([0-9]+)", "\\$$1\\$$2");
    }

    private static String rels(List<Rel> rels) {
        return XML + "<Relationships xmlns=\"" + NS_PKG + "/relationships\">" + join(rels.size(), i -> "<Relationship Id=\"rId" + (i + 1)
                + "\" Type=\"" + rels.get(i).type() + "\" Target=\"" + rels.get(i).target() + "\"/>") + "</Relationships>";
    }

    private static Stream<Integer> indices(int n) { return IntStream.range(0, n).boxed(); }

    private static String join(Stream<String> pieces) { return pieces.collect(Collectors.joining()); }

    private static String join(int n, IntFunction<String> piece) { return join(IntStream.range(0, n).mapToObj(piece)); }

    /** Numera los valores distintos por orden de aparición, a partir de {@code base}. */
    private static <T> Map<T, Integer> indexDistinct(Stream<T> values, int base) {
        List<T> distinct = values.distinct().toList();
        return indices(distinct.size()).collect(Fn.toOrderedMap(distinct::get, i -> base + i));
    }

    /** Escapa para XML y descarta los caracteres de control que XML no admite. */
    static String esc(String s) {
        return s.replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "")
                .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
