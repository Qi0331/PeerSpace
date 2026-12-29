package com.peerspace.preview;

import static com.peerspace.contract.Contracts.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/** Zero-dependency bounded content extractor for DOCX, PPTX, XLSX, ZIP and JAR previews. */
final class DocumentPreviewHandler extends AbstractPreviewHandler {
    private static final int MAX_XML_BYTES = 8 * 1024 * 1024;
    private static final int MAX_ZIP_ENTRIES = 300;
    private static final int MAX_XLSX_SHEETS = 5;
    private static final int MAX_XLSX_ROWS = 200;
    private static final Pattern SLIDE_PATTERN = Pattern.compile("^ppt/slides/slide(\\d+)\\.xml$");
    private static final Pattern SHEET_PATTERN = Pattern.compile("^xl/worksheets/sheet(\\d+)\\.xml$");

    @Override PreviewData decode(Path file, PreviewMeta meta) throws IOException {
        if (meta.size() <= 0 || meta.size() > MAX_PREVIEW_SOURCE_BYTES) {
            return new PreviewData(meta, new byte[0]);
        }
        String extracted = switch (meta.type()) {
            case "docx" -> extractDocx(file);
            case "pptx" -> extractPptx(file);
            case "xlsx" -> extractXlsx(file);
            case "zip", "jar" -> extractArchiveListing(file);
            default -> throw new IOException("不支持的文档格式");
        };
        if (extracted == null) return new PreviewData(meta, new byte[0]);
        return encodeBoundedUtf8(meta, extracted);
    }

