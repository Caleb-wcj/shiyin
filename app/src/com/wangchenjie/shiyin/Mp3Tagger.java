package com.wangchenjie.shiyin;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class Mp3Tagger {
    private Mp3Tagger() {
    }

    public static void write(File rawMp3, File target, String title, String artist,
                             String album, byte[] coverJpeg) throws IOException {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        writeTextFrame(frames, "TIT2", title == null ? "" : title);
        if (artist != null && !artist.trim().isEmpty()) {
            writeTextFrame(frames, "TPE1", artist);
        }
        if (album != null && !album.trim().isEmpty()) {
            writeTextFrame(frames, "TALB", album);
        }
        if (coverJpeg != null && coverJpeg.length > 0) {
            writeCoverFrame(frames, coverJpeg);
        }

        byte[] frameData = frames.toByteArray();
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(new byte[]{'I', 'D', '3', 3, 0, 0});
            out.write(synchsafe(frameData.length));
            out.write(frameData);
            try (FileInputStream in = new FileInputStream(rawMp3)) {
                byte[] buffer = new byte[128 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
            }
        }
    }

    private static void writeTextFrame(ByteArrayOutputStream out, String id, String text) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(1); // UTF-16 with BOM
        data.write(0xFF);
        data.write(0xFE);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            data.write(c & 0xFF);
            data.write((c >> 8) & 0xFF);
        }
        data.write(0);
        data.write(0);
        writeFrame(out, id, data.toByteArray());
    }

    private static void writeCoverFrame(ByteArrayOutputStream out, byte[] jpeg) {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(0); // ISO-8859-1 for mime and description
        byte[] mime = "image/jpeg".getBytes(StandardCharsets.ISO_8859_1);
        data.write(mime, 0, mime.length);
        data.write(0);
        data.write(3); // front cover
        data.write(0); // empty description
        data.write(jpeg, 0, jpeg.length);
        writeFrame(out, "APIC", data.toByteArray());
    }

    private static void writeFrame(ByteArrayOutputStream out, String id, byte[] data) {
        byte[] idBytes = id.getBytes(StandardCharsets.ISO_8859_1);
        out.write(idBytes, 0, 4);
        int size = data.length;
        out.write((size >> 24) & 0xFF);
        out.write((size >> 16) & 0xFF);
        out.write((size >> 8) & 0xFF);
        out.write(size & 0xFF);
        out.write(0);
        out.write(0);
        out.write(data, 0, data.length);
    }

    private static byte[] synchsafe(int size) {
        return new byte[]{
                (byte) ((size >> 21) & 0x7F),
                (byte) ((size >> 14) & 0x7F),
                (byte) ((size >> 7) & 0x7F),
                (byte) (size & 0x7F)
        };
    }
}
