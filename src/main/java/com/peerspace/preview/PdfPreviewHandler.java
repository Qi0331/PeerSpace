package com.peerspace.preview;

import static com.peerspace.contract.Contracts.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/** Renders page 1 of a real PDF file into a bounded PNG thumbnail (<= 1024px, <= 1 MB). */
final class PdfPreviewHandler extends AbstractPreviewHandler {
    @Override PreviewData decode(Path file, PreviewMeta meta) throws IOException {
        if (meta.size() <= 0 || meta.size() > MAX_PREVIEW_SOURCE_BYTES) {
            return new PreviewData(meta, new byte[0]);
        }
        try (PDDocument doc = PDDocument.load(file.toFile(), MemoryUsageSetting.setupMainMemoryOnly(MAX_PREVIEW_SOURCE_BYTES))) {
            if (doc.getNumberOfPages() <= 0) {
                return new PreviewData(meta, new byte[0]);
            }
            PDRectangle box = doc.getPage(0).getCropBox();
            float maxPt = Math.max(1f, Math.max(box.getWidth(), box.getHeight()));
            float scale = Math.min(2.0f, MAX_PREVIEW_THUMB_EDGE / maxPt);
            PDFRenderer renderer = new PDFRenderer(doc);

            for (int attempt = 0; attempt < 2; attempt++) {
                BufferedImage rendered = renderer.renderImage(0, scale, ImageType.RGB);
                try {
                    if (rendered == null || rendered.getWidth() <= 0 || rendered.getHeight() <= 0
                            || rendered.getWidth() > MAX_PREVIEW_THUMB_EDGE || rendered.getHeight() > MAX_PREVIEW_THUMB_EDGE) {
                        scale *= 0.8f;
                        continue;
                    }
                    byte[] encoded = encodePngBounded(rendered);
                    if (encoded != null) {
                        return content(meta, PreviewKind.IMAGE_PNG, encoded, false);
                    }
                    scale *= 0.72f;
                } finally {
                    if (rendered != null) rendered.flush();
                }
            }
            return new PreviewData(meta, new byte[0]);
        } catch (RuntimeException error) {
            throw new IOException("PDF 解析失败", error);
        }
    }

    private static byte[] encodePngBounded(BufferedImage image) throws IOException {
        var output = new ByteArrayOutputStream();
        try (var limited = new FilterOutputStream(output) {
            int count;
            @Override public void write(int value) throws IOException {
                if (++count > MAX_PREVIEW_PAYLOAD_BYTES) throw new PayloadLimitExceeded();
                out.write(value);
            }
            @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                if (length > MAX_PREVIEW_PAYLOAD_BYTES - count) throw new PayloadLimitExceeded();
                count += length;
                out.write(bytes, offset, length);
            }
        }) {
            if (!ImageIO.write(image, "png", limited)) throw new IOException("PNG 编码不可用");
            return output.toByteArray();
        } catch (PayloadLimitExceeded exceeded) {
            return null;
        }
    }

    private static final class PayloadLimitExceeded extends IOException {}
}
