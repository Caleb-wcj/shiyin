package com.wangchenjie.shiyin;

import java.net.URI;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class LinkParser {
    public static final String PLATFORM_DOUYIN = "douyin";
    public static final String PLATFORM_WECHAT = "wechat";

    public static final class Match {
        public final String url;
        public final String platform;

        Match(String url, String platform) {
            this.url = url;
            this.platform = platform;
        }
    }

    private static final Pattern URL_RE =
            Pattern.compile("(?i)https?://[^\\s\"'<>，。；、！？）】》」』]+");

    private LinkParser() {
    }

    public static Match firstSupported(String text) {
        if (text == null) return null;
        Matcher matcher = URL_RE.matcher(text);
        while (matcher.find()) {
            String raw = matcher.group();
            raw = raw.replace("&amp;", "&");
            raw = trimTrailing(raw);
            String platform = platformFor(raw);
            if (platform != null) return new Match(raw, platform);
        }
        return null;
    }

    public static String platformFor(String url) {
        if (url == null) return null;
        String host = null;
        String path = "";
        try {
            URI uri = new URI(url);
            host = uri.getHost();
            path = uri.getPath() == null ? "" : uri.getPath();
        } catch (Exception ignored) {
            try {
                URL parsed = new URL(url);
                host = parsed.getHost();
                path = parsed.getPath() == null ? "" : parsed.getPath();
            } catch (Exception ignoredAgain) {
                return null;
            }
        }
        if (host == null) return null;
        host = host.toLowerCase(Locale.ROOT);
        String lower = url.toLowerCase(Locale.ROOT);

        if (host.equals("v.douyin.com")) return PLATFORM_DOUYIN;
        if (host.equals("douyin.com") || host.endsWith(".douyin.com") || host.endsWith(".iesdouyin.com")) {
            if (lower.contains("/video/") || lower.contains("modal_id=")
                    || lower.contains("/share/") || lower.contains("/note/")) {
                return PLATFORM_DOUYIN;
            }
            return null;
        }
        if (host.equals("weixin.qq.com")) {
            return path.startsWith("/sph/") ? PLATFORM_WECHAT : null;
        }
        if (host.equals("channels.weixin.qq.com")) {
            return PLATFORM_WECHAT;
        }
        return null;
    }

    private static String trimTrailing(String value) {
        int end = value.length();
        String punctuation = ".,;:!?)]}>";
        while (end > 0 && punctuation.indexOf(value.charAt(end - 1)) >= 0) {
            end--;
        }
        return value.substring(0, end);
    }
}
