package com.wangchenjie.shiyin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Resolver {
    public static final String BROWSER_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36";
    public static final String IPHONE_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1";
    public static final String WECHAT_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Mobile/15E148 MicroMessenger/8.0.50(0x1800323c) "
                    + "NetType/WIFI Language/zh_CN";

    private static final String QIAOMU_ENDPOINT = "https://wx-dl.qiaomu.ai/api/fetch_video_profile";
    private static final String LITAO_ENDPOINT = "https://sph.litao.workers.dev/api/fetch_video_profile";

    private static final Pattern[] ID_PATTERNS = new Pattern[]{
            Pattern.compile("/video/(\\d{6,})"),
            Pattern.compile("modal_id=(\\d{6,})"),
            Pattern.compile("/share/video/(\\d{6,})")
    };

    private Resolver() {
    }

    public static MediaInfo resolve(String rawUrl) throws IOException {
        String platform = LinkParser.platformFor(rawUrl);
        if (platform == null) throw new IOException("不是支持的抖音或视频号链接");

        if (LinkParser.PLATFORM_DOUYIN.equals(platform)) {
            LinkedHashSet<String> attempts = new LinkedHashSet<>();
            attempts.add(canonicalDouyin(rawUrl));
            attempts.add(rawUrl);
            IOException first = null;
            for (String attempt : attempts) {
                try {
                    return bugpk(platform, attempt);
                } catch (IOException e) {
                    if (first == null) first = e;
                }
            }
            throw first != null ? first : new IOException("抖音链接解析失败，请稍后重试");
        }

        IOException first = null;
        try {
            return bugpk(platform, rawUrl);
        } catch (IOException e) {
            first = e;
        }
        for (String endpoint : new String[]{QIAOMU_ENDPOINT, LITAO_ENDPOINT}) {
            try {
                return wechatPreview(endpoint, rawUrl);
            } catch (Exception ignored) {
            }
        }
        throw first != null ? first : new IOException("视频号链接解析失败，请稍后重试");
    }

    private static MediaInfo bugpk(String platform, String shareUrl) throws IOException {
        String endpoint = LinkParser.PLATFORM_DOUYIN.equals(platform)
                ? "https://api.bugpk.com/api/douyin"
                : "https://api.bugpk.com/api/wxsph";
        String requestUrl = endpoint + "?url=" + URLEncoder.encode(shareUrl, StandardCharsets.UTF_8.name());
        JSONObject root = getJson(requestUrl, "GET", null, BROWSER_UA);

        int code = root.optInt("code", -1);
        if (code != 200) {
            throw new IOException(root.optString("msg", "解析失败（" + code + "）"));
        }
        JSONObject data = root.optJSONObject("data");
        if (data == null) throw new IOException("没有解析到视频内容");

        String type = data.optString("type", "video").toLowerCase(Locale.ROOT);
        if (type.equals("image") || type.equals("images") || type.equals("note")
                || type.equals("live_photo") || type.equals("photo")) {
            throw new IOException("这个链接是图文作品，没有视频音轨");
        }

        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        JSONArray backups = data.optJSONArray("video_backup");
        if (LinkParser.PLATFORM_DOUYIN.equals(platform)) {
            // Douyin's "original" URL is often a QuickTime-branded file that
            // Android's MediaExtractor cannot open. The backup CDN serves a
            // standard ISO-BMFF MP4, so prefer it for audio extraction.
            addBackups(candidates, backups);
            addUrl(candidates, data.optString("url", ""));
        } else {
            addUrl(candidates, data.optString("url", ""));
            addBackups(candidates, backups);
        }
        if (candidates.isEmpty()) throw new IOException("没有找到可下载的视频地址");

        String title = cleanTitle(data.optString("title", data.optString("desc", "")));
        JSONObject authorObject = data.optJSONObject("author");
        String author = cleanAuthor(authorObject == null ? "" : authorObject.optString("name", ""));
        String cover = httpsUrl(data.optString("cover", ""));

        return new MediaInfo(platform, shareUrl, title, author,
                new ArrayList<>(candidates), cover);
    }

    private static MediaInfo wechatPreview(String endpoint, String shareUrl) throws Exception {
        JSONObject body = new JSONObject();
        body.put("url", shareUrl);
        JSONObject root = getJson(endpoint, "POST", body.toString(), "qiaomu-wx-video/0.2.1");

        if (root.has("error")) throw new IOException(root.optString("error"));
        JSONObject data = root.optJSONObject("data");
        JSONObject feed = data == null ? null : data.optJSONObject("feedInfo");
        if (feed == null) throw new IOException("备用解析服务没有返回视频信息");

        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        JSONObject h264 = feed.optJSONObject("h264VideoInfo");
        if (h264 != null) addUrl(candidates, h264.optString("videoUrl", ""));
        JSONObject h265 = feed.optJSONObject("h265VideoInfo");
        if (h265 != null) addUrl(candidates, h265.optString("videoUrl", ""));
        addUrl(candidates, feed.optString("videoUrl", ""));
        if (candidates.isEmpty()) throw new IOException("备用解析服务没有找到视频地址");

        String title = cleanTitle(feed.optString("description", ""));
        String author = cleanAuthor(feed.optString("nickname", ""));
        String cover = null;
        for (String key : new String[]{"coverUrl", "cover", "thumbUrl"}) {
            cover = httpsUrl(feed.optString(key, ""));
            if (cover != null) break;
        }
        return new MediaInfo(LinkParser.PLATFORM_WECHAT, shareUrl, title, author,
                new ArrayList<>(candidates), cover);
    }

    private static JSONObject getJson(String requestUrl, String method, String body, String userAgent)
            throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(requestUrl).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(45000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setRequestProperty("Accept", "application/json, text/plain, */*");
        connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");

        if (body != null) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(bytes);
            }
        }

        int code;
        String text;
        try {
            code = connection.getResponseCode();
            InputStream stream = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
            text = stream == null ? "" : readAll(stream);
        } finally {
            connection.disconnect();
        }

        if (text.isEmpty()) {
            throw new IOException("解析服务暂时不可用（HTTP " + code + "）");
        }
        JSONObject root;
        try {
            root = new JSONObject(text);
        } catch (Exception e) {
            throw new IOException("解析服务返回了无法识别的内容");
        }
        if (code >= 400 && !root.has("error")) {
            throw new IOException("解析服务暂时不可用（HTTP " + code + "）");
        }
        return root;
    }

    private static String readAll(InputStream input) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int read;
        while ((read = input.read(chunk)) > 0) {
            buffer.write(chunk, 0, read);
        }
        input.close();
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void addBackups(LinkedHashSet<String> set, JSONArray backups) {
        if (backups == null) return;
        for (int i = 0; i < backups.length(); i++) {
            JSONObject backup = backups.optJSONObject(i);
            if (backup != null) addUrl(set, backup.optString("url", ""));
        }
    }

    private static void addUrl(LinkedHashSet<String> set, String raw) {
        String value = httpsUrl(raw);
        if (value != null) set.add(value);
    }

    static String httpsUrl(String raw) {
        if (raw == null) return null;
        String value = raw.trim();
        if (value.startsWith("http://")) {
            value = "https://" + value.substring(7);
        }
        if (!value.startsWith("https://")) return null;
        if (!value.contains(".")) return null;
        return value;
    }

    static String canonicalDouyin(String url) {
        String id = videoId(url);
        if (id != null) return "https://www.douyin.com/video/" + id;

        try {
            URL parsed = new URL(url);
            String host = parsed.getHost();
            if (host != null && host.equalsIgnoreCase("v.douyin.com")) {
                HttpURLConnection connection = (HttpURLConnection) parsed.openConnection();
                connection.setInstanceFollowRedirects(true);
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                connection.setRequestProperty("User-Agent", IPHONE_UA);
                try {
                    connection.getResponseCode();
                    String finalUrl = connection.getURL().toString();
                    String finalId = videoId(finalUrl);
                    if (finalId != null) return "https://www.douyin.com/video/" + finalId;
                } catch (Exception ignored) {
                } finally {
                    connection.disconnect();
                }
            }
        } catch (Exception ignored) {
        }
        return url;
    }

    private static String videoId(String text) {
        if (text == null) return null;
        for (Pattern pattern : ID_PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            if (matcher.find()) return matcher.group(1);
        }
        return null;
    }

    static String cleanTitle(String raw) {
        if (raw == null) raw = "";
        String firstLine = raw.replace("\r\n", "\n").split("\n", -1)[0];
        firstLine = firstLine.replace("​", "").replace("#", "").trim();
        firstLine = firstLine.replaceAll("\\s+", " ").trim();
        if (firstLine.length() > 80) {
            firstLine = firstLine.substring(0, 80).trim();
        }
        return firstLine.isEmpty() ? "未命名视频" : firstLine;
    }

    static String cleanAuthor(String raw) {
        if (raw == null) return "";
        String value = raw.replaceAll("\\s+", " ").trim();
        if (value.length() > 30) value = value.substring(0, 30);
        return value;
    }
}
