package com.wangchenjie.shiyin;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;

public final class StorageHelper {
    public static final class Saved {
        public final Uri uri;
        public final String displayName;

        Saved(Uri uri, String displayName) {
            this.uri = uri;
            this.displayName = displayName;
        }
    }

    private StorageHelper() {
    }

    public static Saved saveMp3(Context context, File mp3, String baseName,
                                String title, String artist) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        String name = uniqueName(resolver, baseName);

        ContentValues values = new ContentValues();
        values.put(MediaStore.Audio.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mpeg");
        values.put(MediaStore.Audio.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MUSIC + "/拾音");
        values.put(MediaStore.Audio.Media.IS_PENDING, 1);
        if (title != null && !title.isEmpty()) {
            values.put(MediaStore.Audio.Media.TITLE, title);
        }
        if (artist != null && !artist.isEmpty()) {
            values.put(MediaStore.Audio.Media.ARTIST, artist);
        }

        Uri uri;
        try {
            uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values);
        } catch (Exception e) {
            throw new IOException("无法写入音乐库：" + e.getMessage());
        }
        if (uri == null) throw new IOException("无法创建音频文件");

        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) throw new IOException("无法写入音频文件");
            copy(mp3, out);
        } catch (IOException e) {
            resolver.delete(uri, null, null);
            throw e;
        }

        ContentValues done = new ContentValues();
        done.put(MediaStore.Audio.Media.IS_PENDING, 0);
        try {
            resolver.update(uri, done, null, null);
        } catch (Exception e) {
            resolver.delete(uri, null, null);
            throw new IOException("保存音频失败：" + e.getMessage());
        }
        return new Saved(uri, name);
    }

    public static String baseName(String author, String title) {
        String titlePart = title == null ? "" : title;
        if (author != null && !author.isEmpty() && titlePart.startsWith(author)) {
            titlePart = titlePart.substring(author.length());
            titlePart = titlePart.replaceAll("^[ ：:\\-—·]+", "");
        }
        if (titlePart.trim().isEmpty()) {
            titlePart = title == null ? "" : title;
        }
        String name = ((author == null || author.isEmpty()) ? "" : author + " - ") + titlePart;
        name = name.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t#]", " ");
        name = name.replaceAll("\\s+", " ").trim();
        if (name.length() > 80) {
            name = name.substring(0, 80).trim();
        }
        return name.isEmpty() ? "音频" : name;
    }

    private static String uniqueName(ContentResolver resolver, String baseName) {
        String stem = sanitizeFileStem(baseName);
        String candidate = stem + ".mp3";
        if (!exists(resolver, candidate)) return candidate;
        for (int i = 2; i < 1000; i++) {
            candidate = stem + " (" + i + ").mp3";
            if (!exists(resolver, candidate)) return candidate;
        }
        return stem + " " + System.currentTimeMillis() + ".mp3";
    }

    private static String sanitizeFileStem(String name) {
        String value = name == null ? "" : name;
        value = value.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t#]", " ");
        value = value.replaceAll("\\s+", " ").trim();
        if (value.length() > 80) value = value.substring(0, 80).trim();
        return value.isEmpty() ? "音频" : value;
    }

    private static boolean exists(ContentResolver resolver, String displayName) {
        try (Cursor cursor = resolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Audio.Media._ID},
                MediaStore.Audio.Media.DISPLAY_NAME + "=?",
                new String[]{displayName},
                null)) {
            return cursor != null && cursor.getCount() > 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static void copy(File source, OutputStream out) throws IOException {
        try (FileInputStream in = new FileInputStream(source)) {
            byte[] buffer = new byte[128 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        }
    }
}
