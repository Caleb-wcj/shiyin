package com.wangchenjie.shiyin;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import android.util.Log;

public final class Downloader {
    public interface Progress {
        void onProgress(double value);
    }

    private Downloader() {
    }

    public static void download(String url, File destination, String userAgent,
                                String referer, Progress progress) throws IOException {
        File parent = destination.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建临时目录");
        }

        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(30000);
        connection.setReadTimeout(60000);
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setRequestProperty("Accept", "*/*");
        connection.setRequestProperty("Accept-Encoding", "identity");
        if (referer != null) connection.setRequestProperty("Referer", referer);

        InputStream input;
        long total;
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("下载失败（HTTP " + code + "）");
            }
            input = connection.getInputStream();
            total = connection.getContentLengthLong();
            Log.d("Shiyin", "download code=" + code + " type=" + connection.getContentType()
                    + " length=" + total + " host=" + new URL(url).getHost());
        } catch (IOException e) {
            connection.disconnect();
            throw e;
        }

        long downloaded = 0;
        int lastPercent = -1;
        try (InputStream in = input; FileOutputStream out = new FileOutputStream(destination)) {
            byte[] buffer = new byte[128 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
                downloaded += read;
                if (total > 0 && progress != null) {
                    int percent = (int) (downloaded * 100 / total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        progress.onProgress(percent / 100.0);
                    }
                }
            }
        } finally {
            connection.disconnect();
        }

        if (destination.length() < 2048) {
            throw new IOException("下载到的文件为空");
        }
    }

    public static byte[] downloadBytes(String url, String userAgent, int maxBytes) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", userAgent);
        try {
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("封面下载失败（HTTP " + code + "）");
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[16384];
                int read;
                int total = 0;
                while ((read = in.read(buffer)) > 0) {
                    total += read;
                    if (total > maxBytes) throw new IOException("封面图片过大");
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }
}
