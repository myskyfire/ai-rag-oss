package com.airag.domain.item.service;

import com.airag.common.constant.ErrorCodes;
import com.airag.common.exception.BizException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;

/**
 * 受控的单 URL 文本抓取器。每个跳转目标均按公共网络策略复检，且不继承平台代理配置。
 */
public class SafeUrlFetcher {

    private static final int MAX_REDIRECTS = 3;
    private static final int MAX_BYTES = 50 * 1024 * 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(20);
    private final HttpClient client;

    public SafeUrlFetcher() {
        this(HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5))
            .proxy(ProxySelector.of(null))
            .build());
    }

    SafeUrlFetcher(HttpClient client) {
        this.client = client;
    }

    public FetchedUrl fetch(String rawUrl) {
        URI current = parseAndValidate(rawUrl);
        for (int redirects = 0; redirects <= MAX_REDIRECTS; redirects++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(current)
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "text/html,text/plain,text/markdown")
                    .header("Accept-Encoding", "identity")
                    .GET().build();
                HttpResponse<java.io.InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    closeQuietly(response.body());
                    String location = response.headers().firstValue("location")
                        .orElseThrow(() -> new BizException(ErrorCodes.BAD_GATEWAY, "URL redirect location missing"));
                    current = parseAndValidate(current.resolve(location).toString());
                    continue;
                }
                if (status < 200 || status >= 300) {
                    closeQuietly(response.body());
                    throw new BizException(ErrorCodes.BAD_GATEWAY, "URL request was not successful");
                }
                String contentType = response.headers().firstValue("content-type").orElse("text/plain");
                validateContentType(contentType);
                byte[] body = readLimited(response.body());
                if (body.length == 0) {
                    throw new BizException(ErrorCodes.UNPROCESSABLE, "URL response body is empty");
                }
                String text = extractText(new String(body, StandardCharsets.UTF_8), contentType);
                if (text.isBlank()) {
                    throw new BizException(ErrorCodes.UNPROCESSABLE, "URL response has no extractable text");
                }
                return new FetchedUrl(current, text, contentType);
            } catch (BizException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new BizException(ErrorCodes.BAD_GATEWAY, "URL request interrupted");
            } catch (IOException e) {
                throw new BizException(ErrorCodes.BAD_GATEWAY, "URL request failed");
            }
        }
        throw new BizException(ErrorCodes.BAD_GATEWAY, "Too many URL redirects");
    }

    public static String canonicalize(URI uri) {
        try {
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            int normalizedPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443) ? -1 : port;
            return new URI(scheme, null, host, normalizedPort, uri.getRawPath(), uri.getRawQuery(), null).toString();
        } catch (Exception e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "URL is invalid");
        }
    }

    private static URI parseAndValidate(String rawUrl) {
        try {
            URI uri = URI.create(rawUrl == null ? "" : rawUrl.trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!"http".equals(scheme) && !"https".equals(scheme)) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "Only HTTP and HTTPS URLs are supported");
            }
            if (uri.getUserInfo() != null || uri.getHost() == null || uri.getHost().isBlank()) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "URL host or credentials are invalid");
            }
            int port = uri.getPort();
            if (port != -1 && port != 80 && port != 443) {
                throw new BizException(ErrorCodes.BAD_REQUEST, "URL port is not allowed");
            }
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                if (isNonPublic(address)) {
                    throw new BizException(ErrorCodes.FORBIDDEN, "URL target is not publicly reachable");
                }
            }
            return URI.create(canonicalize(uri));
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "URL is invalid");
        }
    }

    private static boolean isNonPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
            || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = Byte.toUnsignedInt(bytes[0]);
            int second = Byte.toUnsignedInt(bytes[1]);
            return first == 0 || first == 10 || first == 127 || first >= 224
                || (first == 100 && second >= 64 && second <= 127)
                || (first == 169 && second == 254)
                || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && (second == 0 || second == 168))
                || (first == 198 && (second == 18 || second == 19 || second == 51))
                || (first == 203 && second == 0);
        }
        if (address instanceof Inet6Address) {
            int first = Byte.toUnsignedInt(bytes[0]);
            int second = Byte.toUnsignedInt(bytes[1]);
            return (first & 0xfe) == 0xfc || (first == 0xfe && (second & 0xc0) == 0x80)
                || (first == 0x20 && second == 0x01 && Byte.toUnsignedInt(bytes[2]) == 0x0d && Byte.toUnsignedInt(bytes[3]) == 0xb8);
        }
        return true;
    }

    private static void validateContentType(String contentType) {
        String normalized = contentType.toLowerCase(Locale.ROOT);
        if (!normalized.startsWith("text/plain") && !normalized.startsWith("text/html")
            && !normalized.startsWith("text/markdown")) {
            throw new BizException(ErrorCodes.BAD_REQUEST, "URL content type is not supported");
        }
    }

    private static String extractText(String content, String contentType) {
        if (!contentType.toLowerCase(Locale.ROOT).startsWith("text/html")) {
            return content.trim();
        }
        return content.replaceAll("(?is)<(script|style|noscript)[^>]*>.*?</\\1>", " ")
            .replaceAll("(?is)<[^>]+>", " ")
            .replaceAll("&nbsp;", " ")
            .replaceAll("&amp;", "&")
            .replaceAll("&lt;", "<")
            .replaceAll("&gt;", ">")
            .replaceAll("\\s+", " ").trim();
    }

    private static byte[] readLimited(java.io.InputStream input) throws IOException {
        try (input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (output.size() + read > MAX_BYTES) {
                    throw new BizException(ErrorCodes.FILE_TOO_LARGE, "URL response exceeds 50 MB limit");
                }
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private static void closeQuietly(java.io.InputStream input) {
        try {
            input.close();
        } catch (IOException ignored) {
            // No action required when rejecting a response.
        }
    }

    public record FetchedUrl(URI finalUrl, String textContent, String contentType) { }
}
