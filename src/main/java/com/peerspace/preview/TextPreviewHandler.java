package com.peerspace.preview;

import static com.peerspace.contract.Contracts.*;
import java.io.IOException;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.Arrays;

final class TextPreviewHandler extends AbstractPreviewHandler {
    @Override PreviewData decode(Path file, PreviewMeta meta) throws IOException {
        byte[] bytes;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(MAX_TEXT_BYTES + 1);
        }
        boolean truncated = bytes.length > MAX_TEXT_BYTES;
        ByteBuffer input = ByteBuffer.wrap(bytes, 0, Math.min(bytes.length, MAX_TEXT_BYTES));
        CharBuffer output = CharBuffer.allocate(MAX_TEXT_BYTES);
        var decoder = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        var result = decoder.decode(input, output, !truncated);
        if (result.isError()) result.throwException();
        // With endOfInput=false, an incomplete trailing UTF-8 code point remains unconsumed.
        return content(meta, PreviewKind.TEXT_UTF8, Arrays.copyOf(bytes, input.position()), truncated);
    }
}
