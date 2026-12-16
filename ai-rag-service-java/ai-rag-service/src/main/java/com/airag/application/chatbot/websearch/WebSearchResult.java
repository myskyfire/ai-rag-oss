package com.airag.application.chatbot.websearch;

/** 联网搜索的归一化结果：标题 + 摘要 + 链接。各 provider 的差异在适配层抹平。 */
public class WebSearchResult {

    private final String title;
    private final String snippet;
    private final String url;

    public WebSearchResult(String title, String snippet, String url) {
        this.title = title;
        this.snippet = snippet;
        this.url = url;
    }

    public String getTitle() { return title; }
    public String getSnippet() { return snippet; }
    public String getUrl() { return url; }

    public boolean isValid() {
        return (title != null && !title.isBlank()) || (snippet != null && !snippet.isBlank());
    }
}
