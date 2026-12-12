package finanzas.xls;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Lector mínimo de ficheros Excel 97-2003 (.xls, BIFF8 dentro de un contenedor OLE2/CFB),
 * suficiente para los exports de Santander e imaginBank. Devuelve la primera hoja como rejilla
 * de valores: {@link String} o {@link Double} (las fechas llegan como número serie de Excel;
 * usa {@link #excelDate(double)}).
 */
public final class BiffReader {

    private BiffReader() {}

    public static List<List<Object>> readFirstSheet(Path file) throws IOException {
        return readFirstSheet(Files.readAllBytes(file));
    }

    public static boolean isXls(byte[] data) {
        return data.length >= 8 && (data[0] & 0xFF) == 0xD0 && (data[1] & 0xFF) == 0xCF
                && (data[2] & 0xFF) == 0x11 && (data[3] & 0xFF) == 0xE0;
    }

    public static List<List<Object>> readFirstSheet(byte[] data) throws IOException {
        if (!isXls(data)) throw new IOException("No es un fichero .xls (OLE2)");
        byte[] wb = new Cfb(data).stream("Workbook", "Book");
        return parseWorkbook(wb);
    }

    public static LocalDate excelDate(double serial) {
        return LocalDate.of(1899, 12, 30).plusDays((long) Math.floor(serial));
    }

    // ======================================================================
    // Contenedor OLE2 / Compound File Binary
    // ======================================================================
    static final class Cfb {
        private static final int FREE = -1, END = -2;
        private final ByteBuffer buf;
        private final int sectorSize, miniSectorSize, miniCutoff;
        private final int[] fat;
        private int[] miniFat = new int[0];
        private byte[] miniStream = new byte[0];
        private final List<DirEntry> entries = new ArrayList<>();

        record DirEntry(String name, int type, int start, long size) {}

        Cfb(byte[] data) throws IOException {
            buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            sectorSize = 1 << buf.getShort(0x1E);
            miniSectorSize = 1 << buf.getShort(0x20);
            int numFatSectors = buf.getInt(0x2C);
            int firstDir = buf.getInt(0x30);
            miniCutoff = buf.getInt(0x38);
            int firstMiniFat = buf.getInt(0x3C);
            int numMiniFat = buf.getInt(0x40);
            int firstDifat = buf.getInt(0x44);

            // DIFAT: 109 entradas en cabecera + cadena de sectores DIFAT
            List<Integer> fatSectors = new ArrayList<>();
            for (int i = 0; i < 109 && fatSectors.size() < numFatSectors; i++) {
                int s = buf.getInt(0x4C + i * 4);
                if (s >= 0) fatSectors.add(s);
            }
            int difat = firstDifat;
            int guard = 0;
            while (difat >= 0 && fatSectors.size() < numFatSectors && guard++ < 10_000) {
                int off = offset(difat);
                int perSector = sectorSize / 4 - 1;
                for (int i = 0; i < perSector && fatSectors.size() < numFatSectors; i++) {
                    int s = buf.getInt(off + i * 4);
                    if (s >= 0) fatSectors.add(s);
                }
                difat = buf.getInt(off + perSector * 4);
            }
            int perFat = sectorSize / 4;
            fat = new int[fatSectors.size() * perFat];
            for (int i = 0; i < fatSectors.size(); i++) {
                int off = offset(fatSectors.get(i));
                for (int j = 0; j < perFat; j++) fat[i * perFat + j] = buf.getInt(off + j * 4);
            }

            // Directorio
            byte[] dir = chain(firstDir, -1);
            ByteBuffer d = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN);
            for (int off = 0; off + 128 <= dir.length; off += 128) {
                int nameLen = d.getShort(off + 64) & 0xFFFF;
                int type = dir[off + 66];
                String name = nameLen >= 2 ? new String(dir, off, nameLen - 2, StandardCharsets.UTF_16LE) : "";
                int start = d.getInt(off + 116);
                long size = d.getInt(off + 120) & 0xFFFFFFFFL;
                entries.add(new DirEntry(name, type, start, size));
            }
            if (entries.isEmpty()) throw new IOException("Directorio OLE2 vacío");

            // Mini FAT + mini stream (contenido de la entrada raíz)
            if (numMiniFat > 0 && firstMiniFat >= 0) {
                byte[] mf = chain(firstMiniFat, -1);
                ByteBuffer mb = ByteBuffer.wrap(mf).order(ByteOrder.LITTLE_ENDIAN);
                miniFat = new int[mf.length / 4];
                for (int i = 0; i < miniFat.length; i++) miniFat[i] = mb.getInt(i * 4);
            }
            DirEntry root = entries.get(0);
            if (root.start() >= 0 && root.size() > 0) miniStream = chain(root.start(), root.size());
        }

        private int offset(int sector) {
            return (sector + 1) * sectorSize;
        }

        private byte[] chain(int start, long size) throws IOException {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int s = start;
            int guard = 0;
            while (s != END && s != FREE && s >= 0) {
                int off = offset(s);
                if (off + sectorSize > buf.capacity()) throw new IOException("Sector fuera de rango: " + s);
                out.write(buf.array(), off, sectorSize);
                if (s >= fat.length) throw new IOException("Cadena FAT rota");
                s = fat[s];
                if (++guard > 1_000_000) throw new IOException("Bucle en cadena FAT");
            }
            byte[] all = out.toByteArray();
            return size >= 0 && size < all.length ? java.util.Arrays.copyOf(all, (int) size) : all;
        }

        private byte[] miniChain(int start, long size) throws IOException {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int s = start;
            int guard = 0;
            while (s != END && s != FREE && s >= 0) {
                int off = s * miniSectorSize;
                if (off + miniSectorSize > miniStream.length) throw new IOException("Mini sector fuera de rango");
                out.write(miniStream, off, miniSectorSize);
                s = miniFat[s];
                if (++guard > 1_000_000) throw new IOException("Bucle en mini FAT");
            }
            return java.util.Arrays.copyOf(out.toByteArray(), (int) size);
        }

        byte[] stream(String... names) throws IOException {
            for (String n : names) {
                for (DirEntry e : entries) {
                    if (e.type() == 2 && e.name().equalsIgnoreCase(n)) {
                        return e.size() < miniCutoff ? miniChain(e.start(), e.size()) : chain(e.start(), e.size());
                    }
                }
            }
            throw new IOException("Stream no encontrado: " + String.join("/", names));
        }
    }

    // ======================================================================
    // BIFF8
    // ======================================================================
    private static final int BOF = 0x0809, EOF = 0x000A, SST = 0x00FC, CONTINUE = 0x003C, LABELSST = 0x00FD,
            NUMBER = 0x0203, RK = 0x027E, MULRK = 0x00BD, LABEL = 0x0204, FORMULA = 0x0006, STRING = 0x0207,
            DATEMODE = 0x0022, FILEPASS = 0x002F;

    private record Rec(int type, byte[] data) {}

    private static List<Rec> records(byte[] wb) {
        List<Rec> out = new ArrayList<>();
        ByteBuffer b = ByteBuffer.wrap(wb).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 0;
        while (pos + 4 <= wb.length) {
            int type = b.getShort(pos) & 0xFFFF;
            int len = b.getShort(pos + 2) & 0xFFFF;
            if (pos + 4 + len > wb.length) break;
            byte[] data = java.util.Arrays.copyOfRange(wb, pos + 4, pos + 4 + len);
            out.add(new Rec(type, data));
            pos += 4 + len;
            if (type == 0 && len == 0) break; // relleno
        }
        return out;
    }

    static List<List<Object>> parseWorkbook(byte[] wb) throws IOException {
        List<Rec> recs = records(wb);
        List<String> sst = new ArrayList<>();
        boolean date1904 = false;
        int i = 0;
        // --- globals ---
        int bofCount = 0;
        for (; i < recs.size(); i++) {
            Rec r = recs.get(i);
            if (r.type() == BOF) bofCount++;
            else if (r.type() == FILEPASS) throw new IOException("El .xls está protegido con contraseña");
            else if (r.type() == DATEMODE) date1904 = (le16(r.data(), 0) == 1);
            else if (r.type() == SST) {
                List<byte[]> segs = new ArrayList<>();
                segs.add(r.data());
                int j = i + 1;
                while (j < recs.size() && recs.get(j).type() == CONTINUE) segs.add(recs.get(j++).data());
                sst = parseSst(segs);
                i = j - 1;
            } else if (r.type() == EOF && bofCount == 1) { i++; break; }
        }
        if (date1904) throw new IOException("Sistema de fechas 1904 no soportado");

        // --- primera hoja ---
        List<List<Object>> grid = new ArrayList<>();
        boolean inSheet = false;
        int pendingRow = -1, pendingCol = -1;
        for (; i < recs.size(); i++) {
            Rec r = recs.get(i);
            byte[] d = r.data();
            switch (r.type()) {
                case BOF -> inSheet = true;
                case EOF -> { if (inSheet) return grid; }
                case LABELSST -> put(grid, le16(d, 0), le16(d, 2), sst.get(le32(d, 6)));
                case NUMBER -> put(grid, le16(d, 0), le16(d, 2), ByteBuffer.wrap(d, 6, 8).order(ByteOrder.LITTLE_ENDIAN).getDouble());
                case RK -> put(grid, le16(d, 0), le16(d, 2), rk(le32(d, 6)));
                case MULRK -> {
                    int row = le16(d, 0), col = le16(d, 2);
                    int n = (d.length - 6) / 6;
                    for (int k = 0; k < n; k++) put(grid, row, col + k, rk(le32(d, 4 + k * 6 + 2)));
                }
                case LABEL -> {
                    int cch = le16(d, 6);
                    boolean high = (d[8] & 1) != 0;
                    put(grid, le16(d, 0), le16(d, 2), new String(d, 9, high ? cch * 2 : cch,
                            high ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1));
                }
                case FORMULA -> {
                    int row = le16(d, 0), col = le16(d, 2);
                    if ((d[12] & 0xFF) == 0xFF && (d[13] & 0xFF) == 0xFF) {
                        int kind = d[6];
                        if (kind == 0) { pendingRow = row; pendingCol = col; } // valor en el siguiente STRING
                        else if (kind == 1) put(grid, row, col, d[8] != 0 ? "TRUE" : "FALSE");
                    } else {
                        put(grid, row, col, ByteBuffer.wrap(d, 6, 8).order(ByteOrder.LITTLE_ENDIAN).getDouble());
                    }
                }
                case STRING -> {
                    if (pendingRow >= 0) {
                        int cch = le16(d, 0);
                        boolean high = (d[2] & 1) != 0;
                        put(grid, pendingRow, pendingCol, new String(d, 3, high ? cch * 2 : cch,
                                high ? StandardCharsets.UTF_16LE : StandardCharsets.ISO_8859_1));
                        pendingRow = -1;
                    }
                }
                default -> { }
            }
        }
        return grid;
    }

    private static void put(List<List<Object>> grid, int row, int col, Object v) {
        while (grid.size() <= row) grid.add(new ArrayList<>());
        List<Object> r = grid.get(row);
        while (r.size() <= col) r.add(null);
        r.set(col, v);
    }

    private static double rk(int rk) {
        double v;
        if ((rk & 0x02) != 0) v = rk >> 2;
        else v = Double.longBitsToDouble(((long) (rk & 0xFFFFFFFC)) << 32);
        if ((rk & 0x01) != 0) v /= 100.0;
        return v;
    }

    static int le16(byte[] d, int o) { return (d[o] & 0xFF) | ((d[o + 1] & 0xFF) << 8); }

    static int le32(byte[] d, int o) {
        return (d[o] & 0xFF) | ((d[o + 1] & 0xFF) << 8) | ((d[o + 2] & 0xFF) << 16) | ((d[o + 3] & 0xFF) << 24);
    }

    /** Lector secuencial sobre SST + CONTINUEs, con el byte de compresión al partir caracteres. */
    private static final class SegReader {
        private final List<byte[]> segs;
        private int seg = 0, pos = 0;

        SegReader(List<byte[]> segs) { this.segs = segs; }

        boolean hasMore() {
            while (seg < segs.size() && pos >= segs.get(seg).length) { seg++; pos = 0; }
            return seg < segs.size();
        }

        int u8() {
            if (!hasMore()) throw new IllegalStateException("SST truncada");
            return segs.get(seg)[pos++] & 0xFF;
        }

        int u16() { return u8() | (u8() << 8); }

        int u32() { return u16() | (u16() << 16); }

        void skip(long n) { for (long k = 0; k < n; k++) u8(); }

        String chars(int cch, boolean high) {
            StringBuilder sb = new StringBuilder(cch);
            int read = 0;
            while (read < cch) {
                if (pos >= segs.get(seg).length) {
                    seg++; pos = 0;
                    if (seg >= segs.size()) throw new IllegalStateException("SST truncada en cadena");
                    high = (segs.get(seg)[pos++] & 1) != 0; // nuevo byte de opciones al partir
                }
                if (high) {
                    int lo = segs.get(seg)[pos++] & 0xFF;
                    int hi = segs.get(seg)[pos++] & 0xFF;
                    sb.append((char) (lo | (hi << 8)));
                } else {
                    sb.append((char) (segs.get(seg)[pos++] & 0xFF));
                }
                read++;
            }
            return sb.toString();
        }
    }

    private static List<String> parseSst(List<byte[]> segs) {
        SegReader r = new SegReader(segs);
        r.u32(); // total
        int unique = r.u32();
        List<String> out = new ArrayList<>(unique);
        for (int k = 0; k < unique && r.hasMore(); k++) {
            int cch = r.u16();
            int flags = r.u8();
            boolean high = (flags & 0x01) != 0;
            boolean ext = (flags & 0x04) != 0;
            boolean rich = (flags & 0x08) != 0;
            int runs = rich ? r.u16() : 0;
            long extLen = ext ? (r.u32() & 0xFFFFFFFFL) : 0;
            out.add(r.chars(cch, high));
            r.skip(4L * runs);
            r.skip(extLen);
        }
        return out;
    }
}
