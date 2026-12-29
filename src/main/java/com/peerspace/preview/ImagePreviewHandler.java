package com.peerspace.preview;

import static com.peerspace.contract.Contracts.*;
import com.peerspace.contract.ContractRules;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.Locale;
import javax.imageio.*;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class ImagePreviewHandler extends AbstractPreviewHandler {
    @Override PreviewData decode(Path file, PreviewMeta meta) throws IOException {
        if (meta.size() <= 0 || meta.size() > MAX_PREVIEW_SOURCE_BYTES) return new PreviewData(meta, new byte[0]);
        try (var raw = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
             var bounded = new FilterInputStream(raw) {
                 long remaining = MAX_PREVIEW_SOURCE_BYTES;
                 @Override public int read() throws IOException {
                     if (remaining == 0) return -1;
                     int value = super.read();
                     if (value >= 0) remaining--;
                     return value;
                 }
                 @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                     if (remaining == 0) return -1;
                     int count = in.read(bytes, offset, (int)Math.min(length, remaining));
                     if (count > 0) remaining -= count;
                     return count;
                 }
             };
             var stream = new MemoryCacheImageInputStream(bounded)) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) return new PreviewData(meta, new byte[0]);
            var reader = readers.next();
            BufferedImage image = null;
            try {
                reader.setInput(stream, true, true);
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                boolean matches = (format.equals("png") && meta.type().equals("png"))
                        || ((format.equals("jpeg") || format.equals("jpg"))
                        && (meta.type().equals("jpg") || meta.type().equals("jpeg")))
                        || (format.equals("gif") && meta.type().equals("gif"))
                        || (format.equals("bmp") && meta.type().equals("bmp"));
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (!matches || !ContractRules.previewImageAllowed(meta.size(), width, height))
                    return new PreviewData(meta, new byte[0]);
                var param = reader.getDefaultReadParam();
                int sample = Math.max(1, (Math.max(width, height) + MAX_PREVIEW_THUMB_EDGE - 1) / MAX_PREVIEW_THUMB_EDGE);
                param.setSourceSubsampling(sample, sample, 0, 0);
                image = reader.read(0, param);
                if (image == null || image.getWidth() > MAX_PREVIEW_THUMB_EDGE || image.getHeight() > MAX_PREVIEW_THUMB_EDGE)
                    return new PreviewData(meta, new byte[0]);
                // Limit output as it is written, rather than allocating an unbounded encoded PNG.
                var output = new ByteArrayOutputStream();
                try (var limited = new FilterOutputStream(output) {
                    int count;
                    @Override public void write(int value) throws IOException {
                        if (++count > MAX_PREVIEW_PAYLOAD_BYTES) throw new IOException("缩略图超过限额");
                        out.write(value);
                    }
                    @Override public void write(byte[] bytes, int offset, int length) throws IOException {
                        if (length > MAX_PREVIEW_PAYLOAD_BYTES - count) throw new IOException("缩略图超过限额");
                        count += length;
                        out.write(bytes, offset, length);
                    }
                }) {
                    if (!ImageIO.write(image, "png", limited)) throw new IOException("PNG 编码不可用");
                }
                return content(meta, PreviewKind.IMAGE_PNG, output.toByteArray(), false);
            } finally {
                if (image != null) image.flush();
                reader.dispose();
            }
        }
    }
}
