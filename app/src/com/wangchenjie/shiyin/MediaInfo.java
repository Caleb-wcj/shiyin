package com.wangchenjie.shiyin;

import java.util.List;

public final class MediaInfo {
    public final String platform;
    public final String pageUrl;
    public final String title;
    public final String author;
    public final List<String> candidates;
    public final String coverUrl;

    public MediaInfo(String platform, String pageUrl, String title, String author,
                     List<String> candidates, String coverUrl) {
        this.platform = platform;
        this.pageUrl = pageUrl;
        this.title = title;
        this.author = author;
        this.candidates = candidates;
        this.coverUrl = coverUrl;
    }
}