    private static String extractDocx(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            ZipEntry entry = zip.getEntry("word/document.xml");
            if (entry == null) throw new IOException("无效 DOCX 文件");
            Document doc = parseXml(readBounded(zip, entry));
            StringBuilder out = new StringBuilder();
            Element body = firstElementByLocalName(doc, "body");
            if (body == null) return "";
            NodeList children = body.getChildNodes();
            for (int i = 0; i < children.getLength() && out.length() < MAX_TEXT_BYTES; i++) {
                Node child = children.item(i);
                if (child.getNodeType() != Node.ELEMENT_NODE) continue;
                String local = localName(child);
                if ("p".equals(local)) {
                    String line = collectWordParagraph(child).stripTrailing();
                    if (!line.isEmpty() || out.length() > 0) out.append(line).append('\n');
                } else if ("tbl".equals(local)) {
                    appendWordTable(child, out);
                    out.append('\n');
                }
            }
            String result = out.toString().strip();
            return result.isEmpty() ? "（Word 文档正文为空或仅包含图片/图形）" : result;
        }
    }

    private static String collectWordParagraph(Node paragraph) {
        StringBuilder sb = new StringBuilder();
        walkWordText(paragraph, sb);
        return sb.toString();
    }

    private static void walkWordText(Node node, StringBuilder sb) {
        if (sb.length() >= MAX_TEXT_BYTES) return;
        NodeList list = node.getChildNodes();
        for (int i = 0; i < list.getLength() && sb.length() < MAX_TEXT_BYTES; i++) {
            Node c = list.item(i);
            if (c.getNodeType() != Node.ELEMENT_NODE) continue;
            String local = localName(c);
            if ("t".equals(local)) sb.append(c.getTextContent());
            else if ("tab".equals(local)) sb.append('\t');
            else if ("br".equals(local) || "cr".equals(local)) sb.append('\n');
            else walkWordText(c, sb);
        }
    }

    private static void appendWordTable(Node table, StringBuilder out) {
        NodeList rows = table.getChildNodes();
        for (int r = 0; r < rows.getLength() && out.length() < MAX_TEXT_BYTES; r++) {
            Node row = rows.item(r);
            if (row.getNodeType() != Node.ELEMENT_NODE || !"tr".equals(localName(row))) continue;
            List<String> cells = new ArrayList<>();
            NodeList cellNodes = row.getChildNodes();
            for (int c = 0; c < cellNodes.getLength(); c++) {
                Node cell = cellNodes.item(c);
                if (cell.getNodeType() != Node.ELEMENT_NODE || !"tc".equals(localName(cell))) continue;
                cells.add(collectWordParagraph(cell).replaceAll("\\s+", " ").trim());
            }
            if (!cells.isEmpty()) out.append("| ").append(String.join(" | ", cells)).append(" |\n");
        }
    }

    private static String extractPptx(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            List<Map.Entry<Integer, ZipEntry>> slides = new ArrayList<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                Matcher m = SLIDE_PATTERN.matcher(e.getName());
                if (m.matches()) slides.add(Map.entry(Integer.parseInt(m.group(1)), e));
            }
            if (slides.isEmpty()) throw new IOException("无效 PPTX 文件");
            slides.sort(Comparator.comparingInt(Map.Entry::getKey));

            StringBuilder out = new StringBuilder();
            out.append("演示文稿共 ").append(slides.size()).append(" 页幻灯片\n\n");
            for (var item : slides) {
                if (out.length() >= MAX_TEXT_BYTES) break;
                out.append("━━ 第 ").append(item.getKey()).append(" 页 ━━\n");
                Document doc = parseXml(readBounded(zip, item.getValue()));
                NodeList paragraphs = doc.getElementsByTagNameNS("*", "p");
                int added = 0;
                for (int i = 0; i < paragraphs.getLength() && out.length() < MAX_TEXT_BYTES; i++) {
                    StringBuilder line = new StringBuilder();
                    walkDrawingText(paragraphs.item(i), line);
                    String clean = line.toString().strip();
                    if (!clean.isEmpty()) {
                        out.append(clean).append('\n');
                        added++;
                    }
                }
                if (added == 0) out.append("（本页无纯文字内容或仅含图片/图表）\n");
                out.append('\n');
            }
            return out.toString().strip();
        }
    }

    private static void walkDrawingText(Node node, StringBuilder sb) {
        NodeList list = node.getChildNodes();
        for (int i = 0; i < list.getLength(); i++) {
            Node c = list.item(i);
            if (c.getNodeType() != Node.ELEMENT_NODE) continue;
            String local = localName(c);
            if ("t".equals(local)) sb.append(c.getTextContent());
            else if ("br".equals(local)) sb.append('\n');
            else walkDrawingText(c, sb);
        }
    }

    private static String extractXlsx(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            List<String> sharedStrings = readSharedStrings(zip);
            List<Map.Entry<Integer, ZipEntry>> sheets = new ArrayList<>();
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                Matcher m = SHEET_PATTERN.matcher(e.getName());
                if (m.matches()) sheets.add(Map.entry(Integer.parseInt(m.group(1)), e));
            }
            if (sheets.isEmpty()) throw new IOException("无效 XLSX 文件");
            sheets.sort(Comparator.comparingInt(Map.Entry::getKey));

            StringBuilder out = new StringBuilder();
            int sheetLimit = Math.min(sheets.size(), MAX_XLSX_SHEETS);
            for (int s = 0; s < sheetLimit && out.length() < MAX_TEXT_BYTES; s++) {
                var sheet = sheets.get(s);
                out.append("━━ 工作表 ").append(sheet.getKey()).append(" ━━\n");
                Document doc = parseXml(readBounded(zip, sheet.getValue()));
                NodeList rows = doc.getElementsByTagNameNS("*", "row");
                int rowLimit = Math.min(rows.getLength(), MAX_XLSX_ROWS);
                for (int r = 0; r < rowLimit && out.length() < MAX_TEXT_BYTES; r++) {
                    Node row = rows.item(r);
                    List<String> values = new ArrayList<>();
                    NodeList cells = row.getChildNodes();
                    for (int c = 0; c < cells.getLength(); c++) {
                        Node cell = cells.item(c);
                        if (cell.getNodeType() != Node.ELEMENT_NODE || !"c".equals(localName(cell))) continue;
                        values.add(extractCellValue((Element) cell, sharedStrings));
                    }
                    if (!values.isEmpty() && values.stream().anyMatch(v -> !v.isEmpty())) {
                        out.append(String.join(" | ", values)).append('\n');
                    }
                }
                if (rows.getLength() > rowLimit) {
                    out.append("…（仅预览前 ").append(rowLimit).append(" 行，共 ").append(rows.getLength()).append(" 行）\n");
                }
                out.append('\n');
            }
            String result = out.toString().strip();
            return result.isEmpty() ? "（工作簿为空）" : result;
        }
    }

    private static List<String> readSharedStrings(ZipFile zip) throws IOException {
        ZipEntry entry = zip.getEntry("xl/sharedStrings.xml");
        if (entry == null) return List.of();
        Document doc = parseXml(readBounded(zip, entry));
        NodeList sis = doc.getElementsByTagNameNS("*", "si");
        List<String> list = new ArrayList<>(Math.min(sis.getLength(), 20_000));
        for (int i = 0; i < sis.getLength() && i < 20_000; i++) {
            StringBuilder sb = new StringBuilder();
            walkDrawingText(sis.item(i), sb);
            list.add(sb.toString().replace('\n', ' ').trim());
        }
        return list;
    }

    private static String extractCellValue(Element cell, List<String> sharedStrings) {
        String type = cell.getAttribute("t");
        if ("inlineStr".equals(type)) {
            StringBuilder sb = new StringBuilder();
            walkDrawingText(cell, sb);
            return sb.toString().trim();
        }
        Element v = firstElementByLocalName(cell, "v");
        if (v == null) return "";
        String raw = v.getTextContent().trim();
        if ("s".equals(type)) {
            try {
                int idx = Integer.parseInt(raw);
                if (idx >= 0 && idx < sharedStrings.size()) return sharedStrings.get(idx);
            } catch (NumberFormatException ignored) {}
        }
        return raw;
    }

    private static String extractArchiveListing(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile(), StandardCharsets.UTF_8)) {
            List<ZipEntry> items = new ArrayList<>();
            int total = 0;
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                total++;
                if (items.size() < MAX_ZIP_ENTRIES) items.add(e);
            }
            StringBuilder out = new StringBuilder();
            out.append("压缩包目录清单（共 ").append(total).append(" 项");
            if (total > items.size()) out.append("，仅展示前 ").append(items.size()).append(" 项");
            out.append("）\n\n");
            for (ZipEntry e : items) {
                if (e.isDirectory()) {
                    out.append("[目录] ").append(e.getName()).append('\n');
                } else {
                    out.append("[文件] ").append(e.getName());
                    if (e.getSize() >= 0) out.append("  (").append(formatSize(e.getSize())).append(')');
                    out.append('\n');
                }
            }
            return out.toString().strip();
        }
    }

    private static PreviewData encodeBoundedUtf8(PreviewMeta meta, String text) {
        byte[] all = text.getBytes(StandardCharsets.UTF_8);
        if (all.length <= MAX_TEXT_BYTES) {
            return content(meta, PreviewKind.TEXT_UTF8, all, false);
        }
        int end = MAX_TEXT_BYTES;
        while (end > 0 && (all[end] & 0xC0) == 0x80) end--;
        return content(meta, PreviewKind.TEXT_UTF8, Arrays.copyOf(all, end), true);
    }

    private static byte[] readBounded(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] data = in.readNBytes(MAX_XML_BYTES + 1);
            if (data.length > MAX_XML_BYTES) throw new IOException("文档内部条目过大");
            return data;
        }
    }

    private static Document parseXml(byte[] xmlBytes) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setExpandEntityReferences(false);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xmlBytes));
        } catch (Exception e) {
            throw new IOException("XML 文档解析失败", e);
        }
    }

    private static Element firstElementByLocalName(Node root, String local) {
        if (root instanceof Document d) {
            NodeList list = d.getElementsByTagNameNS("*", local);
            return list.getLength() > 0 && list.item(0) instanceof Element e ? e : null;
        }
        if (root instanceof Element el) {
            NodeList list = el.getElementsByTagNameNS("*", local);
            return list.getLength() > 0 && list.item(0) instanceof Element e ? e : null;
        }
        return null;
    }

    private static String localName(Node node) {
        String local = node.getLocalName();
        if (local != null) return local;
        String name = node.getNodeName();
        int colon = name.indexOf(':');
        return colon >= 0 ? name.substring(colon + 1) : name;
    }

    private static String formatSize(long size) {
        if (size < 1024) return size + " B";
        if (size < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", size / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", size / (1024.0 * 1024.0));
    }
}
