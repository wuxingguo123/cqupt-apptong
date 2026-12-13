package cn.cqupt.apptong.learning;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieManager;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LearningHttp {
    static final URI LMS_ORIGIN = URI.create("http://lms.tc.cqupt.edu.cn");
    static final URI CAS_ORIGIN = URI.create("https://ids.cqupt.edu.cn");
    static final String CAS_LOGIN_PATH = "/authserver/login";
    private static final String IDENTITY_HOST = "identity.tc.cqupt.edu.cn";
    private static final Pattern SESSION_COOKIE = Pattern.compile("(?:^|;\\s*)session=([A-Za-z0-9._~+/=-]{1,512})(?:;|$)");
    private static final int MAX_REDIRECTS = 8;
    private final Map<String, CookieManager> cookies = new HashMap<>();
    final CampusSports sports = new CampusSports(this);

    LearningHttp() {
        // Keep each school's service cookies on the host that issued them.
        cookies.put(CAS_ORIGIN.getHost(), new CookieManager());
        cookies.put(LMS_ORIGIN.getHost(), new CookieManager());
        cookies.put(IDENTITY_HOST, new CookieManager());
    }

    static final class Response {
        final URI url;
        final int status;
        final String location;
        final byte[] body;

        Response(URI url, int status, String location, byte[] body) {
            this.url = url;
            this.status = status;
            this.location = location;
            this.body = body;
        }

        URI redirect() {
            return location != null && (status == 301 || status == 302 || status == 303 || status == 307 || status == 308)
                ? url.resolve(location) : null;
        }

        String text() {
            return new String(body, StandardCharsets.UTF_8);
        }
    }

    static boolean schoolUrl(URI url) {
        if (url.getRawUserInfo() != null || url.getRawFragment() != null) return false;
        String host = url.getHost();
        int port = url.getPort();
        boolean campusHost = LMS_ORIGIN.getHost().equals(host) || IDENTITY_HOST.equals(host);
        if ("https".equals(url.getScheme()) && (port == -1 || port == 443)) {
            return campusHost || CAS_ORIGIN.getHost().equals(host);
        }
        return "http".equals(url.getScheme()) && (port == -1 || port == 80) && campusHost;
    }

    static boolean isCasLogin(URI url) {
        return schoolUrl(url) && CAS_ORIGIN.getHost().equals(url.getHost()) && CAS_LOGIN_PATH.equals(url.getRawPath());
    }

    static boolean isLoginUrl(URI url) {
        String host = url.getHost();
        String path = url.getPath();
        return CAS_ORIGIN.getHost().equals(host) || IDENTITY_HOST.equals(host)
            || (LMS_ORIGIN.getHost().equals(host) && ("/login".equals(path) || (path != null && path.startsWith("/login/"))));
    }

    Response get(URI url, boolean api) throws IOException {
        return request(url, api, null);
    }

    Response postLogin(URI url, String form) throws IOException {
        if (!isCasLogin(url)) throw new IOException("Unexpected CAS form action");
        return request(url, false, form.getBytes(StandardCharsets.UTF_8));
    }

    Response followLogin(Response response) throws IOException {
        for (int hop = 0; hop < MAX_REDIRECTS; hop++) {
            URI target = response.redirect();
            if (target == null) return response;
            response = get(target, false);
        }
        if (response.redirect() == null) return response;
        throw new IOException("Too many school login redirects");
    }

    private Response request(URI url, boolean api, byte[] form) throws IOException {
        if (!schoolUrl(url)) throw new IOException("Unexpected school URL");
        CookieManager jar = cookies.get(url.getHost());
        HttpURLConnection connection = (HttpURLConnection) url.toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(8_000);
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", api ? "application/json" : "text/html");
            List<String> cookieValues = jar.get(url, Collections.emptyMap()).get("Cookie");
            if (cookieValues != null && !cookieValues.isEmpty()) {
                String cookie = joinCookies(cookieValues);
                connection.setRequestProperty("Cookie", cookie);
                if (api) {
                    Matcher session = SESSION_COOKIE.matcher(cookie);
                    if (session.find()) {
                        connection.setRequestProperty("X-SESSION-ID", session.group(1));
                        connection.setRequestProperty("SESSION", session.group(1));
                    }
                }
            }
            if (api) connection.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            if (form != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(form.length);
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                connection.setRequestProperty("Origin", CAS_ORIGIN.toString());
                connection.setRequestProperty("Referer", url.toString());
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(form);
                }
            }
            int status = connection.getResponseCode();
            jar.put(url, connection.getHeaderFields());
            String location = connection.getHeaderField("Location");
            byte[] body = status >= 300 && status < 400 ? new byte[0] : readBody(connection, status);
            return new Response(url, status, location, body);
        } finally {
            connection.disconnect();
        }
    }

    private static String joinCookies(List<String> cookies) {
        StringBuilder header = new StringBuilder();
        for (String cookie : cookies) {
            if (header.length() > 0) header.append("; ");
            header.append(cookie);
        }
        return header.toString();
    }

    static byte[] readBody(HttpURLConnection connection, int status) throws IOException {
        InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (stream == null) return new byte[0];
        try (InputStream input = stream; ByteArrayOutputStream body = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int length;
            while ((length = input.read(chunk)) != -1) {
                if (body.size() + length > 2_000_000) throw new IOException("School response exceeds size limit");
                body.write(chunk, 0, length);
            }
            return body.toByteArray();
        }
    }
}
