package com.peerspace.preview;

import static com.peerspace.contract.Contracts.*;
import static org.junit.jupiter.api.Assertions.*;
import com.google.gson.GsonBuilder;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PreviewModuleTest {
    @TempDir Path temp;
    final Peer peer = new Peer(UUID.randomUUID(), "测试电脑", "127.0.0.1", 45455);
    final SourceRef source = new SourceRef(SourceKind.SHARE, UUID.randomUUID(), "A".repeat(43));
    final Map<Op, RpcHandler> handlers = new HashMap<>();
    final Codec codec = new Codec() {
        final com.google.gson.Gson gson = new GsonBuilder().serializeNulls().create();
        public String encode(Object value) { return gson.toJson(value); }
        public <T> T decode(String json, Class<T> type) { return gson.fromJson(json, type); }
    };

    PreviewService service(Path root, boolean allowed, RpcClient rpc) {
        SourceRegistry registry = new SourceRegistry() {
            public void register(SourceKind kind, SourceResolver resolver) { throw new UnsupportedOperationException(); }
            public Optional<SourcePath> resolve(Peer remote, SourceRef ref) {
                return allowed && source.equals(ref) && peer.id().equals(remote.id())
                        ? Optional.of(new SourcePath(root, null)) : Optional.empty();
            }
        };
        return PreviewModule.create(rpc, (op, handler) -> assertNull(handlers.put(op, handler)), codec, registry);
    }
    PreviewService service(Path root) { return service(root, true, (p, op, body) -> handlers.get(op).handle(new RpcContext(UUID.randomUUID(), peer), body)); }
    PreviewData await(CompletionStage<PreviewData> result) throws Exception { return result.toCompletableFuture().get(5, TimeUnit.SECONDS); }
    Path text(String name, String content) throws IOException { return Files.writeString(temp.resolve(name), content); }
    byte[] png(int width, int height) throws IOException {
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var output = new ByteArrayOutputStream();
        try { assertTrue(ImageIO.write(image, "png", output)); return output.toByteArray(); }
        finally { image.flush(); }
    }
    RpcReply request(String path) throws IOException {
        return handlers.get(Op.PREVIEW).handle(new RpcContext(UUID.randomUUID(), peer), codec.encode(new PreviewRequest(source, path)));
    }

    @Test void localUnicodeCodeAndMetadata() throws Exception {
        var file = text("示例.java", "class 示例 { /* 中文 */ }");
        try (var service = service(temp)) {
            var data = await(service.local(file));
            assertEquals(PreviewKind.TEXT_UTF8, data.meta().kind());
            assertEquals(Files.readString(file), new String(data.bytes(), StandardCharsets.UTF_8));
            assertEquals("示例.java", data.meta().name());
            assertEquals(Files.size(file), data.meta().size());
            assertEquals(Files.getLastModifiedTime(file).toMillis(), data.meta().modifiedAt());
        }
    }
    @Test void truncationPreservesUtf8CodePoint() throws Exception {
        var file = text("边界.txt", "a".repeat(MAX_TEXT_BYTES - 1) + "中文");
        try (var service = service(temp)) {
            var data = await(service.local(file));
            assertTrue(data.meta().truncated());
            assertEquals(MAX_TEXT_BYTES - 1, data.bytes().length);
            assertEquals("a".repeat(MAX_TEXT_BYTES - 1), StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data.bytes())).toString());
        }
    }
    @Test void invalidUtf8AndUnsupportedTypesFallBackToInformation() throws Exception {
        var invalid = Files.write(temp.resolve("坏.txt"), new byte[]{(byte)0xff});
        var other = text("文档.pdf", "not a renderer");
        try (var service = service(temp)) {
            for (var file : List.of(invalid, other)) {
                var data = await(service.local(file));
                assertEquals(PreviewKind.METADATA_ONLY, data.meta().kind());
                assertEquals(0, data.bytes().length);
            }
        }
    }
    @Test void emptyTextIsValidAndMissingFileFails() throws Exception {
        var file = text("空.txt", "");
        try (var service = service(temp)) {
            assertEquals(PreviewKind.TEXT_UTF8, await(service.local(file)).meta().kind());
            assertThrows(ExecutionException.class, () -> await(service.local(temp.resolve("missing.txt"))));
        }
    }
    @Test void largeImageIsSubsampledToPngThumbnail() throws Exception {
        var file = Files.write(temp.resolve("图.png"), png(2500, 1300));
        try (var service = service(temp)) {
            var data = await(service.local(file));
            assertEquals(PreviewKind.IMAGE_PNG, data.meta().kind());
            assertTrue(data.bytes().length <= MAX_PREVIEW_PAYLOAD_BYTES);
            var decoded = ImageIO.read(new ByteArrayInputStream(data.bytes()));
            try { assertTrue(decoded.getWidth() <= 1024); assertTrue(decoded.getHeight() <= 1024); }
            finally { decoded.flush(); }
        }
    }
    @Test void damagedDisguisedAndOverDimensionImagesAreNotDecoded() throws Exception {
        var corrupt = text("坏.png", "not png");
        var disguised = Files.write(temp.resolve("伪装.jpg"), png(10, 10));
        var tooWide = Files.write(temp.resolve("太宽.png"), png(MAX_PREVIEW_SOURCE_EDGE + 1, 1));
        try (var service = service(temp)) {
            for (var file : List.of(corrupt, disguised, tooWide))
                assertEquals(PreviewKind.METADATA_ONLY, await(service.local(file)).meta().kind());
        }
    }
    @Test void oversizedSourceDoesNotReadContent() throws Exception {
        var file = temp.resolve("大.png");
        try (var random = new RandomAccessFile(file.toFile(), "rw")) { random.setLength(MAX_PREVIEW_SOURCE_BYTES + 1); }
        try (var service = service(temp)) {
            assertEquals(PreviewKind.METADATA_ONLY, await(service.local(file)).meta().kind());
        }
    }
    @Test void remoteAuthorizedDirectoryPreviewReturnsNoLocalPath() throws Exception {
        text("共享.txt", "共享内容");
        try (var service = service(temp)) {
            var reply = request("共享.txt");
            assertFalse(reply.bodyJson().contains(temp.toString()));
            assertEquals("共享内容", new String(reply.payload(), StandardCharsets.UTF_8));
            assertThrows(IOException.class, () -> request("../outside.txt"));
            assertThrows(IOException.class, () -> request("/outside.txt"));
            assertThrows(IOException.class, () -> request("C:/outside.txt"));
        }
    }
    @Test void singleFileShareRequiresExactRootName() throws Exception {
        var file = text("共享.txt", "内容");
        try (var service = service(file)) {
            assertEquals("内容", new String(request("共享.txt").payload(), StandardCharsets.UTF_8));
            assertThrows(IOException.class, () -> request("其他.txt"));
        }
    }
    @Test void unauthorizedAndOfferRequestsAreRejected() throws Exception {
        try (var service = service(temp, false, (p, op, body) -> { throw new AssertionError(); })) {
            assertEquals(ErrorCode.NOT_AUTHORIZED, assertThrows(RpcFailure.class, () -> request("x.txt")).code());
            var offer = new PreviewRequest(new SourceRef(SourceKind.OFFER, source.id(), source.token()), "x.txt");
            assertEquals(ErrorCode.BAD_REQUEST, assertThrows(RpcFailure.class, () -> handlers.get(Op.PREVIEW)
                    .handle(new RpcContext(UUID.randomUUID(), peer), codec.encode(offer))).code());
        }
    }
    @Test void remoteClientChecksPayloadAndCopiesBytes() throws Exception {
        var bytes = "中文".getBytes(StandardCharsets.UTF_8);
        var response = new AtomicReference<>(new RpcReply(codec.encode(new PreviewMeta("x.txt", "txt", bytes.length, 0, PreviewKind.TEXT_UTF8, false)), bytes));
        try (var service = service(temp, false, (p, op, body) -> response.get())) {
            var data = await(service.remote(peer, source, "x.txt"));
            bytes[0] = 0;
            assertEquals("中文", new String(data.bytes(), StandardCharsets.UTF_8));
            response.set(new RpcReply(codec.encode(new PreviewMeta("x.txt", "txt", 1, 0, PreviewKind.TEXT_UTF8, false)), new byte[]{(byte)0xff}));
            assertThrows(ExecutionException.class, () -> await(service.remote(peer, source, "x.txt")));
        }
    }
    @Test void forgedRemoteImagesAndMetadataAreRejected() throws Exception {
        var meta = new PreviewMeta("x.png", "png", 100, 0, PreviewKind.IMAGE_PNG, false);
        assertThrows(IOException.class, () -> PreviewServiceImpl.validateRemote(meta, "bad".getBytes(StandardCharsets.UTF_8)));
        assertThrows(IOException.class, () -> PreviewServiceImpl.validateRemote(meta, png(1025, 1)));
        PreviewServiceImpl.validateRemote(meta, png(16, 16));
        assertThrows(IOException.class, () -> PreviewServiceImpl.validateRemote(new PreviewMeta("../x", "txt", 0, 0, PreviewKind.METADATA_ONLY, false), new byte[0]));
        assertThrows(IOException.class, () -> PreviewServiceImpl.validateRemote(new PreviewMeta("x", "file", 1, 0, PreviewKind.METADATA_ONLY, false), new byte[]{1}));
    }
    @Test void closeIsRepeatableAndRejectsNewWork() {
        var service = service(temp);
        service.close();
        service.close();
        assertThrows(ExecutionException.class, () -> await(service.local(temp.resolve("x"))));
    }
    @Test void longUnsupportedExtensionStillShowsRemoteMetadata() throws Exception {
        String extension = "x".repeat(100);
        var metadata = new PreviewMeta("资料." + extension, extension, 123, 0, PreviewKind.METADATA_ONLY, false);
        try (var service = service(temp, false, (p, op, body) -> new RpcReply(codec.encode(metadata), new byte[0]))) {
            var result = await(service.remote(peer, source, metadata.name()));
            assertEquals(metadata, result.meta()); assertEquals(0, result.bytes().length);
        }
    }

    @Test void queueIsBoundedAndCloseCompletesQueuedRequests() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var service = service(temp, false, (p, op, body) -> {
            entered.countDown();
            try { if (!release.await(5, TimeUnit.SECONDS)) throw new IOException("test timed out"); }
            catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new IOException(error); }
            throw new IOException("test released");
        });
        try {
            var active = service.remote(peer, source, "x.txt");
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var queued = new ArrayList<CompletionStage<PreviewData>>();
            for (int i = 0; i < 8; i++) queued.add(service.local(temp.resolve("x.txt")));
            var error = assertThrows(ExecutionException.class, () -> await(service.local(temp.resolve("x.txt"))));
            assertEquals(ErrorCode.BUSY, ((RpcFailure)error.getCause()).code());
            service.close();
            assertThrows(ExecutionException.class, () -> await(active));
            for (var result : queued) assertThrows(ExecutionException.class, () -> await(result));
        } finally { release.countDown(); service.close(); }
    }

    @Test void validJpegIsConvertedToPng() throws Exception {
        var file = temp.resolve("照片.jpg");
        var image = new BufferedImage(31, 17, BufferedImage.TYPE_INT_RGB);
        try { assertTrue(ImageIO.write(image, "jpeg", file.toFile())); }
        finally { image.flush(); }
        try (var service = service(temp)) {
            var data = await(service.local(file));
            assertEquals(PreviewKind.IMAGE_PNG, data.meta().kind());
            PreviewServiceImpl.validateRemote(data.meta(), data.bytes());
        }
    }

    @Test void actualDirectoryLinkCannotEscapeShare() throws Exception {
        var root = Files.createDirectory(temp.resolve("shared"));
        var outside = Files.createDirectory(temp.resolve("private"));
        Files.writeString(outside.resolve("secret.txt"), "private data");
        var link = root.resolve("redirect");
        if (System.getProperty("os.name").startsWith("Windows")) {
            var process = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.toString(), outside.toString())
                    .redirectErrorStream(true).start();
            assertTrue(process.waitFor(5, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
        } else Files.createSymbolicLink(link, outside);
        try (var service = service(root)) {
            assertThrows(IOException.class, () -> request("redirect/secret.txt"));
            assertThrows(ExecutionException.class, () -> await(service.local(link.resolve("secret.txt"))));
            assertEquals("private data", Files.readString(outside.resolve("secret.txt")));
        } finally { Files.delete(link); }
    }

    @Test void foreignPeerCannotUseGrantAndMalformedRequestFails() throws Exception {
        text("x.txt", "private");
        try (var service = service(temp)) {
            var foreign = new Peer(UUID.randomUUID(), "另一台电脑", "127.0.0.1", 45455);
            assertEquals(ErrorCode.NOT_AUTHORIZED, assertThrows(RpcFailure.class, () -> handlers.get(Op.PREVIEW)
                    .handle(new RpcContext(UUID.randomUUID(), foreign), codec.encode(new PreviewRequest(source, "x.txt")))).code());
            assertEquals(ErrorCode.BAD_REQUEST, assertThrows(RpcFailure.class, () -> handlers.get(Op.PREVIEW)
                    .handle(new RpcContext(UUID.randomUUID(), peer), "{broken")).code());
        }
    }

    @Test void docxPptxXlsxZipAndRealPdfSupportLocalAndRemotePreview() throws Exception {
        Path docx = temp.resolve("报告.docx");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(docx))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("word/document.xml"));
            zip.write(("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                    + "<w:body><w:p><w:r><w:t>PeerSpace 实验报告正文</w:t></w:r></w:p></w:body></w:document>")
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Path pptx = temp.resolve("答辩.pptx");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(pptx))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("ppt/slides/slide1.xml"));
            zip.write(("<p:sld xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" "
                    + "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">"
                    + "<p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>局域网点对点共享</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>")
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Path xlsx = temp.resolve("成绩.xlsx");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(xlsx))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("xl/sharedStrings.xml"));
            zip.write("<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><si><t>软件工程</t></si></sst>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("xl/worksheets/sheet1.xml"));
            zip.write("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData><row><c t=\"s\"><v>0</v></c><c><v>98</v></c></row></sheetData></worksheet>"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Path archive = temp.resolve("源码包.zip");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("src/Main.java"));
            zip.write("class Main {}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Path realPdf = temp.resolve("真实文档.pdf");
        try (var pdfDoc = new org.apache.pdfbox.pdmodel.PDDocument()) {
            pdfDoc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            pdfDoc.save(realPdf.toFile());
        }
        Path bmp = temp.resolve("图标.bmp");
        var img = new BufferedImage(24, 18, BufferedImage.TYPE_INT_RGB);
        try { assertTrue(ImageIO.write(img, "bmp", bmp.toFile())); } finally { img.flush(); }

        var serverHandlers = new HashMap<Op, RpcHandler>();
        SourceRegistry serverRegistry = new SourceRegistry() {
            public void register(SourceKind kind, SourceResolver resolver) { throw new UnsupportedOperationException(); }
            public Optional<SourcePath> resolve(Peer remote, SourceRef ref) {
                return source.equals(ref) && peer.id().equals(remote.id())
                        ? Optional.of(new SourcePath(temp, null)) : Optional.empty();
            }
        };
        try (var server = PreviewModule.create((p, op, body) -> { throw new AssertionError(); },
                (op, handler) -> assertNull(serverHandlers.put(op, handler)), codec, serverRegistry);
             var client = service(temp, false, (p, op, body) -> serverHandlers.get(op).handle(new RpcContext(UUID.randomUUID(), peer), body))) {
            var docxData = await(client.remote(peer, source, "报告.docx"));
            assertEquals(PreviewKind.TEXT_UTF8, docxData.meta().kind());
            assertTrue(new String(docxData.bytes(), StandardCharsets.UTF_8).contains("PeerSpace 实验报告正文"));

            var pptxData = await(client.remote(peer, source, "答辩.pptx"));
            assertEquals(PreviewKind.TEXT_UTF8, pptxData.meta().kind());
            assertTrue(new String(pptxData.bytes(), StandardCharsets.UTF_8).contains("第 1 页"));
            assertTrue(new String(pptxData.bytes(), StandardCharsets.UTF_8).contains("局域网点对点共享"));

            var xlsxData = await(client.remote(peer, source, "成绩.xlsx"));
            assertEquals(PreviewKind.TEXT_UTF8, xlsxData.meta().kind());
            assertTrue(new String(xlsxData.bytes(), StandardCharsets.UTF_8).contains("软件工程 | 98"));

            var zipData = await(client.remote(peer, source, "源码包.zip"));
            assertEquals(PreviewKind.TEXT_UTF8, zipData.meta().kind());
            assertTrue(new String(zipData.bytes(), StandardCharsets.UTF_8).contains("src/Main.java"));

            var pdfData = await(client.remote(peer, source, "真实文档.pdf"));
            assertEquals(PreviewKind.IMAGE_PNG, pdfData.meta().kind());
            assertTrue(pdfData.bytes().length > 0);

            var bmpData = await(client.remote(peer, source, "图标.bmp"));
            assertEquals(PreviewKind.IMAGE_PNG, bmpData.meta().kind());
        }
    }
}
